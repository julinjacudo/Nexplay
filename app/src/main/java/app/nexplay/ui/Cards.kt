package app.nexplay.ui
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.nexplay.core.Images
import app.nexplay.core.Item
fun Ui.picture(url: String, radius: Int) = ImageView(c).apply {
    scaleType = ImageView.ScaleType.CENTER_CROP
    background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(70, 70, 78), Color.rgb(28, 28, 32))).apply { cornerRadius = px(radius).toFloat() }
    outlineProvider = ViewOutlineProvider.BACKGROUND
    clipToOutline = true
    Images.load(this, url)
}
fun Ui.videoCard(item: Item, images: Boolean, onClick: () -> Unit): View {
    val card = column().apply { isClickable = true; setOnClickListener { onClick() }; setPadding(0, 0, 0, px(14)) }
    if (images) {
        val frame = FrameLayout(c)
        val height = (c.resources.displayMetrics.widthPixels - px(28)) * 9 / 16
        frame.addView(picture(item.thumb, 18), FrameLayout.LayoutParams(-1, height))
        if (item.duration.isNotEmpty()) frame.addView(TextView(c).apply {
            text = item.duration; textSize = 12f; setTextColor(Color.WHITE); setPadding(px(6), px(2), px(6), px(2))
            background = shape(Color.argb(200, 0, 0, 0), 6)
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, px(10), px(10)) })
        card.addView(frame)
    }
    val line = row().apply { setPadding(0, px(8), 0, 0); gravity = Gravity.TOP }
    line.addView(TextView(c).apply {
        text = item.by.take(1).uppercase(); gravity = Gravity.CENTER; setTextColor(fg); textSize = 15f; background = shape(this@videoCard.card, 20)
    }, LinearLayout.LayoutParams(px(38), px(38)).apply { rightMargin = px(10) })
    val info = column()
    info.addView(text(item.title, 15f, fg, 2))
    info.addView(text(listOf(item.by, if (images) "" else item.duration).filter { it.isNotEmpty() }.joinToString(" • "), 12f, dim, 1))
    line.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
    card.addView(line)
    return card
}
fun Ui.itemRow(item: Item, images: Boolean, wide: Boolean, onLong: (() -> Unit)? = null, onClick: () -> Unit): View {
    val line = row().apply {
        background = shape(radius = 14)
        setPadding(px(8), px(8), px(10), px(8))
        isClickable = true
        setOnClickListener { onClick() }
        if (onLong != null) setOnLongClickListener { onLong(); true }
    }
    if (images) line.addView(picture(item.thumb, 10), LinearLayout.LayoutParams(px(if (wide) 96 else 48), px(if (wide) 54 else 48)).apply { rightMargin = px(10) })
    val info = column()
    info.addView(text(item.title, 14f, fg, if (wide) 2 else 1))
    info.addView(text(listOf(item.by, item.duration).filter { it.isNotEmpty() }.joinToString(" • "), 12f, dim, 1))
    line.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
    return gap(line, 6)
}
