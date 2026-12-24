package app.nexplay.ui
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import app.nexplay.core.Audius
import app.nexplay.core.Feed
import app.nexplay.core.Item
import app.nexplay.core.Net
import app.nexplay.core.Prefs
import app.nexplay.core.Store
import app.nexplay.core.YouTube
import app.nexplay.overlay.BubbleService
import app.nexplay.video.PipActivity
import app.nexplay.video.VideoWeb
import app.nexplay.media.PlaybackService
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var store: Store
    private lateinit var ui: Ui
    private lateinit var content: LinearLayout
    private lateinit var playerBox: LinearLayout
    private lateinit var search: EditText
    private var web: VideoWeb? = null
    private var music: MusicView? = null
    private var tab = 0
    private var request = 0
    private val main = Handler(Looper.getMainLooper())
    private var tick: Runnable? = null
    private var askedMode = false
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        store = Store(this)
        tab = state?.getInt("tab") ?: 0
        if (!prefs.b("onboarded")) { startActivity(Intent(this, OnboardingActivity::class.java)); finish(); return }
        if (state == null && prefs.b("autobubble") && Settings.canDrawOverlays(this)) BubbleService.start(this)
    }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab) }
    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        PipActivity.close()
        if (!prefs.b("lastmode", true) && !askedMode) {
            askedMode = true
            AlertDialog.Builder(this).setTitle("Qual modo?").setItems(arrayOf("Normal", "Música")) { _, i -> prefs.mode = if (i == 0) "normal" else "music"; build() }
                .setOnCancelListener { build() }.show()
        } else build()
    }
    private fun build() {
        release()
        ui = Ui(this)
        val root = ui.column().apply {
            fitsSystemWindows = true
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(if (prefs.b("light")) Color.WHITE else Color.rgb(34, 34, 40), ui.bg, ui.bg))
        }
        val top = ui.row().apply { setPadding(ui.px(16), ui.px(10), ui.px(12), 0) }
        top.addView(ui.text(if (prefs.music) "NEXPLAY ♫" else "▶ NEXPLAY", 23f).apply { letterSpacing = .06f; paint.isFakeBoldText = true }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(ui.button("● Bolinha") { enableBubble(this) })
        root.addView(top)
        search = ui.input(if (prefs.music) "Buscar música ou artista" else "Pesquisar vídeos")
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH
        search.setOnEditorActionListener { _, _, _ -> search(search.text.toString()); true }
        root.addView(ui.gap(search, 10).apply { (layoutParams as LinearLayout.LayoutParams).setMargins(ui.px(14), ui.px(10), ui.px(14), 0) })
        playerBox = ui.column()
        content = ui.column(14)
        if (!prefs.music) root.addView(playerBox)
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        if (prefs.music) {
            music = MusicView(ui, true)
            root.addView(ui.gap(music!!.view, 4))
        }
        val nav = ui.row().apply { setPadding(ui.px(8), ui.px(4), ui.px(8), ui.px(8)) }
        listOf("⌂ Início", "≡ Biblioteca", "? Tutorial", "⚙ Ajustes").forEachIndexed { i, name ->
            nav.addView(ui.gap(ui.button(name, i == tab) {
                if (i == 3) startActivity(Intent(this, SettingsActivity::class.java)) else { tab = i; build() }
            }.apply { textSize = 12f; setPadding(ui.px(4), 0, ui.px(4), 0); maxLines = 1 }, 0, 1f))
        }
        root.addView(nav)
        setContentView(root)
        show()
        if (!prefs.music && BubbleService.videoId.isNotEmpty()) showVideo(false)
    }
    private fun show() {
        request++
        content.removeAllViews()
        when (tab) { 1 -> library(); 2 -> tutorial(); else -> home() }
    }
    private fun section(t: String) = content.addView(ui.gap(ui.text(t, 18f), 14))
    private fun note(t: String) = content.addView(ui.text(t, 14f, ui.dim))
    private fun button(t: String, action: () -> Unit) = content.addView(ui.gap(ui.button(t) { action() }))
    private fun thumbs() = !prefs.eco && prefs.b("thumbs", true)
    private fun video(item: Item) = content.addView(ui.videoCard(item, thumbs()) { play(item) })
    private fun song(list: List<Item>, i: Int) = content.addView(ui.itemRow(list[i], thumbs(), false, { addToPlaylist(list[i]) }) {
        if (music?.play(list, i) != true) toast("Player iniciando, toque de novo")
    })
    private fun chips() {
        val queries = store.queries(if (prefs.music) "music" else "video")
        val line = ui.row()
        line.addView(ui.button("✦ Para você") { search.setText(""); show() })
        queries.forEach { q -> line.addView(ui.button(q) { search.setText(q); search(q) }.apply { layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.px(6) } }) }
        content.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(line) })
    }
    private fun home() {
        chips()
        if (!prefs.music && prefs.s("apikey").isEmpty()) {
            section("Falta um passo")
            note("Para ver vídeos, coloque sua chave gratuita do YouTube.")
            button("Ver o tutorial") { tab = 2; build() }
            return
        }
        val status = ui.text("Montando sua página…", 14f, ui.dim)
        content.addView(status)
        val mine = ++request
        fun load(refresh: Boolean) = Feed.forYou(this, prefs.music, refresh) { result ->
            if (mine != request) return@forYou
            content.removeView(status)
            result.onSuccess { list ->
                section("Para você")
                if (prefs.music) list.indices.forEach { song(list, it) } else list.forEach { video(it) }
                button("↻ Atualizar") { request++; content.removeAllViews(); chips(); content.addView(status); status.text = "Atualizando…"; load(true) }
            }.onFailure {
                note("Não carregou: ${it.message}")
                button("Tentar de novo") { show() }
            }
        }
        load(false)
    }
    private fun search(text: String) {
        val query = text.trim()
        if (query.isEmpty()) return
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(search.windowToken, 0)
        val isMusic = prefs.music
        val key = prefs.s("apikey")
        if (!isMusic && key.isEmpty()) { tab = 2; build(); return }
        if (tab != 0) { tab = 0; build(); search.setText(query) }
        store.addQuery(if (isMusic) "music" else "video", query)
        content.removeAllViews()
        chips()
        if (isMusic) {
            val local = deviceSongs().filter { it.title.contains(query, true) || it.by.contains(query, true) }
            if (local.isNotEmpty()) { section("No aparelho"); local.indices.take(20).forEach { song(local, it) } }
        }
        val status = ui.text("Buscando…", 14f, ui.dim)
        content.addView(status)
        val mine = ++request
        Net.run({ if (isMusic) Audius.search(query) else YouTube.search(key, query) }) { result ->
            if (mine != request) return@run
            content.removeView(status)
            result.onSuccess { list ->
                section(if (isMusic) "Online (Audius)" else "Resultados")
                if (list.isEmpty()) note("Nada encontrado.")
                if (isMusic) list.indices.forEach { song(list, it) } else list.forEach { video(it) }
            }.onFailure { note("Falha na busca: ${it.message}") }
            if (isMusic) button("Não achou? Abrir no YouTube") { open("https://www.youtube.com/results?search_query=${Uri.encode(query)}") }
        }
    }
    private fun library() {
        if (prefs.music) {
            section("Playlists")
            val names = store.playlists()
            if (names.isEmpty()) note("Segure uma música para adicionar a uma playlist.")
            names.forEach { name -> button("≡  $name (${store.list("pl_$name").size})") { showPlaylist(name) } }
            button("Ver fila de reprodução") { showQueue() }
            button("Tocar um link de áudio (https)") { askText("Link direto do áudio") { url ->
                if (!url.startsWith("https://")) toast("Use um link https")
                else music?.play(listOf(Item(url, Uri.parse(url).lastPathSegment ?: url, "Link")), 0)
            } }
            val history = store.list("songs")
            if (history.isNotEmpty()) { section("Histórico"); history.indices.take(10).forEach { song(history, it) } }
            section("No aparelho")
            if (checkSelfPermission(audioPermission()) != PackageManager.PERMISSION_GRANTED) button("Permitir acesso às músicas") { requestPermissions(arrayOf(audioPermission()), 2) }
            else {
                val songs = deviceSongs()
                if (songs.isEmpty()) note("Nenhum arquivo de música encontrado.")
                songs.indices.take(if (prefs.eco) 40 else 150).forEach { song(songs, it) }
            }
        } else {
            section("Histórico")
            val history = store.list("videos")
            if (history.isEmpty()) note("Os vídeos que você assistir aparecem aqui.")
            history.forEach { video(it) }
            if (history.isNotEmpty()) button("Limpar histórico") { store.save("videos", emptyList()); show() }
        }
    }
    private fun tutorial() {
        fun step(n: Int, title: String, body: String) {
            val card = ui.column(16).apply { background = ui.shape(radius = 18) }
            card.addView(ui.text("$n. $title", 16f))
            card.addView(ui.text(body, 14f, ui.dim))
            content.addView(ui.gap(card, 10))
        }
        section("Como colocar sua chave do YouTube")
        step(1, "Entre no Google Cloud", "Toque no botão abaixo e entre com sua conta Google.")
        button("Abrir Google Cloud") { open("https://console.cloud.google.com/projectcreate") }
        step(2, "Crie um projeto", "Escreva o nome NEXPLAY e toque em Criar.")
        step(3, "Ative a API", "Toque no botão abaixo, confira o projeto no topo e toque em Ativar.")
        button("Abrir YouTube Data API v3") { open("https://console.cloud.google.com/apis/library/youtube.googleapis.com") }
        step(4, "Crie a chave", "Abaixo: Criar credenciais → Chave de API. Em restrições, escolha YouTube Data API v3. Copie a chave.")
        button("Abrir Credenciais") { open("https://console.cloud.google.com/apis/credentials") }
        step(5, "Cole aqui", "A chave fica só no seu celular.")
        val key = ui.input("Cole sua chave").apply { setText(prefs.s("apikey")); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        content.addView(ui.gap(key))
        button("Salvar chave") { prefs.set("apikey", key.text.toString().trim()); toast("Salva"); tab = 0; build() }
        section("Como usar a bolinha")
        step(1, "Ligar", "Toque em ● Bolinha e autorize \"Sobrepor a outros apps\".")
        step(2, "Modo Normal", "Toque na bolinha para abrir o menu Para você. Escolha um vídeo e ele vira Picture-in-Picture. Com o PiP aberto, a bolinha abre o menu para trocar.")
        step(3, "Modo Música", "A bolinha abre o player com capa, progresso e busca. Não precisa de chave.")
        step(4, "Fechar", "Arraste a bolinha até o rodapé da tela.")
        step(5, "Se o PiP não aparecer", "Nas configurações do Android, abra o NEXPLAY e permita Picture-in-picture.")
    }
    private fun play(item: Item) {
        store.addHistory("videos", item)
        BubbleService.videoId = item.id
        BubbleService.videoTitle = item.title
        BubbleService.position = 0
        showVideo(prefs.b("autoplay", true))
    }
    private fun showVideo(autoplay: Boolean) {
        releaseVideo()
        PlaybackService.active?.pause()
        val player = VideoWeb(this, BubbleService.videoId, BubbleService.position, autoplay)
        web = player
        val height = maxOf(ui.px(200), minOf(resources.displayMetrics.widthPixels * 9 / 16, resources.displayMetrics.heightPixels / 2))
        playerBox.addView(player, LinearLayout.LayoutParams(-1, height).apply { topMargin = ui.px(8) })
        val bar = ui.row().apply { setPadding(ui.px(12), ui.px(4), ui.px(12), 0) }
        bar.addView(ui.text(BubbleService.videoTitle, 13f, ui.fg, 2), LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(ui.button("⧉ PiP") { float() })
        bar.addView(ui.button("✕") { releaseVideo(); BubbleService.videoId = "" })
        playerBox.addView(bar)
        val run = object : Runnable {
            override fun run() {
                web?.status { pos, _ -> BubbleService.position = pos }
                main.postDelayed(this, 1500)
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
        if (::playerBox.isInitialized) playerBox.removeAllViews()
    }
    private fun release() {
        request++
        releaseVideo()
        music?.release()
        music = null
    }
    private fun float() {
        releaseVideo()
        PipActivity.open(this)
    }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (web != null && prefs.b("floatOnLeave", true)) float()
    }
    override fun onStop() {
        release()
        super.onStop()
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
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) { if (::content.isInitialized) show() }
    private fun showPlaylist(name: String) {
        content.removeAllViews()
        val songs = store.list("pl_$name")
        section(name)
        songs.indices.forEach { song(songs, it) }
        button("Excluir playlist") { store.deletePlaylist(name); show() }
        button("Voltar") { show() }
    }
    private fun showQueue() {
        val c = music?.controller ?: return
        val titles = Array(c.mediaItemCount) { "${if (it == c.currentMediaItemIndex) "▶ " else ""}${c.getMediaItemAt(it).mediaMetadata.title}" }
        if (titles.isEmpty()) toast("Fila vazia")
        else AlertDialog.Builder(this).setTitle("Fila").setItems(titles) { _, i -> c.seekTo(i, 0); c.play() }.show()
    }
    private fun addToPlaylist(item: Item) {
        val names = store.playlists()
        AlertDialog.Builder(this).setTitle("Adicionar a").setItems((names + "+ Nova playlist").toTypedArray()) { _, i ->
            if (i < names.size) { store.addToPlaylist(names[i], item); toast("Adicionada") }
            else askText("Nome da playlist") { store.addToPlaylist(it, item); toast("Adicionada") }
        }.show()
    }
    private fun askText(title: String, done: (String) -> Unit) {
        val field = EditText(this)
        AlertDialog.Builder(this).setTitle(title).setView(field).setNegativeButton("Cancelar", null)
            .setPositiveButton("OK") { _, _ -> val t = field.text.toString().trim(); if (t.isNotEmpty()) done(t) }.show()
    }
    private fun open(url: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { toast("Nenhum app para abrir o link") } }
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
