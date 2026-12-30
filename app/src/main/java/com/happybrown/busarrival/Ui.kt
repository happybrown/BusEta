package com.happybrown.busarrival

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.materialswitch.MaterialSwitch

/** BusEta Glass 팔레트: 앰버골드 + 오션블루 아이콘에 맞춘 밝을 때/어두울 때 색 */
data class Palette(
    val isDark: Boolean,
    val bg: Int, val surface: Int, val surface2: Int, val surface3: Int,
    val text: Int, val dim: Int, val border: Int,
    val primary: Int, val onPrimary: Int, val primarySoft: Int, val primarySoftText: Int,
    val amber: Int, val onAmber: Int, val amberSoft: Int, val amberSoftText: Int,
    val coral: Int, val coralSoft: Int, val coralSoftText: Int,
    val teal: Int, val tealSoft: Int, val tealSoftText: Int,
    val heroFrom: Int, val heroTo: Int, val heroAccent: Int,
    val heroText: Int, val heroSub: Int, val heroGlass: Int
)

val LIGHT_PALETTE = Palette(
    isDark = false,
    bg = 0xFFF4F7FB.toInt(), surface = 0xFFFFFFFF.toInt(), surface2 = 0xFFEDF3FA.toInt(), surface3 = 0xFFE3EBF5.toInt(),
    text = 0xFF0F1A2B.toInt(), dim = 0xFF5B6B82.toInt(), border = 0xFFE1E9F2.toInt(),
    primary = 0xFF0A7AFF.toInt(), onPrimary = 0xFFFFFFFF.toInt(),
    primarySoft = 0xFFE3F0FF.toInt(), primarySoftText = 0xFF0A5BC4.toInt(),
    amber = 0xFFF59E0B.toInt(), onAmber = 0xFF3B2500.toInt(),
    amberSoft = 0xFFFFF4DC.toInt(), amberSoftText = 0xFFB45309.toInt(),
    coral = 0xFFEF4444.toInt(), coralSoft = 0xFFFDE8E8.toInt(), coralSoftText = 0xFFB91C1C.toInt(),
    teal = 0xFF0EA5A4.toInt(), tealSoft = 0xFFDDF7F5.toInt(), tealSoftText = 0xFF0F766E.toInt(),
    heroFrom = 0xFF0A2540.toInt(), heroTo = 0xFF0B63D6.toInt(), heroAccent = 0xFFFBBF24.toInt(),
    heroText = 0xFFFFFFFF.toInt(), heroSub = 0xFFCFE2FF.toInt(), heroGlass = 0x33FFFFFF
)

val DARK_PALETTE = Palette(
    isDark = true,
    bg = 0xFF0D1117.toInt(), surface = 0xFF161B22.toInt(), surface2 = 0xFF1E2630.toInt(), surface3 = 0xFF27313E.toInt(),
    text = 0xFFE8F0FA.toInt(), dim = 0xFF8B9BB0.toInt(), border = 0xFF26303D.toInt(),
    primary = 0xFF4DA3FF.toInt(), onPrimary = 0xFF06121F.toInt(),
    primarySoft = 0xFF12304F.toInt(), primarySoftText = 0xFF8CC4FF.toInt(),
    amber = 0xFFFBBF24.toInt(), onAmber = 0xFF201500.toInt(),
    amberSoft = 0xFF3A2B0E.toInt(), amberSoftText = 0xFFFCD34D.toInt(),
    coral = 0xFFF87171.toInt(), coralSoft = 0xFF3A161B.toInt(), coralSoftText = 0xFFFCA5A5.toInt(),
    teal = 0xFF2DD4BF.toInt(), tealSoft = 0xFF0D3331.toInt(), tealSoftText = 0xFF5EEAD4.toInt(),
    heroFrom = 0xFF0B1D33.toInt(), heroTo = 0xFF0E4FA8.toInt(), heroAccent = 0xFFFBBF24.toInt(),
    heroText = 0xFFFFFFFF.toInt(), heroSub = 0xFFBFD8FF.toInt(), heroGlass = 0x26FFFFFF
)

fun argb(alpha: Float, color: Int): Int =
    (Color.argb((alpha.coerceIn(0f, 1f) * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color)))

/** 빈좌석 배지 색: 만석은 코랄 레드, 1~5석은 앰버 오렌지, 6석 이상은 에메랄드 틸 */
data class SeatStyle(val bg: Int, val fg: Int)

