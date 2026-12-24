package app.nexplay.ui
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import app.nexplay.core.Images
import app.nexplay.core.Item
import app.nexplay.core.Prefs
import app.nexplay.core.Store
import app.nexplay.core.YouTube
import app.nexplay.media.PlaybackService
import app.nexplay.overlay.BubbleService
import app.nexplay.video.VideoWeb
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executors
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var store: Store
    private lateinit var ui: Ui
    private lateinit var content: LinearLayout
    private lateinit var playerBox: LinearLayout
    private var web: VideoWeb? = null
    private var builtFor = ""
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var tick: Runnable? = null
    private var askedMode = false
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        store = Store(this)
        if (!prefs.b("onboarded")) { startActivity(Intent(this, OnboardingActivity::class.java)); finish(); return }
        if (state == null && prefs.b("autobubble") && Settings.canDrawOverlays(this)) BubbleService.start(this)
    }
    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        if (!prefs.b("lastmode", true) && !askedMode) {
            askedMode = true
            AlertDialog.Builder(this).setTitle("Qual modo?").setItems(arrayOf("Normal", "Música")) { _, i -> prefs.mode = if (i == 0) "normal" else "music"; build() }
                .setOnCancelListener { build() }.show()
        } else build()
    }
    private fun signature() = "${prefs.mode}${prefs.b("light")}${prefs.eco}${prefs.b("thumbs", true)}"
    private fun build() {
        if (builtFor == signature() && web == null) {
            if (!prefs.music) resumeVideo()
            return
        }
        releaseMusic()
        releaseVideo()
        builtFor = signature()
        ui = Ui(this)
        val root = ui.column().apply { setBackgroundColor(ui.bg); fitsSystemWindows = true }
        val top = ui.row().apply { setPadding(ui.px(14), ui.px(8), ui.px(14), 0) }
        top.addView(ui.text(if (prefs.music) "NEXPLAY ♫" else "NEXPLAY", 22f), LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(ui.button("● Bolinha") { enableBubble(this) })
        top.addView(ui.gap(ui.button("⚙") { startActivity(Intent(this, SettingsActivity::class.java)) }, 0).apply { layoutParams = LinearLayout.LayoutParams(-2, -2) })
        root.addView(top)
        val search = ui.input(if (prefs.music) "Buscar música" else "Pesquisar vídeos")
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH
        search.setOnEditorActionListener { _, _, _ -> search(search); true }
        root.addView(ui.gap(search, 10))
        playerBox = ui.column()
        content = ui.column(10)
        if (!prefs.music) root.addView(playerBox)
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        if (prefs.music) root.addView(playerBox)
        setContentView(root)
        if (prefs.music) { musicHome(); musicPlayer() } else { videoHome(); resumeVideo() }
    }
    private fun section(t: String) = content.addView(ui.gap(ui.text(t, 18f), 14))
    private fun note(t: String) = content.addView(ui.text(t, 14f, ui.dim))
    private fun button(t: String, action: () -> Unit) = content.addView(ui.gap(ui.button(t) { action() }))
    private fun thumbs() = !prefs.eco && prefs.b("thumbs", true)
    private fun row(item: Item, image: Boolean, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
        val line = ui.row().apply {
            background = ui.shape()
            setPadding(ui.px(10), ui.px(8), ui.px(10), ui.px(8))
            isClickable = true
            setOnClickListener { onClick() }
            if (onLong != null) setOnLongClickListener { onLong(); true }
        }
        if (image && thumbs()) {
            val pic = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.DKGRAY) }
            line.addView(pic, LinearLayout.LayoutParams(ui.px(112), ui.px(63)).apply { rightMargin = ui.px(10) })
            Images.load(pic, item.thumb)
        }
        val info = ui.column()
        info.addView(ui.text(item.title, 15f, ui.fg, 2))
        info.addView(ui.text(listOf(item.by, item.duration).filter { it.isNotEmpty() }.joinToString(" • "), 12f, ui.dim, 1))
        line.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(ui.gap(line))
    }
    private fun search(field: EditText) {
        val query = field.text.toString().trim()
        if (query.isEmpty()) return
        val music = prefs.music
        content.removeAllViews()
        if (music) {
            val local = deviceSongs().filter { it.title.contains(query, true) || it.by.contains(query, true) }
            section("No aparelho")
            if (local.isEmpty()) note("Nada encontrado.") else local.forEachIndexed { i, s -> songRow(local, i, s) }
        }
        if (prefs.s("apikey").isEmpty()) {
            note("Para buscar no YouTube, configure sua chave da API em ⚙.")
            button("Voltar") { home() }
            return
        }
        val status = ui.text("Buscando no YouTube…", 14f, ui.dim)
        content.addView(status)
        YouTube.search(prefs.s("apikey"), query, music) { result ->
            if (status.parent == null) return@search
            content.removeView(status)
            result.onSuccess { list ->
                if (music) section("No YouTube (abre no app do YouTube)")
                if (list.isEmpty()) note("Nada encontrado.")
                list.forEach { item -> youtubeRow(item) }
            }.onFailure { note("Falha na busca: ${it.message}") }
            button("Voltar") { home() }
        }
    }
    private fun home() {
        content.removeAllViews()
        if (prefs.music) musicHome() else videoHome()
    }
    private fun youtubeRow(item: Item) {
        if (prefs.music) row(item, false) { openYouTube(item.id) } else row(item, true) { play(item) }
    }
    private fun openYouTube(id: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$id"))) }.onFailure { toast("Nenhum app para abrir o YouTube") }
    }
    private fun recommendations(title: String) {
        section(title)
        val key = prefs.s("apikey")
        if (key.isEmpty()) { note("Configure sua chave da YouTube Data API em ⚙ para ver os populares."); return }
        val slot = ui.column()
        content.addView(slot)
        fun load() {
            slot.removeAllViews()
            slot.addView(ui.text("Carregando…", 14f, ui.dim))
            val music = prefs.music
            YouTube.popular(key, music) { result ->
                if (slot.parent != content) return@popular
                slot.removeAllViews()
                val previous = content
                content = slot
                result.onSuccess { list -> list.forEach { youtubeRow(it) } }.onFailure { note("Falha: ${it.message}") }
                content = previous
            }
        }
        if (prefs.eco) slot.addView(ui.button("Carregar") { load() }) else load()
    }
    private fun videoHome() {
        val history = store.list("videos")
        if (history.isNotEmpty()) {
            section("Histórico")
            history.take(5).forEach { item -> row(item, true) { play(item) } }
            button("Limpar histórico") { store.save("videos", emptyList()); home() }
        }
        recommendations("Recomendados")
    }
    private fun play(item: Item) {
        store.addHistory("videos", item)
        BubbleService.videoId = item.id
        BubbleService.videoTitle = item.title
        BubbleService.position = 0
        if (BubbleService.running) { BubbleService.stop(this); BubbleService.running = false }
        showVideo(prefs.b("autoplay", true))
    }
    private fun resumeVideo() {
        if (web == null && BubbleService.videoId.isNotEmpty()) showVideo(false)
    }
    private fun showVideo(autoplay: Boolean) {
        releaseVideo()
        PlaybackService.active?.pause()
        val player = VideoWeb(this, BubbleService.videoId, BubbleService.position, autoplay)
        web = player
        val width = resources.displayMetrics.widthPixels
        val height = maxOf(ui.px(200), minOf(width * 9 / 16, resources.displayMetrics.heightPixels / 2))
        playerBox.addView(player, LinearLayout.LayoutParams(-1, height))
        val bar = ui.row().apply { setPadding(ui.px(10), 0, ui.px(10), 0) }
        bar.addView(ui.text("● ${BubbleService.videoTitle}", 13f, ui.fg, 2), LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(ui.button("Flutuar") { float() })
        bar.addView(ui.button("✕") { releaseVideo(); BubbleService.videoId = "" })
        playerBox.addView(bar)
        val run = object : Runnable {
            override fun run() {
                web?.status { pos, _ -> BubbleService.position = pos }
                main.postDelayed(this, 1000)
            }
        }
        tick = run
        main.postDelayed(run, 3000)
    }
    private fun releaseVideo() {
        tick?.let { main.removeCallbacks(it) }
        tick = null
        web?.release()
        web = null
        if (::playerBox.isInitialized && !prefs.music) playerBox.removeAllViews()
    }
    private fun float() {
        if (!Settings.canDrawOverlays(this)) { enableBubble(this); return }
        releaseVideo()
        BubbleService.start(this, "video")
        finishAndRemoveTask()
    }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (web != null && prefs.b("floatOnLeave", true) && Settings.canDrawOverlays(this)) {
            releaseVideo()
            BubbleService.start(this, "video")
        }
    }
    override fun onStop() {
        releaseVideo()
        super.onStop()
    }
    override fun onDestroy() {
        releaseMusic()
        super.onDestroy()
    }
    private fun audioPermission() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    private fun deviceSongs(): List<Item> {
        if (checkSelfPermission(audioPermission()) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val out = ArrayList<Item>()
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST)
        contentResolver.query(base, columns, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE")?.use {
            while (it.moveToNext() && out.size < 500) out.add(Item(ContentUris.withAppendedId(base, it.getLong(0)).toString(), it.getString(1) ?: "Sem título", it.getString(2) ?: ""))
        }
        return out
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) { if (prefs.music) home() }
    private fun musicHome() {
        val history = store.list("songs")
        if (history.isNotEmpty()) {
            section("Histórico")
            history.take(5).forEachIndexed { i, s -> songRow(history, i, s) }
        }
        section("Playlists")
        val names = store.playlists()
        if (names.isEmpty()) note("Segure uma música para adicionar a uma playlist.")
        names.forEach { name -> button("≡  $name (${store.list("pl_$name").size})") { showPlaylist(name) } }
        section("Fontes próprias")
        button("Tocar um link de áudio (https)") { askText("Link direto do áudio") { url ->
            if (!url.startsWith("https://")) toast("Use um link https")
            else playSongs(listOf(Item(url, Uri.parse(url).lastPathSegment ?: url, "Link")), 0)
        } }
        section("Fila")
        button("Ver fila de reprodução") { showQueue() }
        section("No aparelho")
        if (checkSelfPermission(audioPermission()) != PackageManager.PERMISSION_GRANTED) button("Permitir acesso às músicas") { requestPermissions(arrayOf(audioPermission()), 2) }
        else {
            val songs = deviceSongs()
            if (songs.isEmpty()) note("Nenhum arquivo de música encontrado.")
            songs.take(if (prefs.eco) 40 else 150).forEachIndexed { i, s -> songRow(songs, i, s) }
            if (songs.size > 150) note("Use a busca para achar as demais.")
        }
        recommendations("Músicas populares (abrem no YouTube)")
    }
    private fun songRow(list: List<Item>, index: Int, song: Item) = row(song, false, { addToPlaylist(song) }) { playSongs(list, index) }
    private fun showPlaylist(name: String) {
        content.removeAllViews()
        val songs = store.list("pl_$name")
        section(name)
        songs.forEachIndexed { i, s -> songRow(songs, i, s) }
        button("Excluir playlist") { store.deletePlaylist(name); home() }
        button("Voltar") { home() }
    }
    private fun showQueue() {
        val c = controller ?: return
        val titles = Array(c.mediaItemCount) { "${if (it == c.currentMediaItemIndex) "▶ " else ""}${c.getMediaItemAt(it).mediaMetadata.title}" }
        if (titles.isEmpty()) toast("Fila vazia")
        else AlertDialog.Builder(this).setTitle("Fila").setItems(titles) { _, i -> c.seekTo(i, 0); c.play() }.show()
    }
    private fun addToPlaylist(song: Item) {
        val names = store.playlists()
        AlertDialog.Builder(this).setTitle("Adicionar a").setItems((names + "+ Nova playlist").toTypedArray()) { _, i ->
            if (i < names.size) { store.addToPlaylist(names[i], song); toast("Adicionada") }
            else askText("Nome da playlist") { store.addToPlaylist(it, song); home() }
        }.show()
    }
    private fun askText(title: String, done: (String) -> Unit) {
        val field = EditText(this)
        AlertDialog.Builder(this).setTitle(title).setView(field).setNegativeButton("Cancelar", null)
            .setPositiveButton("OK") { _, _ -> val t = field.text.toString().trim(); if (t.isNotEmpty()) done(t) }.show()
    }
    private fun playSongs(list: List<Item>, index: Int) {
        val c = controller ?: return toast("Player iniciando, toque de novo")
        BubbleService.videoId = ""
        c.setMediaItems(list.map { PlaybackService.mediaItem(it) }, index, 0)
        c.prepare()
        c.play()
        store.addHistory("songs", list[index])
    }
    private fun musicPlayer() {
        playerBox.removeAllViews()
        val box = ui.column(12).apply { background = ui.shape(radius = 22) }
        val head = ui.row()
        val cover = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.DKGRAY) }
        head.addView(cover, LinearLayout.LayoutParams(ui.px(52), ui.px(52)).apply { rightMargin = ui.px(10) })
        val info = ui.column()
        val title = ui.text("Nada tocando", 16f, ui.fg, 1)
        val artist = ui.text("", 13f, ui.dim, 1)
        info.addView(title)
        info.addView(artist)
        head.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        val seek = ui.slider(1000, 0, false) { val c = controller; if (c != null && c.duration > 0) c.seekTo(c.duration * it / 1000) }
        val play = ui.button("▶", true) { val c = controller; if (c != null) { if (c.isPlaying) c.pause() else c.play() } }
        val shuffle = ui.button("⇄") { val c = controller; if (c != null) c.shuffleModeEnabled = !c.shuffleModeEnabled }
        val repeat = ui.button("↻") { val c = controller; if (c != null) c.repeatMode = (c.repeatMode + 1) % 3 }
        val controls = ui.row()
        listOf(shuffle, ui.button("⏮") { controller?.seekToPrevious() }, play, ui.button("⏭") { controller?.seekToNext() }, repeat)
            .forEach { controls.addView(ui.gap(it, 2, 1f)) }
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val volume = ui.slider(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC)) { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) }
        val volumeRow = ui.row()
        volumeRow.addView(ui.text("🔈", 14f))
        volumeRow.addView(volume, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(head)
        box.addView(seek)
        box.addView(controls)
        box.addView(volumeRow)
        playerBox.addView(box)
        var shown: Uri? = null
        fun refresh(c: MediaController) {
            val m = c.mediaMetadata
            title.text = m.title ?: "Nada tocando"
            artist.text = m.artist ?: ""
            play.text = if (c.isPlaying) "⏸" else "▶"
            shuffle.alpha = if (c.shuffleModeEnabled) 1f else .45f
            repeat.alpha = if (c.repeatMode == Player.REPEAT_MODE_OFF) .45f else 1f
            repeat.text = if (c.repeatMode == Player.REPEAT_MODE_ONE) "↻1" else "↻"
            val uri = c.currentMediaItem?.mediaId?.let(Uri::parse)
            if (uri != shown) {
                shown = uri
                cover.setImageBitmap(null)
                if (uri != null && uri.scheme == "content" && thumbs()) io.execute {
                    val bmp = runCatching { contentResolver.loadThumbnail(uri, Size(ui.px(52), ui.px(52)), null) }.getOrNull()
                    main.post { if (shown == uri) cover.setImageBitmap(bmp) }
                }
            }
        }
        future = PlaybackService.connect(this) { c ->
            controller = c
            c.addListener(object : Player.Listener { override fun onEvents(player: Player, events: Player.Events) { refresh(c) } })
            refresh(c)
            val run = object : Runnable {
                override fun run() {
                    if (!seek.isPressed && c.duration > 0) seek.progress = (c.currentPosition * 1000 / c.duration).toInt()
                    main.postDelayed(this, if (prefs.eco) 2000L else 1000L)
                }
            }
            tick = run
            main.post(run)
        }
    }
    private fun releaseMusic() {
        if (future == null) return
        tick?.let { main.removeCallbacks(it) }
        tick = null
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
    }
    private fun toast(t: String) { Toast.makeText(this, t, Toast.LENGTH_SHORT).show() }
    companion object {
        fun enableBubble(a: Activity) {
            if (Settings.canDrawOverlays(a)) { BubbleService.start(a); Toast.makeText(a, "Bolinha ligada", Toast.LENGTH_SHORT).show() }
            else {
                Toast.makeText(a, "Autorize a sobreposição e toque de novo", Toast.LENGTH_LONG).show()
                a.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${a.packageName}")))
            }
        }
    }
}
