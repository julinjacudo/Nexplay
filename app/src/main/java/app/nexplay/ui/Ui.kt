package app.nexplay.ui
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import app.nexplay.core.Prefs
class Ui(val c: Context) {
    private val light = Prefs(c).b("light")
    val bg = if (light) Color.rgb(245, 245, 245) else Color.rgb(10, 10, 11)
    val card = if (light) Color.WHITE else Color.rgb(28, 28, 31)
    val fg = if (light) Color.rgb(16, 16, 16) else Color.WHITE
    val dim = if (light) Color.rgb(95, 95, 100) else Color.rgb(160, 160, 166)
    private val line = if (light) Color.argb(30, 0, 0, 0) else Color.argb(36, 255, 255, 255)
    fun px(d: Int) = (d * c.resources.displayMetrics.density).toInt()
    fun shape(color: Int = card, radius: Int = 16) = GradientDrawable().apply { setColor(color); cornerRadius = px(radius).toFloat(); setStroke(px(1), line) }
    fun column(pad: Int = 0) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(px(pad), px(pad), px(pad), px(pad)) }
    fun row() = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
    fun text(t: CharSequence, size: Float = 15f, color: Int = fg, lines: Int = 0) = TextView(c).apply {
        text = t; textSize = size; setTextColor(color); setPadding(0, px(4), 0, px(4))
        if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    }
    fun button(t: String, strong: Boolean = false, onClick: (View) -> Unit) = TextView(c).apply {
        text = t; textSize = 15f; gravity = Gravity.CENTER
        setTextColor(if (strong) bg else fg)
        background = RippleDrawable(ColorStateList.valueOf(line), shape(if (strong) fg else card, 24), null)
        minHeight = px(48); minWidth = px(48); setPadding(px(12), px(8), px(12), px(8))
        isClickable = true; isFocusable = true
        setOnClickListener(onClick)
    }
    fun input(hint: String) = EditText(c).apply {
        this.hint = hint; setTextColor(fg); setHintTextColor(dim); textSize = 15f; isSingleLine = true
        background = shape(card, 24); minHeight = px(48); setPadding(px(18), px(8), px(18), px(8))
    }
    fun slider(max: Int, value: Int, live: Boolean = true, onChange: (Int) -> Unit) = SeekBar(c).apply {
        this.max = max; progress = value; setPadding(px(16), px(14), px(16), px(14))
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { if (user && live) onChange(p) }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) { if (!live) onChange(s.progress) }
        })
    }
    fun <T : View> gap(v: T, top: Int = 8, weight: Float = 0f): T {
        v.layoutParams = LinearLayout.LayoutParams(if (weight > 0) 0 else LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, weight).apply { setMargins(px(3), px(top), px(3), 0) }
        return v
    }
}
