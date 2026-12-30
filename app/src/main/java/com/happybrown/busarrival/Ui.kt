package com.happybrown.busarrival

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/** 미니앱과 같은 팔레트: 밝을 때/어두울 때 */
data class Palette(
    val bg: Int, val surface: Int, val surface2: Int, val text: Int,
    val dim: Int, val border: Int, val accent: Int, val accentText: Int
)

val LIGHT_PALETTE = Palette(
    0xFFEDF3FA.toInt(), 0xFFFFFFFF.toInt(), 0xFFDCE7F4.toInt(), 0xFF14243A.toInt(),
    0xFF5F7088.toInt(), 0xFFDBE5F0.toInt(), 0xFF1F5FA8.toInt(), 0xFFFFFFFF.toInt()
)
val DARK_PALETTE = Palette(
    0xFF0D131C.toInt(), 0xFF16202D.toInt(), 0xFF203044.toInt(), 0xFFE8EFF8.toInt(),
    0xFF93A4BB.toInt(), 0xFF26364B.toInt(), 0xFF7DB4F2.toInt(), 0xFF081728.toInt()
)

/** 화면 두 곳(목록·편집)이 함께 쓰는 공통 뼈대와 보기 도우미 */
abstract class StyledActivity : Activity() {

    protected lateinit var pal: Palette

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        pal = if (night) DARK_PALETTE else LIGHT_PALETTE
        window.statusBarColor = pal.bg
        window.navigationBarColor = pal.bg
        var flags = window.decorView.systemUiVisibility
        flags = if (night) flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        else flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        window.decorView.systemUiVisibility = flags
    }

    protected fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    protected fun tv(text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    protected fun rounded(color: Int, radiusDp: Float, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * resources.displayMetrics.density
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    protected fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(pal.surface, 22f, pal.border)
        setPadding(dp(18), dp(16), dp(18), dp(16))
        elevation = dp(2).toFloat()
    }

    protected fun lpMatch(top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(top) }

    protected fun pill(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(fg)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = rounded(bg, 999f)
            isClickable = true
            setOnClickListener { onClick() }
        }

    protected fun listButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(pal.text)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = rounded(pal.surface2, 14f)
        isClickable = true
        setOnClickListener { onClick() }
    }

    protected fun switchRow(label: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(label, 15f, pal.text, true))
        col.addView(tv(hint, 12f, pal.dim))
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        row.addView(Switch(this).apply {
            isChecked = checked
            thumbTintList = ColorStateList(states, intArrayOf(pal.accent, pal.dim))
            trackTintList = ColorStateList(states, intArrayOf(pal.accent, pal.surface2))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        })
        return row
    }
}
