package com.happybrown.busarrival

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {

    /** 미니앱과 같은 팔레트: 밝을 때/어두울 때 */
    private data class Palette(
        val bg: Int, val surface: Int, val surface2: Int, val text: Int,
        val dim: Int, val border: Int, val accent: Int, val accentText: Int
    )

    private val lightPalette = Palette(
        0xFFEDF3FA.toInt(), 0xFFFFFFFF.toInt(), 0xFFDCE7F4.toInt(), 0xFF14243A.toInt(),
        0xFF5F7088.toInt(), 0xFFDBE5F0.toInt(), 0xFF1F5FA8.toInt(), 0xFFFFFFFF.toInt()
    )
    private val darkPalette = Palette(
        0xFF0D131C.toInt(), 0xFF16202D.toInt(), 0xFF203044.toInt(), 0xFFE8EFF8.toInt(),
        0xFF93A4BB.toInt(), 0xFF26364B.toInt(), 0xFF7DB4F2.toInt(), 0xFF081728.toInt()
    )

    private lateinit var pal: Palette
    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    // 히어로
    private lateinit var heroStation: TextView
    private lateinit var heroRoute: TextView
    private lateinit var heroBig: TextView
    private lateinit var heroUnit: TextView
    private lateinit var heroSub: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroAsOf: TextView
    private lateinit var heroRefresh: TextView
    private lateinit var banner: TextView
    private lateinit var nextWrap: LinearLayout
    private lateinit var nextBody: LinearLayout

    // 설정
    private lateinit var routeInput: EditText
    private lateinit var routeResults: LinearLayout
    private lateinit var directionRow: LinearLayout
    private lateinit var stopList: LinearLayout
    private lateinit var settingLine: TextView
    private lateinit var windowLabel: TextView
    private lateinit var dayRow: LinearLayout
    private lateinit var startBtn: TextView
    private lateinit var endBtn: TextView
    private lateinit var thresholdRow: LinearLayout
    private lateinit var thresholdHint: TextView

    private var detail: RouteDetail? = null
    private var direction: Int = 0 // 1 = 회차점 방면, 2 = 기점 방면
    private var arrival: Arrival? = null
    private var asOfText: String = ""

    private val autoRefresh = object : Runnable {
        override fun run() {
            refreshArrival()
            ui.postDelayed(this, 30000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        AlertWorker.ensurePeriodic(this)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        pal = if (night) darkPalette else lightPalette
        applyWindowChrome(night)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(pal.bg)
            isFillViewport = true
            addView(root)
        })

        root.addView(tv("버스 도착 알림", 22f, pal.text, true))
        root.addView(tv("경기버스정보 실시간 · 출퇴근 시간대 알림", 13f, pal.dim).apply {
            setPadding(0, dp(2), 0, dp(12))
        })

        // ── 히어로: 다음 버스 도착판 ──
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF1B3350.toInt(), 0xFF1F5FA8.toInt())
            ).apply { cornerRadius = dp(22).toFloat() }
            setPadding(dp(20), dp(18), dp(20), dp(14))
            elevation = dp(3).toFloat()
        }
        root.addView(hero, lpMatch())

        val heroTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val heroLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heroStation = tv("", 13f, 0xE6FFFFFF.toInt())
        heroRoute = tv("", 19f, 0xFFFFFFFF.toInt(), true).apply { setPadding(0, dp(2), 0, 0) }
        heroLeft.addView(heroStation)
        heroLeft.addView(heroRoute)
        heroTop.addView(heroLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heroTop.addView(tv("🚌", 24f, 0xFFFFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0x33FFFFFF, 999f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        })
        hero.addView(heroTop)

        val bigRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        heroBig = tv("—", 66f, 0xFFFFFFFF.toInt(), true).apply { includeFontPadding = false }
        heroUnit = tv("", 22f, 0xFFFFFFFF.toInt(), true)
        bigRow.addView(heroBig)
        bigRow.addView(heroUnit, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) })
        hero.addView(bigRow)

        heroSub = tv("", 14f, 0xE6FFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, 0)
        }
        hero.addView(heroSub)

        heroMeta = tv("", 13f, 0xCCFFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        hero.addView(heroMeta)

        val heroBottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        heroAsOf = tv("", 11f, 0xB3FFFFFF.toInt())
        heroBottom.addView(heroAsOf, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heroRefresh = pill("새로고침", 0x33FFFFFF, 0xFFFFFFFF.toInt()) { refreshArrival() }
        heroBottom.addView(heroRefresh)
        hero.addView(heroBottom)

        // ── 앱 안 배너 ──
        banner = tv("", 15f, pal.accentText, true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = rounded(pal.accent, 18f)
            visibility = View.GONE
        }
        root.addView(banner, lpMatch(top = 12))

        // ── 다다음 버스 ──
        nextWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        nextWrap.addView(tv("다다음 버스", 16f, pal.text, true).apply { setPadding(0, dp(16), 0, dp(6)) })
        nextBody = card()
        nextWrap.addView(nextBody)
        root.addView(nextWrap)

        // ── 노선과 정류장 ──
        val routeCard = card()
        routeCard.addView(tv("노선과 정류장", 16f, pal.text, true))
        settingLine = tv("", 13f, pal.dim).apply { setPadding(0, dp(4), 0, dp(10)) }
        routeCard.addView(settingLine)

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        routeInput = EditText(this).apply {
            hint = "노선 번호 (예: 7007-1)"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(pal.text)
            setHintTextColor(pal.dim)
            background = rounded(pal.surface2, 14f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        searchRow.addView(routeInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchRow.addView(pill("찾기", pal.accent, pal.accentText) { searchRoute() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginStart = dp(8) })
        routeCard.addView(searchRow)

        routeResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        routeCard.addView(routeResults)
        directionRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        routeCard.addView(directionRow)
        stopList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        routeCard.addView(stopList)
        root.addView(routeCard, lpMatch(top = 14))

        // ── 출퇴근 시간 ──
        val timeCard = card()
        timeCard.addView(tv("출퇴근 시간", 16f, pal.text, true))
        windowLabel = tv("", 14f, pal.dim).apply { setPadding(0, dp(4), 0, dp(10)) }
        timeCard.addView(windowLabel)
        dayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        timeCard.addView(dayRow)
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        startBtn = pill("시작", pal.surface2, pal.text) { pickTime(true) }
        endBtn = pill("끝", pal.surface2, pal.text) { pickTime(false) }
        timeRow.addView(startBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(endBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { marginStart = dp(8) })
        timeCard.addView(timeRow)
        root.addView(timeCard, lpMatch(top = 14))

        // ── 도착 알림 ──
        val alertCard = card()
        alertCard.addView(tv("도착 알림", 16f, pal.text, true))
        alertCard.addView(tv("버스가 고른 시간만큼 남았을 때 알려드려요. 여러 개 고를 수 있어요.", 13f, pal.dim)
            .apply { setPadding(0, dp(4), 0, dp(10)) })
        thresholdRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        alertCard.addView(thresholdRow)
        thresholdHint = tv("", 12f, pal.dim).apply { setPadding(0, dp(8), 0, dp(2)) }
        alertCard.addView(thresholdHint)
        alertCard.addView(switchRow("알림 켜기", "끄면 도착 알림을 보내지 않아요", prefs.enabled) {
            prefs.enabled = it
            updateBanner()
        })
        root.addView(alertCard, lpMatch(top = 14))

        root.addView(tv("경기버스정보 실시간 도착 정보 기준", 11f, pal.dim).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        routeInput.setText(prefs.routeNm)
        renderDays()
        renderThresholds()
        renderWindow()
        renderSettingLine()
        showPlaceholder()
        refreshArrival()
    }

    override fun onResume() {
        super.onResume()
        ui.postDelayed(autoRefresh, 30000)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(autoRefresh)
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }

    // ───────── 보기 도우미 ─────────

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun tv(text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun rounded(color: Int, radiusDp: Float, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * resources.displayMetrics.density
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(pal.surface, 22f, pal.border)
        setPadding(dp(18), dp(16), dp(18), dp(16))
        elevation = dp(2).toFloat()
    }

    private fun lpMatch(top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(top) }

    private fun pill(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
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

    private fun listButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(pal.text)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = rounded(pal.surface2, 14f)
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun switchRow(label: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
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
        val sw = Switch(this).apply {
            isChecked = checked
            thumbTintList = ColorStateList(states, intArrayOf(pal.accent, pal.dim))
            trackTintList = ColorStateList(states, intArrayOf(pal.accent, pal.surface2))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        row.addView(sw)
        return row
    }

    private fun applyWindowChrome(night: Boolean) {
        window.statusBarColor = pal.bg
        window.navigationBarColor = pal.bg
        var flags = window.decorView.systemUiVisibility
        flags = if (night) flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        else flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        window.decorView.systemUiVisibility = flags
    }

    // ───────── 도착 정보 ─────────

    private fun showPlaceholder() {
        heroStation.text = "📍 정류장을 아직 안 골랐어요"
        heroRoute.text = "아래에서 노선과 정류장을 골라 주세요"
        heroBig.text = "—"
        heroUnit.text = ""
        heroSub.text = ""
        heroMeta.text = ""
        heroAsOf.text = "정류장을 고르면 실시간 도착 정보가 보여요"
        banner.visibility = View.GONE
        nextWrap.visibility = View.GONE
    }

    private fun refreshArrival() {
        if (prefs.stationId.isEmpty()) {
            arrival = null
            showPlaceholder()
            return
        }
        heroRefresh.text = "불러오는 중…"
        val stationId = prefs.stationId
        val routeId = prefs.routeId
        io.execute {
            val list = try { Gbis.arrivals(stationId) } catch (e: Exception) { null }
            ui.post {
                heroRefresh.text = "새로고침"
                if (list == null) {
                    heroAsOf.text = "도착 정보를 못 불러왔어요 — 잠시 뒤 다시 해 보세요"
                    return@post
                }
                arrival = list.firstOrNull { it.routeId == routeId }
                asOfText = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date())
                renderArrival()
                updateBanner()
            }
        }
    }

    private fun renderArrival() {
        val a = arrival
        heroStation.text = "📍 ${prefs.stationName}"
        heroRoute.text = buildString {
            append(prefs.routeNm.ifEmpty { "노선" })
            if (prefs.directionLabel.isNotEmpty()) append(" · ").append(prefs.directionLabel)
        }
        heroAsOf.text = "경기버스정보 실시간 · $asOfText 기준"
        if (a == null) {
            heroBig.text = "—"
            heroUnit.text = ""
            heroSub.text = "지금은 이 노선 도착 정보가 없어요"
            heroMeta.text = "운행 시간이 아닐 수 있어요"
            nextWrap.visibility = View.GONE
            return
        }
        val t = a.predictTime1
        if (t <= 0) {
            heroBig.text = "곧"
            heroUnit.text = "도착"
        } else {
            heroBig.text = t.toString()
            heroUnit.text = "분 후"
        }
        val eta = if (t > 0) {
            val cal = Calendar.getInstance().apply { add(Calendar.MINUTE, t) }
            String.format(Locale.KOREA, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        } else null
        heroSub.text = listOfNotNull(
            if (a.locationNo1 > 0) "${a.locationNo1}정류장 전" else null,
            a.stationNm1.ifEmpty { null },
            eta?.let { "예상 도착 $it" }
        ).joinToString(" · ").ifEmpty { "위치 정보 없음" }
        heroMeta.text = listOfNotNull(
            a.plateNo1.ifEmpty { null },
            if (a.remainSeat1 >= 0) "빈자리 ${a.remainSeat1}석" else null,
            if (a.endBus1) "막차" else null
        ).joinToString(" · ")

        if (a.predictTime2 > 0) {
            nextWrap.visibility = View.VISIBLE
            nextBody.removeAllViews()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(tv("${a.predictTime2}분 후", 19f, pal.text, true))
            left.addView(tv(listOfNotNull(
                if (a.locationNo2 > 0) "${a.locationNo2}정류장 전" else null,
                a.stationNm2.ifEmpty { null }
            ).joinToString(" · ").ifEmpty { "위치 정보 없음" }, 13f, pal.dim))
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            if (a.plateNo2.isNotEmpty()) right.addView(tv(a.plateNo2, 13f, pal.text, true))
            if (a.remainSeat2 >= 0) right.addView(tv("빈자리 ${a.remainSeat2}석", 13f, pal.dim))
            row.addView(right)
            nextBody.addView(row)
        } else {
            nextWrap.visibility = View.GONE
        }
    }

    private fun updateBanner() {
        val t = arrival?.predictTime1 ?: -1
        val hit = if (prefs.enabled && t >= 0) prefs.alertMins.filter { it >= t }.minOrNull() else null
        if (hit != null) {
            banner.text = "⏰ ${hit}분 전이에요 — 나갈 준비하세요"
            banner.visibility = View.VISIBLE
        } else {
            banner.visibility = View.GONE
        }
    }

    // ───────── 설정 ─────────

    private fun renderSettingLine() {
        val parts = listOfNotNull(
            prefs.routeNm.ifEmpty { null },
            prefs.stationName.ifEmpty { null },
            prefs.directionLabel.ifEmpty { null }
        )
        settingLine.text = if (parts.isEmpty()) "아직 설정 안 됨 — 노선 번호로 찾아 주세요"
        else "지금: ${parts.joinToString(" · ")}"
    }

    private fun pickTime(isStart: Boolean) {
        val current = if (isStart) prefs.startMin else prefs.endMin
        TimePickerDialog(this, { _, h, m ->
            if (isStart) prefs.startMin = h * 60 + m else prefs.endMin = h * 60 + m
            renderWindow()
        }, current / 60, current % 60, true).show()
    }

    private fun fmt(min: Int): String = String.format(Locale.KOREA, "%02d:%02d", min / 60, min % 60)

    private fun dayNames(csv: String): String {
        val order = listOf(2 to "월", 3 to "화", 4 to "수", 5 to "목", 6 to "금", 7 to "토", 1 to "일")
        val set = csv.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
        val s = order.filter { it.first in set }.joinToString("") { it.second }
        return if (s.isEmpty()) "없음" else s + "요일"
    }

    private fun renderWindow() {
        windowLabel.text = "매주 ${dayNames(prefs.days)}  ${fmt(prefs.startMin)} ~ ${fmt(prefs.endMin)}"
        startBtn.text = "시작 ${fmt(prefs.startMin)}"
        endBtn.text = "끝 ${fmt(prefs.endMin)}"
    }

    private fun renderDays() {
        dayRow.removeAllViews()
        val items = listOf(2 to "월", 3 to "화", 4 to "수", 5 to "목", 6 to "금", 7 to "토", 1 to "일")
        val set = prefs.days.split(",").mapNotNull { it.trim().toIntOrNull() }.toMutableSet()
        for ((idx, pair) in items.withIndex()) {
            val (dow, name) = pair
            val chip = TextView(this).apply {
                text = name
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                setPadding(0, dp(9), 0, dp(9))
                isClickable = true
            }
            val paint = {
                val on = dow in set
                chip.setTextColor(if (on) pal.accentText else pal.dim)
                chip.background = rounded(if (on) pal.accent else pal.surface2, 999f)
                chip.setTypeface(chip.typeface, if (on) Typeface.BOLD else Typeface.NORMAL)
            }
            paint()
            chip.setOnClickListener {
                if (dow in set) set.remove(dow) else set.add(dow)
                prefs.days = set.sorted().joinToString(",")
                paint()
                renderWindow()
            }
            dayRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (idx < items.size - 1) marginEnd = dp(4) })
        }
    }

    private fun renderThresholds() {
        thresholdRow.removeAllViews()
        val set = prefs.alertMins.toMutableSet()
        val options = listOf(30, 20, 15, 10, 5)
        for ((idx, m) in options.withIndex()) {
            val chip = TextView(this).apply {
                text = "${m}분"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                setPadding(0, dp(9), 0, dp(9))
                isClickable = true
            }
            val paint = {
                val on = m in set
                chip.setTextColor(if (on) pal.accentText else pal.dim)
                chip.background = rounded(if (on) pal.accent else pal.surface2, 999f)
                chip.setTypeface(chip.typeface, if (on) Typeface.BOLD else Typeface.NORMAL)
            }
            paint()
            chip.setOnClickListener {
                if (m in set) set.remove(m) else set.add(m)
                prefs.alertMins = set
                paint()
                renderThresholdHint()
                updateBanner()
            }
            thresholdRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (idx < options.size - 1) marginEnd = dp(6) })
        }
        renderThresholdHint()
    }

    private fun renderThresholdHint() {
        val mins = prefs.alertMins.sortedDescending()
        thresholdHint.text = if (mins.isEmpty()) "알림 기준을 하나 이상 골라 주세요"
        else "${mins.joinToString(" · ") { "${it}분" }} 전에 알림을 보내요"
    }

    // ───────── 노선 찾기 흐름 ─────────

    private fun searchRoute() {
        val keyword = routeInput.text.toString().trim()
        if (keyword.isEmpty()) return
        routeResults.removeAllViews()
        routeResults.addView(tv("찾는 중…", 14f, pal.dim).apply { setPadding(0, dp(10), 0, 0) })
        io.execute {
            val routes = try { Gbis.searchRoutes(keyword) } catch (e: Exception) { emptyList() }
            ui.post {
                routeResults.removeAllViews()
                if (routes.isEmpty()) {
                    routeResults.addView(tv("노선을 못 찾았어요. 번호를 확인해 주세요.", 14f, pal.dim)
                        .apply { setPadding(0, dp(10), 0, 0) })
                    return@post
                }
                for (r in routes) {
                    routeResults.addView(listButton("${r.routeNm}  ·  ${r.region}") { selectRoute(r) },
                        lpMatch(top = 8))
                }
            }
        }
    }

    private fun selectRoute(r: RouteInfo) {
        prefs.routeId = r.routeId
        prefs.routeNm = r.routeNm
        routeResults.removeAllViews()
        routeResults.addView(tv("노선: ${r.routeNm}", 14f, pal.accent, true).apply { setPadding(0, dp(10), 0, 0) })
        directionRow.removeAllViews()
        directionRow.addView(tv("정류장 목록을 불러오는 중…", 14f, pal.dim).apply { setPadding(0, dp(10), 0, 0) })
        stopList.removeAllViews()
        renderSettingLine()
        io.execute {
            val d = try { Gbis.routeDetail(r.routeId) } catch (e: Exception) { null }
            ui.post {
                detail = d
                renderDirections()
            }
        }
    }

    private fun renderDirections() {
        directionRow.removeAllViews()
        val d = detail
        if (d == null) {
            directionRow.addView(tv("노선 정보를 못 불러왔어요.", 14f, pal.dim).apply { setPadding(0, dp(10), 0, 0) })
            return
        }
        if (d.turnSeq <= 0) {
            direction = 0
            renderStops()
            return
        }
        directionRow.addView(tv("어느 쪽으로 가는 버스를 타세요?", 14f, pal.dim)
            .apply { setPadding(0, dp(12), 0, dp(4)) })
        directionRow.addView(listButton("${d.farName} 방면") { direction = 1; renderStops() }, lpMatch(top = 8))
        directionRow.addView(listButton("${d.startName} 방면") { direction = 2; renderStops() }, lpMatch(top = 8))
    }

    private fun renderStops() {
        stopList.removeAllViews()
        val d = detail ?: return
        val stops = when (direction) {
            1 -> d.stops.filter { it.staOrder <= d.turnSeq }
            2 -> d.stops.filter { it.staOrder > d.turnSeq }
            else -> d.stops
        }
        if (stops.isEmpty()) {
            stopList.addView(tv("정류장이 없어요.", 14f, pal.dim).apply { setPadding(0, dp(10), 0, 0) })
            return
        }
        for (s in stops) {
            stopList.addView(listButton("${s.staOrder}. ${s.name}") { selectStop(d, s) }, lpMatch(top = 6))
        }
    }

    private fun selectStop(d: RouteDetail, s: StopInfo) {
        prefs.stationId = s.stationId
        prefs.stationName = s.name
        prefs.directionLabel = when (direction) {
            1 -> "${d.farName} 방면"
            2 -> "${d.startName} 방면"
            else -> ""
        }
        stopList.removeAllViews()
        directionRow.removeAllViews()
        stopList.addView(tv("선택한 정류장: ${s.name}", 14f, pal.accent, true).apply { setPadding(0, dp(10), 0, 0) })
        renderSettingLine()
        refreshArrival()
    }
}
