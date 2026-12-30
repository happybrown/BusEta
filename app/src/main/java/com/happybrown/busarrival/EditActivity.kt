package com.happybrown.busarrival

import android.app.TimePickerDialog
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors

/** 설정 하나를 만들거나 고치는 화면 */
class EditActivity : StyledActivity() {

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private var editId: String = ""
    private var routeId = ""
    private var routeNm = ""
    private var directionLabel = ""
    private var stationId = ""
    private var stationName = ""
    private var stationLat = 0.0
    private var stationLng = 0.0
    private var days = "2,3,4,5,6"
    private var startMin = 7 * 60
    private var endMin = 9 * 60
    private val alertMins: MutableSet<Int> = mutableSetOf(20, 15)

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
    private lateinit var geoLine: TextView

    private var detail: RouteDetail? = null
    private var direction: Int = 0 // 1 = 회차점 방면, 2 = 기점 방면

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        editId = intent.getStringExtra("id") ?: ""
        if (editId.isNotEmpty()) {
            val found = prefs.loadSettings().firstOrNull { it.id == editId }
            if (found != null) {
                routeId = found.routeId
                routeNm = found.routeNm
                directionLabel = found.directionLabel
                stationId = found.stationId
                stationName = found.stationName
                stationLat = found.stationLat
                stationLng = found.stationLng
                days = found.days
                startMin = found.startMin
                endMin = found.endMin
                alertMins.clear()
                alertMins.addAll(found.alertMins)
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(pal.bg)
            isFillViewport = true
            addView(root)
        })

        root.addView(tv(if (editId.isEmpty()) "새 설정" else "설정 수정", 22f, pal.text, true))
        root.addView(tv("노선과 정류장, 시간, 알림 기준을 고르고 저장해 주세요.", 13f, pal.dim)
            .apply { setPadding(0, dp(2), 0, dp(12)) })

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
        root.addView(routeCard, lpMatch())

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

        // ── 알림 기준 ──
        val alertCard = card()
        alertCard.addView(tv("도착 알림 기준", 16f, pal.text, true))
        alertCard.addView(tv("버스가 고른 시간만큼 남았을 때 알려드려요. 여러 개 고를 수 있어요.", 13f, pal.dim)
            .apply { setPadding(0, dp(4), 0, dp(10)) })
        thresholdRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        alertCard.addView(thresholdRow)
        thresholdHint = tv("", 12f, pal.dim).apply { setPadding(0, dp(8), 0, dp(2)) }
        alertCard.addView(thresholdHint)
        root.addView(alertCard, lpMatch(top = 14))

        geoLine = tv("", 12f, pal.dim).apply { setPadding(dp(4), dp(12), dp(4), 0) }
        root.addView(geoLine)