fun seatStyle(urgency: SeatUrgency, pal: Palette): SeatStyle = when (urgency) {
    SeatUrgency.FULL -> SeatStyle(if (pal.isDark) 0xFFEF4444.toInt() else 0xFFDC2626.toInt(), 0xFFFFFFFF.toInt())
    SeatUrgency.LOW -> SeatStyle(if (pal.isDark) 0xFFFBBF24.toInt() else 0xFFF59E0B.toInt(), 0xFF201500.toInt())
    SeatUrgency.AVAILABLE -> SeatStyle(0xFF10B981.toInt(), 0xFF04211F.toInt())
    SeatUrgency.UNKNOWN -> SeatStyle(pal.surface2, pal.dim)
}

/** 화면들이 함께 쓰는 공통 뼈대와 보기 도우미 */
abstract class StyledActivity : AppCompatActivity() {

    lateinit var pal: Palette

    val nightMode: Boolean
        get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pal = if (nightMode) DARK_PALETTE else LIGHT_PALETTE
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.isAppearanceLightStatusBars = !pal.isDark
        c.isAppearanceLightNavigationBars = !pal.isDark
    }

    /** 위쪽·좌우 여백만 상태바·컷아웃만큼 더한다 (아래 시스템 바는 하단 탭 바가 따로 받는다) */
    fun applyTopInsetPadding(view: View, l: Int, t: Int, r: Int, b: Int) {
        view.setPadding(dp(l), dp(t), dp(r), dp(b))
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(dp(l) + bars.left, dp(t) + bars.top, dp(r) + bars.right, dp(b))
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    /** 하단 탭 바가 제스처·3버튼 내비게이션 바 위에 서도록 아래쪽·좌우 여백을 더한다 */
    fun applyBottomInsetPadding(view: View, l: Int, t: Int, r: Int, b: Int) {
        view.setPadding(dp(l), dp(t), dp(r), dp(b))
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(dp(l) + bars.left, dp(t), dp(r) + bars.right, dp(b) + bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    /** 화면 루트에 상태바·내비게이션바(3버튼 내비 포함)·컷아웃 여백을 더한다 */
    fun applyInsetsPadding(view: View, l: Int, t: Int, r: Int, b: Int, ime: Boolean = false) {
        view.setPadding(dp(l), dp(t), dp(r), dp(b))
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val imeBottom = if (ime) insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
            v.setPadding(dp(l) + bars.left, dp(t) + bars.top, dp(r) + bars.right, dp(b) + maxOf(bars.bottom, imeBottom))
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    fun dpf(v: Float): Float = v * resources.displayMetrics.density

    fun tv(text: String, size: Float, color: Int, bold: Boolean = false, tnum: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            if (tnum) {
                @Suppress("DEPRECATION")
                setFontFeatureSettings("tnum")
            }
            includeFontPadding = false
        }

    fun rounded(color: Int, radiusDp: Float, strokeColor: Int? = null, strokeDp: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * resources.displayMetrics.density
            setColor(color)
            if (strokeColor != null) setStroke(dp(strokeDp), strokeColor)
        }

    fun gradient(
        from: Int, to: Int, radiusDp: Float,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR,
        strokeColor: Int? = null
    ): GradientDrawable = GradientDrawable(orientation, intArrayOf(from, to)).apply {
        cornerRadius = radiusDp * resources.displayMetrics.density
        if (strokeColor != null) setStroke(dp(1), strokeColor)
    }

    fun ripple(bg: android.graphics.drawable.Drawable, rippleColor: Int? = null): RippleDrawable {
        val rc = rippleColor ?: argb(if (pal.isDark) 0.16f else 0.10f, if (pal.isDark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt())
        return RippleDrawable(ColorStateList.valueOf(rc), bg, null)
    }

    fun card(radiusDp: Float = 24f, fill: Int = pal.surface, stroke: Int? = pal.border, elev: Int = 1): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(fill, radiusDp, stroke)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            elevation = dp(elev).toFloat()
        }

    fun lpMatch(top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(top); bottomMargin = dp(bottom); marginStart = dp(start); marginEnd = dp(end)
        }

    fun lpWrap(top: Int = 0, start: Int = 0, end: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(top); marginStart = dp(start); marginEnd = dp(end) }

    fun lpWeight(weight: Float, top: Int = 0, start: Int = 0, end: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
            topMargin = dp(top); marginStart = dp(start); marginEnd = dp(end)
        }

    /** 둥근 알약 버튼/칩. onClick 이 null 이면 표시용 배지가 된다. */
    fun pill(
        label: String, bg: Int, fg: Int,
        bold: Boolean = true, size: Float = 13.5f,
        hPad: Int = 14, vPad: Int = 10,
        stroke: Int? = null, onClick: (() -> Unit)? = null
    ): TextView = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(fg)
        gravity = Gravity.CENTER
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(hPad), dp(vPad), dp(hPad), dp(vPad))
        includeFontPadding = false
        background = if (onClick != null) ripple(rounded(bg, 999f, stroke))
        else rounded(bg, 999f, stroke)
        if (onClick != null) {
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    fun primaryPill(label: String, onClick: () -> Unit): TextView =
        pill(label, pal.primary, pal.onPrimary, size = 15f, hPad = 18, vPad = 13, onClick = onClick)

    fun softPill(label: String, soft: Int, softText: Int, size: Float = 13f, onClick: (() -> Unit)? = null): TextView =
        pill(label, soft, softText, size = size, hPad = 12, vPad = 8, onClick = onClick)

    /** 빈좌석 배지 색·문구 적용. 정보가 없으면 차분한 '좌석 정보 없음' 알약 */
    fun styleSeatBadge(view: TextView, remainSeat: Int, onHero: Boolean = false) {
        val u = SeatLogic.urgency(remainSeat)
        val label = SeatLogic.badgeLabel(remainSeat)
        if (label == null) {
            view.text = "좌석 정보 없음"
            view.background = rounded(if (onHero) pal.heroGlass else pal.surface2, 999f, if (onHero) null else pal.border)
            view.setTextColor(if (onHero) pal.heroSub else pal.dim)
        } else {
            val st = seatStyle(u, pal)
            view.text = label
            view.background = rounded(st.bg, 999f)
            view.setTextColor(st.fg)
        }
    }

    /** 카드(다다음 버스 등)에 쓰는 빈좌석 알약 */
    fun seatChip(remainSeat: Int, size: Float = 14.5f, hPad: Int = 12, vPad: Int = 8): TextView {
        val u = SeatLogic.urgency(remainSeat)
        val label = SeatLogic.badgeLabel(remainSeat) ?: "좌석 정보 없음"
        val st = seatStyle(u, pal)
        return pill(
            label, st.bg, st.fg,
            size = if (u == SeatUrgency.UNKNOWN) minOf(size, 12f) else size,
            hPad = hPad, vPad = vPad,
            stroke = if (u == SeatUrgency.UNKNOWN) pal.border else null
        ).apply { fontFeatureSettings = "tnum" }
    }

    fun routeBadge(routeTypeCd: String): TextView? {
        val cat = RouteTypes.category(routeTypeCd) ?: return null
        val (bg, fg) = when (cat) {
            RouteCategory.WIDE -> pal.coralSoft to pal.coralSoftText
            RouteCategory.DIRECT -> pal.primarySoft to pal.primarySoftText
            RouteCategory.CITY -> pal.tealSoft to pal.tealSoftText
            RouteCategory.VILLAGE -> pal.amberSoft to pal.amberSoftText
        }
        return pill(cat.label, bg, fg, size = 11.5f, hPad = 8, vPad = 4)
    }

    /** 노선도·지도의 노선 선 색: 직행·광역 코랄 레드, 시내 틸, 마을 앰버, 모르면 프라이머리 */
    fun routeLineColor(routeTypeCd: String): Int = when (RouteTypes.category(routeTypeCd)) {
        RouteCategory.WIDE, RouteCategory.DIRECT -> pal.coral
        RouteCategory.CITY -> pal.teal
        RouteCategory.VILLAGE -> pal.amber
        null -> pal.primary
    }

    /** '#RRGGBB' — WebView 지도에 넘길 색 */
    fun hexColor(color: Int): String = String.format("#%06X", 0xFFFFFF and color)

    fun switchWidget(checked: Boolean, onChange: (Boolean) -> Unit): MaterialSwitch =
        MaterialSwitch(this).apply {
            isChecked = checked
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            val onColor = if (pal.isDark) pal.primary else pal.primary
            thumbTintList = ColorStateList(states, intArrayOf(pal.onPrimary, pal.surface))
            trackTintList = ColorStateList(states, intArrayOf(onColor, pal.surface3))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }

    fun switchRow(label: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(2))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(label, 15f, pal.text, true))
        if (hint.isNotEmpty()) col.addView(tv(hint, 12f, pal.dim).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(switchWidget(checked, onChange))
        return row
    }

    fun editInput(hint: String, singleLine: Boolean = true): EditText =
        AppCompatEditText(this).apply {
            this.hint = hint
            setSingleLine(singleLine)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            background = rounded(pal.surface2, 14f, pal.border)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

    fun hDivider(color: Int = pal.border): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(12); bottomMargin = dp(12)
        }
        setBackgroundColor(color)
    }
}
