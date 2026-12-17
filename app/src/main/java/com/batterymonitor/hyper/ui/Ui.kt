package com.batterymonitor.hyper.ui

import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.batterymonitor.hyper.model.Cat
import kotlin.math.roundToInt

/** Dark palette shared by all screens. */
object Palette {
    val BG = Color.parseColor("#0F1216")
    val BG_BAR = Color.parseColor("#12171D")
    val CARD = Color.parseColor("#171C22")
    val STROKE = Color.parseColor("#232B34")
    val CHIP_BG = Color.parseColor("#1E262E")
    val ACCENT = Color.parseColor("#4ADE80")
    val TEXT = Color.parseColor("#E6EDF3")
    val DIM = Color.parseColor("#8B98A5")
    val WARN = Color.parseColor("#F59E0B")
    val DANGER = Color.parseColor("#EF4444")
    val BLUE = Color.parseColor("#60A5FA")
    val PURPLE = Color.parseColor("#A78BFA")
    val PINK = Color.parseColor("#F472B6")
    val ORANGE = Color.parseColor("#FB923C")

    fun category(cat: String?): Int = when (cat) {
        Cat.HARDWARE -> WARN
        Cat.SYSTEM -> BLUE
        Cat.WAKELOCK -> PURPLE
        Cat.KERNEL_WL -> PINK
        Cat.APP -> ACCENT
        else -> DIM
    }

    fun severity(sev: Int): Int = when (sev) {
        3 -> DANGER
        2 -> ORANGE
        else -> WARN
    }
}

fun dp(v: Float): Int = (v * Resources.getSystem().displayMetrics.density + 0.5f).roundToInt()

fun roundedDrawable(fill: Int, radiusDp: Float, stroke: Int? = null, strokeDp: Float = 1f): GradientDrawable {
    val g = GradientDrawable()
    g.shape = GradientDrawable.RECTANGLE
    g.cornerRadius = dp(radiusDp).toFloat()
    g.setColor(fill)
    if (stroke != null) g.setStroke(dp(strokeDp).coerceAtLeast(1), stroke)
    return g
}

fun ovalDrawable(color: Int): GradientDrawable {
    val g = GradientDrawable()
    g.shape = GradientDrawable.OVAL
    g.setColor(color)
    return g
}

fun Context.tv(text: CharSequence, sizeSp: Float, color: Int, bold: Boolean = false, medium: Boolean = false): TextView {
    val t = TextView(this)
    t.text = text
    t.setTextSize(sizeSp)
    t.setTextColor(color)
    t.typeface = when {
        bold -> Typeface.DEFAULT_BOLD
        medium -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
        else -> Typeface.DEFAULT
    }
    t.includeFontPadding = false
    return t
}

/** Small rounded clickable label used for buttons and filter pills. */
fun Context.pillButton(
    text: String,
    accent: Boolean = false,
    small: Boolean = false,
    textColorOverride: Int? = null,
    onClick: () -> Unit
): TextView {
    val t = tv(
        text,
        if (small) 11.5f else 13f,
        textColorOverride ?: if (accent) Palette.BG else Palette.TEXT,
        bold = true
    )
    t.gravity = Gravity.CENTER
    val h = dp(if (small) 6f else 9f)
    val v = dp(if (small) 10f else 14f)
    t.setPadding(v, h, v, h)
    t.background = if (accent) roundedDrawable(Palette.ACCENT, 10f)
    else roundedDrawable(Palette.CHIP_BG, 10f, Palette.STROKE, 1f)
    t.isClickable = true
    t.setOnClickListener { onClick() }
    return t
}

/** Vertical card with the standard background, radius and padding. */
fun Context.cardContainer(): LinearLayout {
    val c = LinearLayout(this)
    c.orientation = LinearLayout.VERTICAL
    c.background = roundedDrawable(Palette.CARD, 16f, Palette.STROKE, 1f)
    c.setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
    return c
}
