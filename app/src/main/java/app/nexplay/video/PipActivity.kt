package app.nexplay.video
import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import androidx.core.content.ContextCompat
import app.nexplay.R
import app.nexplay.media.PlaybackService
import app.nexplay.overlay.BubbleService
class PipActivity : Activity() {
    private var web: VideoWeb? = null
    private val main = Handler(Looper.getMainLooper())
    private var entered = false
    private val toggle = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { web?.toggle() } }
    private val tick = object : Runnable {
        override fun run() {
            web?.status { pos, _ -> BubbleService.position = pos }
            main.postDelayed(this, 1500)
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        instance = this
        ContextCompat.registerReceiver(this, toggle, IntentFilter(TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED)
        load()
        main.postDelayed(tick, 3000)
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        load()
    }
    private fun load() {
        PlaybackService.active?.pause()
        web?.release()
        web = VideoWeb(this, BubbleService.videoId, BubbleService.position, true).also { setContentView(it) }
    }
    private fun pipParams() = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).setActions(listOf(
        RemoteAction(Icon.createWithResource(this, R.drawable.ic_stat), "Tocar ou pausar", "Tocar ou pausar",
            PendingIntent.getBroadcast(this, 0, Intent(TOGGLE).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE)))).build()
    private fun pip() { runCatching { enterPictureInPictureMode(pipParams()) } }
    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (focus && !entered) { entered = true; pip() }
    }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        pip()
    }
    override fun onPictureInPictureModeChanged(inPip: Boolean, config: Configuration) {
        super.onPictureInPictureModeChanged(inPip, config)
        small = inPip
    }
    override fun onStop() {
        super.onStop()
        web?.pause()
        finishAndRemoveTask()
    }
    override fun onDestroy() {
        main.removeCallbacks(tick)
        unregisterReceiver(toggle)
        web?.release()
        web = null
        if (instance === this) { instance = null; small = false }
        super.onDestroy()
    }
    companion object {
        private const val TOGGLE = "app.nexplay.TOGGLE"
        private var instance: PipActivity? = null
        private var small = false
        val active get() = instance != null
        fun open(c: Context) = c.startActivity(Intent(c, PipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun close() { instance?.finishAndRemoveTask() }
    }
}
