package br.com.mangaverse.editorindependente

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** Native visual primitives for Verse Studio. This is an original, independent UI. */
internal object VerseUiKit {
    val background = Color.rgb(9, 11, 15)
    val panel = Color.rgb(19, 22, 29)
    val panelRaised = Color.rgb(25, 29, 37)
    val border = Color.rgb(42, 48, 60)
    val textPrimary = Color.rgb(243, 246, 250)
    val textMuted = Color.rgb(151, 161, 175)
    val accent = Color.rgb(76, 225, 211)
    val darkInk = Color.rgb(6, 26, 27)

    fun text(context: Context, value: CharSequence, sizeSp: Float, color: Int = textPrimary, bold: Boolean = false): TextView =
        TextView(context).apply {
            text = value
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            includeFontPadding = true
        }

    fun card(context: Context, paddingDp: Int = 14): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(context, paddingDp), dp(context, paddingDp), dp(context, paddingDp), dp(context, paddingDp))
        background = rounded(panel, dp(context, 18), border, dp(context, 1))
    }

    fun rounded(color: Int, radiusPx: Int, strokeColor: Int? = null, strokePx: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx.toFloat()
            if (strokeColor != null && strokePx > 0) setStroke(strokePx, strokeColor)
        }

    fun actionButton(button: Button, primary: Boolean = false) {
        button.isAllCaps = false
        button.textSize = 15f
        button.setTypeface(button.typeface, android.graphics.Typeface.BOLD)
        button.setTextColor(if (primary) darkInk else textPrimary)
        button.background = rounded(
            if (primary) accent else panelRaised,
            dp(button.context, 14),
            if (primary) null else border,
            if (primary) 0 else dp(button.context, 1),
        )
        button.minHeight = dp(button.context, 48)
        button.setPadding(dp(button.context, 16), dp(button.context, 8), dp(button.context, 16), dp(button.context, 8))
        button.stateListAnimator = null
    }

    fun clickSurface(view: TextView, context: Context, selected: Boolean = false) {
        view.setTextColor(if (selected) accent else textPrimary)
        view.gravity = Gravity.CENTER_VERTICAL
        view.isClickable = true
        view.isFocusable = true
        view.background = rounded(
            if (selected) Color.rgb(19, 47, 48) else panelRaised,
            dp(context, 13),
            if (selected) accent else border,
            dp(context, 1),
        )
    }

    fun styleSeekBar(seekBar: SeekBar) {
        seekBar.progressTintList = ColorStateList.valueOf(accent)
        seekBar.thumbTintList = ColorStateList.valueOf(accent)
        seekBar.progressBackgroundTintList = ColorStateList.valueOf(Color.rgb(60, 68, 80))
        seekBar.setPadding(dp(seekBar.context, 2), 0, dp(seekBar.context, 2), 0)
    }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun space(context: Context, heightDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(context, heightDp))
    }
}
