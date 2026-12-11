package com.ussdapp.mobile

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Slate Pro — the app's visual tokens.
 *
 * Every colour resolves from res/values/colors.xml (light) or
 * res/values-night/colors.xml (dark), so one token set drives both themes and
 * the XML styles, drawables, dialogs and these helpers cannot drift apart.
 * Shapes are built here rather than in XML because the palette is per-theme.
 */
class UiTheme(context: Context) {
    private val resources = context.resources

    val bg = context.getColor(R.color.ui_bg)
    val surface = context.getColor(R.color.ui_surface)
    val surfaceAlt = context.getColor(R.color.ui_surface_alt)
    val border = context.getColor(R.color.ui_border)
    val text = context.getColor(R.color.ui_text)
    val muted = context.getColor(R.color.ui_muted)
    val faint = context.getColor(R.color.ui_faint)
    val accent = context.getColor(R.color.ui_accent)
    val accentSoft = context.getColor(R.color.ui_accent_soft)
    val onAccent = context.getColor(R.color.ui_on_accent)
    val success = context.getColor(R.color.ui_success)
    val danger = context.getColor(R.color.ui_danger)
    val videoDeep = context.getColor(R.color.ui_video_deep)
    val scrim = context.getColor(R.color.ui_scrim)
    val callBg = context.getColor(R.color.ui_call_bg)
    val callSurface = context.getColor(R.color.ui_call_surface)
    val callBorder = context.getColor(R.color.ui_call_border)
    val callText = context.getColor(R.color.ui_call_text)
    val callMuted = context.getColor(R.color.ui_call_muted)
    val callAccent = context.getColor(R.color.ui_call_accent)
    val callDanger = context.getColor(R.color.ui_call_danger)
    val callOverlay = context.getColor(R.color.ui_call_overlay)
    val indigo = context.getColor(R.color.ui_indigo)
    val amber = context.getColor(R.color.ui_amber)
    val amberSoft = context.getColor(R.color.ui_amber_soft)
    val amberBorder = context.getColor(R.color.ui_amber_border)
    val terminalBg = context.getColor(R.color.ui_terminal_bg)
    val terminalSurface = context.getColor(R.color.ui_terminal_surface)
    val terminalBorder = context.getColor(R.color.ui_terminal_border)
    val terminalText = context.getColor(R.color.ui_terminal_text)
    val terminalMuted = context.getColor(R.color.ui_terminal_muted)
    val terminalLabel = context.getColor(R.color.ui_terminal_label)

    val bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    fun card(radiusDp: Int = 20, color: Int = surface): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), border)
        }

    fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    fun circle(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

    fun primaryBackground(): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(accentSoft),
        rounded(accent, 14),
        null
    )

    fun secondaryBackground(): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(accentSoft),
        card(14, surface),
        null
    )

    fun softBackground(): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(accentSoft),
        rounded(accentSoft, 14),
        null
    )

    /** A round in-call control: dark fill on the call stage, light ripple. */
    fun callCircle(fill: Int = callSurface): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(callBorder),
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
        },
        null
    )

    /** A wide in-call pill (End call), filled with [fill]. */
    fun callPill(fill: Int, radiusDp: Int = 16): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(callBorder),
        rounded(fill, radiusDp),
        null
    )

    /** A primary action: filled accent, on-accent label, 52 dp tall. */
    fun primary(button: Button) {
        button.background = primaryBackground()
        button.setTextColor(onAccent)
        button.typeface = medium
        button.textSize = 14f
        button.minHeight = dp(52)
        button.minimumHeight = dp(52)
        button.stateListAnimator = null
        button.isAllCaps = false
    }

    /** A quiet action: surface fill, hairline border, 52 dp tall. */
    fun secondary(button: Button) {
        button.background = secondaryBackground()
        button.setTextColor(text)
        button.typeface = medium
        button.textSize = 14f
        button.minHeight = dp(52)
        button.minimumHeight = dp(52)
        button.stateListAnimator = null
        button.isAllCaps = false
    }

    fun input(edit: EditText) {
        edit.setTextColor(text)
        edit.setHintTextColor(muted)
        edit.textSize = 14f
        edit.minHeight = dp(52)
        edit.setPadding(dp(16), dp(12), dp(16), dp(12))
    }

    fun checkbox(box: CheckBox) {
        box.setTextColor(muted)
        box.buttonTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accent, faint)
        )
    }

    fun label(view: TextView) {
        view.setTextColor(accent)
        view.textSize = 11f
        view.letterSpacing = 0.08f
        view.typeface = medium
        view.isAllCaps = true
    }

    fun sectionTitle(view: TextView) {
        view.setTextColor(text)
        view.textSize = 17f
        view.typeface = medium
    }

    fun pageTitle(view: TextView) {
        view.setTextColor(text)
        view.textSize = 22f
        view.typeface = bold
        view.letterSpacing = -0.01f
    }

    fun body(view: TextView) {
        view.setTextColor(muted)
        view.textSize = 13f
        view.setLineSpacing(dp(2).toFloat(), 1f)
    }

    fun divider(context: Context): View = View(context).apply {
        setBackgroundColor(border)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(1)
        )
    }

    /** Gives every plain child of [root] the shared vertical rhythm. */
    fun space(root: LinearLayout, topDp: Int, bottomDp: Int = 0) {
        root.setPadding(dp(20), dp(topDp), dp(20), dp(bottomDp))
    }

    /** The brand badge: blue to indigo, matching the web header. */
    fun badge(radiusDp: Int = 12): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(accent, indigo)
    ).apply {
        cornerRadius = dp(radiusDp).toFloat()
    }

    /** A compact bordered icon button (36 dp) for the top bar. */
    fun iconButton(): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(accentSoft),
        card(12, surface),
        null
    )

    /** A filter chip: brand-50 fill and brand ring when selected. */
    fun chipBackground(selected: Boolean): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(999).toFloat()
        setColor(if (selected) accentSoft else surfaceAlt)
        setStroke(dp(1), if (selected) accent else border)
    }

    /** Selected bottom-bar pill behind an icon. */
    fun navPill(selected: Boolean): GradientDrawable = rounded(
        if (selected) accentSoft else 0x00000000,
        999
    )

    /** Initials avatar with a deterministic gradient seeded by the name. */
    fun avatarBackground(seed: String): GradientDrawable {
        val palette = arrayOf(
            intArrayOf(0xFF2563EB.toInt(), 0xFF4F46E5.toInt()),
            intArrayOf(0xFF0EA5E9.toInt(), 0xFF2563EB.toInt()),
            intArrayOf(0xFF10B981.toInt(), 0xFF0D9488.toInt()),
            intArrayOf(0xFFF59E0B.toInt(), 0xFFEA580C.toInt()),
            intArrayOf(0xFF8B5CF6.toInt(), 0xFF6366F1.toInt())
        )
        val pair = palette[(seed.hashCode() and 0x7FFFFFFF) % palette.size]
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, pair).apply {
            cornerRadius = dp(12).toFloat()
        }
    }

    /** Dark messaging/terminal card that stays dark in both themes. */
    fun darkCard(radiusDp: Int = 18): GradientDrawable = GradientDrawable().apply {
        setColor(terminalSurface)
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1), terminalBorder)
    }

    fun darkInput(): GradientDrawable = GradientDrawable().apply {
        setColor(terminalBg)
        cornerRadius = dp(12).toFloat()
        setStroke(dp(1), terminalBorder)
    }

    fun mono(view: TextView) {
        view.typeface = Typeface.MONOSPACE
    }
}
