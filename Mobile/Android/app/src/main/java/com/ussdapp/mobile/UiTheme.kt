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
}
