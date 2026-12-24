package app.nexplay.overlay
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import app.nexplay.R
import app.nexplay.core.Prefs
import app.nexplay.media.PlaybackService
import app.nexplay.ui.MainActivity
import app.nexplay.ui.Ui
import app.nexplay.video.VideoWeb
import com.google.common.util.concurrent.ListenableFuture
import kotlin.math.abs
class BubbleService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private lateinit var ui: Ui
    private lateinit var ball: TextView
    private lateinit var ballParams: WindowManager.LayoutParams
    private var ready = false
    private var panel: View? = null
    private var web: VideoWeb? = null
    private var webPanel: LinearLayout? = null
    private var webParams: WindowManager.LayoutParams? = null
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var listener: Player.Listener? = null
    private val main = Handler(Looper.getMainLooper())
    private var tick: Runnable? = null
    private val screenOff = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { web?.pause() } }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        ui = Ui(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        notifyForeground()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        createBall()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        PlaybackService.onMusicStart = { closeVideo() }
        ready = true
        running = true
    }
    private fun notifyForeground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("bubble", "Bolinha flutuante", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, BubbleService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "bubble").setSmallIcon(R.drawable.ic_stat).setContentTitle("NEXPLAY")
            .setContentText(if (videoId.isEmpty() || prefs.music) "Bolinha ativa" else videoTitle).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Fechar bolinha", stop).build()).build()
        ServiceCompat.startForeground(this, 7, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop" || !ready) { stopSelf(); return START_NOT_STICKY }
        notifyForeground()
        styleBall()
        if (intent?.action == "video") openVideo(position)
        return START_NOT_STICKY
    }
    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT)
        .apply { gravity = Gravity.TOP or Gravity.START }
    private fun screenW() = resources.displayMetrics.widthPixels
    private fun screenH() = resources.displayMetrics.heightPixels
    private fun createBall() {
        ball = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Color.WHITE) }
        ballParams = params(1, 1)
        styleBall()
        ballParams.x = prefs.i("bx", 0)
        ballParams.y = prefs.i("by", ui.px(160))
        clamp()
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        ball.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = ballParams.x; startY = ballParams.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val slop = ui.px(prefs.i("slop", 8))
                    if (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop) moved = true
                    if (moved) {
                        ballParams.x = startX + (e.rawX - downX).toInt()
                        ballParams.y = startY + (e.rawY - downY).toInt()
                        wm.updateViewLayout(v, ballParams)
                    }
                }
                MotionEvent.ACTION_UP ->
                    if (!moved) { v.performClick(); tap() }
                    else if (e.rawY > screenH() - ui.px(90)) { Toast.makeText(this, "Bolinha fechada", Toast.LENGTH_SHORT).show(); stopSelf() }
                    else snap()
            }
            true
        }
        wm.addView(ball, ballParams)
    }
    private fun styleBall() {
        val size = ui.px(prefs.i("size", 56))
        ball.text = if (prefs.music) "♫" else "▶"
        ball.textSize = prefs.i("size", 56) / 2.6f
        ball.background = GradientDrawable().apply {
            if (prefs.music) { shape = GradientDrawable.RECTANGLE; cornerRadius = size / 3.2f; setColor(Color.BLACK); setStroke(ui.px(2), Color.rgb(170, 170, 170)) }
            else { shape = GradientDrawable.OVAL; setColor(Color.rgb(45, 45, 50)); setStroke(ui.px(2), Color.WHITE) }
        }
        ball.alpha = prefs.i("alpha", 85) / 100f
        ballParams.width = size
        ballParams.height = size
        if (ball.isAttachedToWindow) wm.updateViewLayout(ball, ballParams)
    }
    private fun clamp() {
        ballParams.x = ballParams.x.coerceIn(0, maxOf(0, screenW() - ballParams.width))
        ballParams.y = ballParams.y.coerceIn(ui.px(32), maxOf(ui.px(32), screenH() - ballParams.height - ui.px(56)))
    }
    private fun snap() {
        val from = ballParams.x
        clamp()
        val to = if (from + ballParams.width / 2 < screenW() / 2) 0 else screenW() - ballParams.width
        prefs.set("bx", to)
        prefs.set("by", ballParams.y)
        if (!prefs.animations) { ballParams.x = to; wm.updateViewLayout(ball, ballParams); return }
        ValueAnimator.ofInt(from, to).apply {
            duration = 160
            addUpdateListener { if (ball.isAttachedToWindow) { ballParams.x = it.animatedValue as Int; wm.updateViewLayout(ball, ballParams) } }
        }.start()
    }
    private fun tap() {
        if (prefs.music) { if (panel == null) openMusic() else closeMusic() }
        else if (videoId.isNotEmpty()) openVideo(position)
        else openApp()
    }
    private fun openApp() = startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    private fun openMusic() {
        val box = ui.column(14).apply { background = ui.shape(Color.argb(238, 18, 18, 20), 24) }
        val title = ui.text("Nada tocando", 16f, Color.WHITE, 1)
        val artist = ui.text("", 13f, Color.LTGRAY, 1)
        val play = ui.button("▶") { val c = controller; if (c != null) { if (c.isPlaying) c.pause() else c.play() } }
        val controls = ui.row()
        controls.addView(ui.gap(ui.button("⏮") { controller?.seekToPrevious() }, 8, 1f))
        controls.addView(ui.gap(play, 8, 1f))
        controls.addView(ui.gap(ui.button("⏭") { controller?.seekToNext() }, 8, 1f))
        box.addView(title)
        box.addView(artist)
        box.addView(controls)
        box.addView(ui.gap(ui.button("Abrir app") { closeMusic(); openApp() }))
        box.addView(ui.gap(ui.button("Fechar painel") { closeMusic() }))
        panel = box
        wm.addView(box, params(minOf(ui.px(280), screenW() - ui.px(24)), WindowManager.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER })
        future = PlaybackService.connect(this) { c ->
            controller = c
            fun refresh() {
                val m = c.mediaMetadata
                title.text = m.title ?: "Nada tocando"
                artist.text = if (c.isPlaying) "● tocando  ${m.artist ?: ""}" else (m.artist ?: "")
                play.text = if (c.isPlaying) "⏸" else "▶"
            }
            val l = object : Player.Listener { override fun onEvents(player: Player, events: Player.Events) { refresh() } }
            listener = l
            c.addListener(l)
            refresh()
        }
    }
    private fun closeMusic() {
        panel?.let { wm.removeView(it) }
        panel = null
        listener?.let { controller?.removeListener(it) }
        future?.let { MediaController.releaseFuture(it) }
        controller = null
        future = null
        listener = null
    }
    private fun openVideo(start: Int) {
        if (web != null) closeVideo()
        closeMusic()
        PlaybackService.active?.pause()
        val box = ui.column(6).apply { background = ui.shape(Color.argb(242, 14, 14, 16), 18) }
        val minW = ui.px(212)
        val maxW = maxOf(minW, screenW())
        val width = prefs.i("vw", ui.px(300)).coerceIn(minW, maxW)
        val p = params(width, WindowManager.LayoutParams.WRAP_CONTENT).apply { x = (screenW() - width) / 2; y = ui.px(70) }
        val header = ui.row()
        val title = ui.text("☰ $videoTitle", 13f, Color.WHITE, 1)
        header.addView(title, LinearLayout.LayoutParams(0, ui.px(40), 1f))
        header.addView(ui.button("—") { closeVideo() })
        header.addView(ui.button("✕") { videoId = ""; closeVideo() })
        var dx = 0f
        var dy = 0f
        var ox = 0
        var oy = 0
        title.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) { dx = e.rawX; dy = e.rawY; ox = p.x; oy = p.y }
            else if (e.action == MotionEvent.ACTION_MOVE) { p.x = ox + (e.rawX - dx).toInt(); p.y = maxOf(0, oy + (e.rawY - dy).toInt()); wm.updateViewLayout(box, p) }
            true
        }
        val player = VideoWeb(this, videoId, start, true)
        fun heightFor(w: Int) = maxOf(ui.px(200), (w - ui.px(12)) * 9 / 16)
        val time = ui.text("0:00", 12f, Color.LTGRAY)
        val seek = ui.slider(1, 0, false) { player.seek(it) }
        val audio = getSystemService(AudioManager::class.java)
        val volume = ui.slider(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC)) { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) }
        val actions = ui.row()
        actions.addView(ui.gap(ui.button("⏯") { player.toggle() }, 2, 1f))
        actions.addView(ui.gap(ui.button("Abrir app") { closeVideo(); openApp() }, 2, 2f))
        val resize = ui.button("⤡") {}
        var rx = 0f
        var rw = 0
        resize.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) { rx = e.rawX; rw = p.width }
            else if (e.action == MotionEvent.ACTION_MOVE) {
                p.width = (rw + (e.rawX - rx).toInt()).coerceIn(minW, maxOf(minW, screenW()))
                val lp = player.layoutParams
                lp.height = heightFor(p.width)
                player.layoutParams = lp
                wm.updateViewLayout(box, p)
            } else if (e.action == MotionEvent.ACTION_UP) prefs.set("vw", p.width)
            true
        }
        actions.addView(ui.gap(resize, 2, 1f))
        box.addView(header)
        box.addView(player, LinearLayout.LayoutParams(-1, heightFor(width)))
        box.addView(seek)
        box.addView(time)
        box.addView(ui.text("Volume", 12f, Color.LTGRAY))
        box.addView(volume)
        box.addView(actions)
        web = player
        webPanel = box
        webParams = p
        wm.addView(box, p)
        ball.visibility = View.GONE
        val run = object : Runnable {
            override fun run() {
                web?.status { pos, total ->
                    position = pos
                    if (total != seek.max && total > 0) seek.max = total
                    if (!seek.isPressed) seek.progress = pos
                    time.text = "%d:%02d / %d:%02d".format(pos / 60, pos % 60, total / 60, total % 60)
                }
                main.postDelayed(this, if (prefs.eco) 2000L else 1000L)
            }
        }
        tick = run
        main.post(run)
    }
    private fun closeVideo() {
        tick?.let { main.removeCallbacks(it) }
        tick = null
        webPanel?.let { wm.removeView(it) }
        web?.release()
        web = null
        webPanel = null
        webParams = null
        if (::ball.isInitialized) ball.visibility = View.VISIBLE
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!ready) return
        clamp()
        wm.updateViewLayout(ball, ballParams)
        val box = webPanel ?: return
        val p = webParams ?: return
        p.x = 0
        p.y = ui.px(24)
        wm.updateViewLayout(box, p)
    }
    override fun onDestroy() {
        if (ready) {
            closeVideo()
            closeMusic()
            wm.removeView(ball)
            unregisterReceiver(screenOff)
            PlaybackService.onMusicStart = null
            ready = false
        }
        running = false
        super.onDestroy()
    }
    companion object {
        var running = false
        var videoId = ""
        var videoTitle = ""
        var position = 0
        fun start(c: Context, action: String? = null) { c.startForegroundService(Intent(c, BubbleService::class.java).setAction(action)) }
        fun stop(c: Context) { c.stopService(Intent(c, BubbleService::class.java)) }
    }
}