        // ── 저장 ──
        val saveRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(16), 0, 0)
        }
        saveRow.addView(pill("취소", pal.surface2, pal.text) { finish() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        saveRow.addView(pill("저장", pal.accent, pal.accentText) { save() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        root.addView(saveRow)

        routeInput.setText(routeNm)
        renderDays()
        renderThresholds()
        renderWindow()
        renderSettingLine()
        renderGeoLine()
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }

    private fun fmt(min: Int): String = String.format(Locale.KOREA, "%02d:%02d", min / 60, min % 60)

    private fun dayNames(csv: String): String {
        val order = listOf(2 to "월", 3 to "화", 4 to "수", 5 to "목", 6 to "금", 7 to "토", 1 to "일")
        val set = csv.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
        val s = order.filter { it.first in set }.joinToString("") { it.second }
        return if (s.isEmpty()) "없음" else s + "요일"
    }

    private fun renderSettingLine() {
        val parts = listOfNotNull(
            routeNm.ifEmpty { null },
            stationName.ifEmpty { null },
            directionLabel.ifEmpty { null }
        )
        settingLine.text = if (parts.isEmpty()) "아직 고르지 않음 — 노선 번호로 찾아 주세요"
        else "지금: ${parts.joinToString(" · ")}"
    }

    private fun renderGeoLine() {
        geoLine.text = when {
            stationName.isEmpty() -> "정류장을 고르면 위치를 확인해요 (정류장 2km 밖이면 알림을 꺼요)"
            stationLat != 0.0 && stationLng != 0.0 -> "📍 정류장 위치 확인됨 · 2km 밖으로 벗어나면 그날 알림을 멈춰요"
            else -> "📍 정류장 위치를 찾지 못했어요 · 이 설정은 2km 자동 끄기를 건너뛰어요"
        }
    }

    private fun pickTime(isStart: Boolean) {
        val current = if (isStart) startMin else endMin
        TimePickerDialog(this, { _, h, m ->
            if (isStart) startMin = h * 60 + m else endMin = h * 60 + m
            renderWindow()
        }, current / 60, current % 60, true).show()
    }

    private fun renderWindow() {
        windowLabel.text = "매주 ${dayNames(days)}  ${fmt(startMin)} ~ ${fmt(endMin)}"
        startBtn.text = "시작 ${fmt(startMin)}"
        endBtn.text = "끝 ${fmt(endMin)}"
    }

    private fun renderDays() {
        dayRow.removeAllViews()
        val items = listOf(2 to "월", 3 to "화", 4 to "수", 5 to "목", 6 to "금", 7 to "토", 1 to "일")
        val set = days.split(",").mapNotNull { it.trim().toIntOrNull() }.toMutableSet()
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
                days = set.sorted().joinToString(",")
                paint()
                renderWindow()
            }
            dayRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (idx < items.size - 1) marginEnd = dp(4) })
        }
    }

    private fun renderThresholds() {
        thresholdRow.removeAllViews()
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
                val on = m in alertMins
                chip.setTextColor(if (on) pal.accentText else pal.dim)
                chip.background = rounded(if (on) pal.accent else pal.surface2, 999f)
                chip.setTypeface(chip.typeface, if (on) Typeface.BOLD else Typeface.NORMAL)
            }
            paint()
            chip.setOnClickListener {
                if (m in alertMins) alertMins.remove(m) else alertMins.add(m)
                paint()
                renderThresholdHint()
            }
            thresholdRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (idx < options.size - 1) marginEnd = dp(6) })
        }
        renderThresholdHint()
    }

    private fun renderThresholdHint() {
        val mins = alertMins.sortedDescending()
        thresholdHint.text = if (mins.isEmpty()) "알림 기준을 하나 이상 골라 주세요"
        else "${mins.joinToString(" · ") { "${it}분" }} 전에 알림을 보내요"
    }

    // ───────── 노선 찾기 ─────────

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
        routeId = r.routeId
        routeNm = r.routeNm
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
        stationId = s.stationId
        stationName = s.name
        directionLabel = when (direction) {
            1 -> "${d.farName} 방면"
            2 -> "${d.startName} 방면"
            else -> ""
        }
        stationLat = 0.0
        stationLng = 0.0
        stopList.removeAllViews()
        directionRow.removeAllViews()
        stopList.addView(tv("선택한 정류장: ${s.name}", 14f, pal.accent, true).apply { setPadding(0, dp(10), 0, 0) })
        renderSettingLine()
        renderGeoLine()
        geocodeStation(s.name)
    }

    private fun geocodeStation(name: String) {
        geoLine.text = "📍 정류장 위치 확인 중…"
        io.execute {
            val p = Loc.geocode(this, name)
            ui.post {
                if (p != null) {
                    stationLat = p.first
                    stationLng = p.second
                }
                renderGeoLine()
            }
        }
    }

    private fun save() {
        if (routeId.isEmpty() || stationId.isEmpty()) {
            settingLine.text = "노선과 정류장을 먼저 골라 주세요"
            return
        }
        val list = prefs.loadSettings()
        val s = BusSetting(
            id = if (editId.isNotEmpty()) editId else BusSetting.newId(),
            routeId = routeId,
            routeNm = routeNm,
            directionLabel = directionLabel,
            stationId = stationId,
            stationName = stationName,
            stationLat = stationLat,
            stationLng = stationLng,
            days = days,
            startMin = startMin,
            endMin = endMin,
            alertMins = alertMins.toSet(),
            enabled = true
        )
        val i = list.indexOfFirst { it.id == s.id }
        if (i >= 0) list[i] = s else list.add(s)
        prefs.saveSettings(list)
        finish()
    }
}
