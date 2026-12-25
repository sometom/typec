package com.example

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Minimal dark hardware lab styling helpers built strictly on Android SDK APIs.
 */
object UiStyle {
    val BG_CANVAS = Color.parseColor("#111316")
    val BG_CARD = Color.parseColor("#1A1D21")
    val BG_STRIP = Color.parseColor("#15181C")
    val BG_ELEVATED = Color.parseColor("#21262D")
    val BORDER = Color.parseColor("#2A3038")
    val BORDER_STRONG = Color.parseColor("#3B434F")

    val TEXT_PRIMARY = Color.parseColor("#F3F4F6")
    val TEXT_SECONDARY = Color.parseColor("#9CA3AF")
    val TEXT_MUTED = Color.parseColor("#6B7280")

    val ACCENT_OK = Color.parseColor("#34D399")
    val ACCENT_WARN = Color.parseColor("#F59E0B")
    val ACCENT_DROP = Color.parseColor("#F87171")
    val ACCENT_INFO = Color.parseColor("#60A5FA")

    val RIPPLE_LIGHT = Color.parseColor("#28FFFFFF")

    fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    fun dpF(context: Context, value: Float): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            context.resources.displayMetrics
        )

    fun cardBg(context: Context, fill: Int = BG_CARD, stroke: Int = BORDER, radiusDp: Int = 14): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp.toFloat())
            setColor(fill)
            setStroke(dp(context, 1).coerceAtLeast(1), stroke)
        }

    fun pillBg(context: Context, fill: Int, stroke: Int = Color.TRANSPARENT, radiusDp: Int = 20): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(context, radiusDp.toFloat())
            setColor(fill)
            if (stroke != Color.TRANSPARENT) {
                setStroke(dp(context, 1).coerceAtLeast(1), stroke)
            }
        }

    fun rippleBg(
        context: Context,
        fill: Int,
        stroke: Int = BORDER,
        radiusDp: Int = 10
    ): RippleDrawable {
        val content = cardBg(context, fill, stroke, radiusDp)
        return RippleDrawable(ColorStateList.valueOf(RIPPLE_LIGHT), content, null)
    }

    fun severityColor(severity: EventSeverity): Int = when (severity) {
        EventSeverity.OK -> ACCENT_OK
        EventSeverity.WARN -> ACCENT_WARN
        EventSeverity.DROP -> ACCENT_DROP
        EventSeverity.INFO -> ACCENT_INFO
    }

    fun categoryColor(category: EventCategory): Int = when (category) {
        EventCategory.DISPLAY -> ACCENT_INFO
        EventCategory.DP_ALT -> ACCENT_OK
        EventCategory.USB -> Color.parseColor("#A78BFA")
        EventCategory.POWER -> ACCENT_WARN
        EventCategory.LOGCAT -> Color.parseColor("#38BDF8")
        EventCategory.DEX -> Color.parseColor("#2DD4BF")
        EventCategory.STRESS -> Color.parseColor("#F472B6")
        EventCategory.SYSTEM -> TEXT_SECONDARY
    }

    fun makeCard(context: Context, paddingDp: Int = 14): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(context)
            val p = dp(context, paddingDp)
            setPadding(p, p, p, p)
        }

    fun makeLabel(
        context: Context,
        text: String,
        sizeSp: Float = 12f,
        color: Int = TEXT_SECONDARY,
        mono: Boolean = false,
        bold: Boolean = false
    ): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = when {
            mono && bold -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            mono -> Typeface.MONOSPACE
            bold -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
        includeFontPadding = false
    }

    fun makeButton(
        context: Context,
        text: String,
        accent: Int = BG_ELEVATED,
        textColor: Int = TEXT_PRIMARY,
        strokeColor: Int = BORDER_STRONG,
        tag: String? = null,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setTextColor(textColor)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        minHeight = dp(context, 48)
        minimumHeight = dp(context, 48)
        minWidth = dp(context, 48)
        val hp = dp(context, 14)
        setPadding(hp, 0, hp, 0)
        background = rippleBg(context, accent, strokeColor, 10)
        isClickable = true
        isFocusable = true
        contentDescription = tag ?: text
        setOnClickListener { onClick() }
    }

    fun makeChip(
        context: Context,
        label: String,
        selected: Boolean,
        accent: Int = ACCENT_INFO,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        this.text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, if (selected) Typeface.BOLD else Typeface.NORMAL)
        gravity = Gravity.CENTER
        minHeight = dp(context, 48)
        minimumHeight = dp(context, 48)
        val hp = dp(context, 12)
        setPadding(hp, 0, hp, 0)
        updateChipStyle(this, context, selected, accent)
        isClickable = true
        isFocusable = true
        contentDescription = "Filter $label"
        setOnClickListener { onClick() }
    }

    fun updateChipStyle(view: TextView, context: Context, selected: Boolean, accent: Int = ACCENT_INFO) {
        if (selected) {
            val tintBg = Color.argb(44, Color.red(accent), Color.green(accent), Color.blue(accent))
            view.background = rippleBg(context, tintBg, accent, 20)
            view.setTextColor(accent)
            view.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        } else {
            view.background = rippleBg(context, BG_STRIP, BORDER, 20)
            view.setTextColor(TEXT_SECONDARY)
            view.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
    }

    fun makeKeyValueRow(context: Context, label: String, initialValue: String = "—"): Pair<LinearLayout, TextView> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 4), 0, dp(context, 4))
        }
        val keyView = makeLabel(context, label, sizeSp = 12f, color = TEXT_SECONDARY).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 120), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val valView = makeLabel(context, initialValue, sizeSp = 12f, color = TEXT_PRIMARY, mono = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(keyView)
        row.addView(valView)
        return Pair(row, valView)
    }

    fun makeSectionHeader(context: Context, text: String): TextView =
        makeLabel(context, text.uppercase(), sizeSp = 11f, color = TEXT_MUTED, mono = true, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(dp(context, 2), dp(context, 2), 0, dp(context, 6))
        }

    fun makeDivider(context: Context): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(context, 1).coerceAtLeast(1)
        ).apply {
            topMargin = dp(context, 6)
            bottomMargin = dp(context, 6)
        }
        setBackgroundColor(BORDER)
    }

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
