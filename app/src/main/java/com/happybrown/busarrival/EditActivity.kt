package com.happybrown.busarrival

import android.app.TimePickerDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors

/** 설정 하나를 만들거나 고치는 화면 */
class EditActivity : StyledActivity() {

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private var editId = ""
    private var routeId = ""
    private var routeNm = ""
    private var routeTypeCd = ""
    private var directionLabel = ""
    private var stationId = ""
    private var stationName = ""
    private var stationLat = 0.0
    private var stationLng = 0.0
    private var days = "2,3,4,5,6"
    private var startMin = 7 * 60
    private var endMin = 9 * 60
    private val alertMins: MutableSet<Int> = mutableSetOf(20, 15)
    private var existing: BusSetting? = null

    private lateinit var routeInput: EditText
    private lateinit var routeResults: LinearLayout
    private lateinit var routeStatus: TextView
    private lateinit var directionWrap: LinearLayout
    private lateinit var directionRow: LinearLayout
    private lateinit var stopFilterInput: EditText
    private lateinit var stopCountLabel: TextView
    private lateinit var stopList: LinearLayout
    private lateinit var dayRow: LinearLayout
    private lateinit var windowLabel: TextView
    private lateinit var startBtn: TextView
    private lateinit var endBtn: TextView
    private lateinit var thresholdRows: LinearLayout
    private lateinit var thresholdHint: TextView
    private lateinit var summaryBody: TextView
    private lateinit var geoLine: TextView

    private var detail: RouteDetail? = null
    private var direction = 0 // 1 = 회차점 방면, 2 = 기점 방면
    private var lastQuery = ""
    private var suppressSearch = false
    private val searchTask = Runnable { runSearch() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        editId = intent.getStringExtra("id") ?: ""
        if (editId.isNotEmpty()) {
            val found = prefs.loadSettings().firstOrNull { it.id == editId }
            if (found != null) {
                existing = found
                routeId = found.routeId
                routeNm = found.routeNm
                routeTypeCd = found.routeTypeCd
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

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        applyInsetsPadding(root, 16, 8, 16, 28, ime = true)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(pal.bg)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root)
        })

        // ── 머리글 ──
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        header.addView(pill("←", pal.surface2, pal.text, size = 16f, hPad = 12, vPad = 8) { finish() })
        val headCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headCol.addView(tv(if (editId.isEmpty()) "새 정류장 설정" else "설정 수정", 21f, pal.text, true))
        headCol.addView(tv("노선·정류장·시간·알림 기준을 고르고 저장해 주세요", 12.5f, pal.dim).apply {
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(headCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(12)
        })
        root.addView(header)

        // ── 노선과 정류장 ──
        val routeCard = card(radiusDp = 24f)
        routeCard.addView(tv("1  노선 찾기", 16f, pal.text, true))
        routeCard.addView(tv("노선 번호를 입력하면 바로 찾아요 (경기버스정보)", 12.5f, pal.dim).apply {
            setPadding(0, dp(4), 0, dp(10))
        })
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        routeInput = editInput("노선 번호 (예: 7007-1)")
        searchRow.addView(routeInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchRow.addView(pill("찾기", pal.primary, pal.onPrimary, size = 14f, hPad = 14, vPad = 11) { runSearch(force = true) },
            lpWrap(start = 8))
        routeCard.addView(searchRow)

        routeStatus = tv("", 13f, pal.primarySoftText, true).apply {
            visibility = View.GONE
            setPadding(dp(2), dp(10), 0, 0)
        }
        routeCard.addView(routeStatus)
        routeResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        routeCard.addView(routeResults)
        root.addView(routeCard, lpMatch(top = 6))

        // ── 방향과 정류장 ──
        val stopCard = card(radiusDp = 24f)
        stopCard.addView(tv("2  방향과 정류장", 16f, pal.text, true))
        directionWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        directionRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        directionWrap.addView(directionRow)
        stopCard.addView(directionWrap, lpMatch(top = 4))
        stopFilterInput = editInput("정류장 이름 검색").apply {
            visibility = View.GONE
        }
        stopCard.addView(stopFilterInput, lpMatch(top = 10))
        stopCountLabel = tv("", 12f, pal.dim).apply {
            visibility = View.GONE
            setPadding(dp(2), dp(8), 0, 0)
        }
        stopCard.addView(stopCountLabel)
        stopList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        stopCard.addView(stopList)
        root.addView(stopCard, lpMatch(top = 14))

        // ── 운행 시간 ──
        val timeCard = card(radiusDp = 24f)
        timeCard.addView(tv("3  운행 시간", 16f, pal.text, true))
        windowLabel = tv("", 14f, pal.primarySoftText, true).apply { setPadding(0, dp(6), 0, dp(10)) }
        timeCard.addView(windowLabel)
        dayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        timeCard.addView(dayRow)
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        presetRow.addView(pill("평일", pal.surface2, pal.text, size = 12.5f, hPad = 12, vPad = 7) {
            days = "2,3,4,5,6"; renderDays(); updateSummary()
        }, lpWrap())
        presetRow.addView(pill("주말", pal.surface2, pal.text, size = 12.5f, hPad = 12, vPad = 7) {
            days = "1,7"; renderDays(); updateSummary()
        }, lpWrap(start = 6))
        presetRow.addView(pill("매일", pal.surface2, pal.text, size = 12.5f, hPad = 12, vPad = 7) {
            days = "1,2,3,4,5,6,7"; renderDays(); updateSummary()
        }, lpWrap(start = 6))
        timeCard.addView(presetRow)
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        startBtn = pill("시작", pal.surface2, pal.text, size = 14f, hPad = 10, vPad = 11) { pickTime(true) }
        endBtn = pill("끝", pal.surface2, pal.text, size = 14f, hPad = 10, vPad = 11) { pickTime(false) }
        timeRow.addView(startBtn, lpWeight(1f))
        timeRow.addView(endBtn, lpWeight(1f, start = 8))
        timeCard.addView(timeRow)
        root.addView(timeCard, lpMatch(top = 14))

        // ── 도착 알림 기준 ──
        val alertCard = card(radiusDp = 24f)
        alertCard.addView(tv("4  도착 알림 기준", 16f, pal.text, true))
        alertCard.addView(tv("버스가 고른 시간만큼 남았을 때 알려드려요. 여러 개 고를 수 있어요.", 12.5f, pal.dim)
            .apply { setPadding(0, dp(4), 0, dp(10)) })
        thresholdRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        alertCard.addView(thresholdRows)
        thresholdHint = tv("", 12.5f, pal.dim).apply { setPadding(dp(2), dp(10), 0, 0) }
        alertCard.addView(thresholdHint)
        root.addView(alertCard, lpMatch(top = 14))

        // ── 설정 요약 ──
        val summaryCard = card(radiusDp = 24f, fill = pal.primarySoft, stroke = argb(0.35f, pal.primary), elev = 0)
        summaryCard.addView(tv("설정 요약", 15f, pal.primarySoftText, true))
        summaryBody = tv("", 13f, pal.text).apply {
            setPadding(0, dp(8), 0, 0)
            setLineSpacing(dp(4).toFloat(), 1.15f)
        }
        summaryCard.addView(summaryBody)
        geoLine = tv("", 12f, pal.dim).apply { setPadding(0, dp(8), 0, 0) }
        summaryCard.addView(geoLine)
        root.addView(summaryCard, lpMatch(top = 14))

        // ── 저장 ──
        val saveRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(18), 0, 0)
        }
        saveRow.addView(pill("취소", pal.surface2, pal.text, size = 15f, hPad = 10, vPad = 13) { finish() }, lpWeight(1f))
        saveRow.addView(pill("저장", pal.primary, pal.onPrimary, size = 15f, hPad = 10, vPad = 13) { save() },
            lpWeight(1f, start = 8))
        root.addView(saveRow)

        // ── 입력 연결 ──
        suppressSearch = true
        routeInput.setText(routeNm)
        suppressSearch = false
        routeInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (suppressSearch) return
                val kw = s?.toString()?.trim() ?: ""
                ui.removeCallbacks(searchTask)
                if (kw.isEmpty()) {
                    lastQuery = ""
                    routeResults.removeAllViews()
                    return
                }
                ui.postDelayed(searchTask, 400)
            }
        })
        stopFilterInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { renderStops() }
        })

        renderDays()
        renderThresholds()
        renderWindow()
        renderSettingLine()
        renderGeoLine()
        updateSummary()

        if (routeId.isNotEmpty()) loadDetail(routeId, preselect = true)
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacks(searchTask)
        io.shutdownNow()
    }

    private fun fmt(min: Int): String = ScheduleLogic.formatHHmm(min)

    private fun optionRow(label: String, selected: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(if (selected) pal.primarySoftText else pal.text)
            if (selected) setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = ripple(rounded(if (selected) pal.primarySoft else pal.surface2, 14f,
                if (selected) argb(0.5f, pal.primary) else null))
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun renderSettingLine() {
        if (routeNm.isNotEmpty() || stationName.isNotEmpty()) {
            val cat = RouteTypes.label(routeTypeCd)
            val parts = listOfNotNull(
                routeNm.ifEmpty { null }?.let { if (cat != null) "${it}번 ($cat)" else "${it}번" },
                stationName.ifEmpty { null },
                directionLabel.ifEmpty { null }
            )
            routeStatus.visibility = View.VISIBLE
            routeStatus.text = "✓ 선택한 노선: " + parts.joinToString(" · ")
        } else {
            routeStatus.visibility = View.GONE
        }
    }

    private fun renderGeoLine() {
        geoLine.text = when {
            stationName.isEmpty() -> "정류장을 고르면 위치를 확인해요 (반경 밖에 있으면 알림을 쉬어요)"
            stationLat != 0.0 && stationLng != 0.0 ->
                "📍 정류장 위치 확인됨 (${String.format(Locale.KOREA, "%.3f, %.3f", stationLat, stationLng)}) · 반경 밖에 있으면 알림을 쉬어요"
            else -> "📍 정류장 위치를 찾지 못했어요 · 이 설정은 반경 자동 끄기를 건너뛰어요"
        }
    }

    private fun updateSummary() {
        val cat = RouteTypes.label(routeTypeCd)
        val lines = ArrayList<String>()
        lines.add("노선  " + (if (routeNm.isEmpty()) "—" else "${routeNm}번" + (cat?.let { " · $it" } ?: "")))
        lines.add("정류장  " + stationName.ifEmpty { "—" })
        lines.add("방향  " + directionLabel.ifEmpty { "—" })
        lines.add("시간  " + ScheduleLogic.daySummary(days) + " " + fmt(startMin) + " ~ " + fmt(endMin) +
            when {
                endMin < startMin -> "  (자정 넘김)"
                endMin == startMin -> "  (같은 시각은 알림 없음)"
                else -> ""
            })
        lines.add("알림  " + if (alertMins.isEmpty()) "기준 없음"
        else alertMins.sortedDescending().joinToString(" · ") { "${it}분" } + " 전")
        summaryBody.text = lines.joinToString("\n")
    }

    private fun pickTime(isStart: Boolean) {
        val current = if (isStart) startMin else endMin
        TimePickerDialog(this, { _, h, m ->
            if (isStart) startMin = h * 60 + m else endMin = h * 60 + m
            renderWindow()
            updateSummary()
        }, current / 60, current % 60, true).show()
    }

    private fun renderWindow() {
        windowLabel.text = "매주 ${ScheduleLogic.daySummary(days)}  ${fmt(startMin)} ~ ${fmt(endMin)}"
        startBtn.text = "시작 ${fmt(startMin)}"
        endBtn.text = "끝 ${fmt(endMin)}"
    }

    private fun renderDays() {
        dayRow.removeAllViews()
        val set = ScheduleLogic.daySet(days).toMutableSet()
        val items = ScheduleLogic.DAY_ORDER
        for ((idx, pair) in items.withIndex()) {
            val (dow, name) = pair
            val on = dow in set
            val chip = TextView(this).apply {
                text = name
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f)
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
                isClickable = true
                includeFontPadding = false
                setTextColor(if (on) pal.onPrimary else pal.dim)
                if (on) setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = ripple(rounded(if (on) pal.primary else pal.surface2, 999f))
                setOnClickListener {
                    if (dow in set) set.remove(dow) else set.add(dow)
                    days = set.sorted().joinToString(",")
                    renderDays()
                    renderWindow()
                    updateSummary()
                }
            }
            dayRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (idx < items.size - 1) marginEnd = dp(4) })
        }
    }

    private fun renderThresholds() {
        thresholdRows.removeAllViews()
        val options = listOf(30, 20, 15, 10, 5, 3, 1)
        val chunks = options.chunked(4)
        for ((ci, chunk) in chunks.withIndex()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((idx, m) in chunk.withIndex()) {
                val on = m in alertMins
                val chip = TextView(this).apply {
                    text = "${m}분"
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(10), 0, dp(10))
                    isClickable = true
                    includeFontPadding = false
                    setTextColor(if (on) pal.onPrimary else pal.dim)
                    if (on) setTypeface(typeface, android.graphics.Typeface.BOLD)
                    background = ripple(rounded(if (on) pal.primary else pal.surface2, 999f))
                    setOnClickListener {
                        if (m in alertMins) alertMins.remove(m) else alertMins.add(m)
                        renderThresholds()
                        updateSummary()
                    }
                }
                row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { if (idx < chunk.size - 1) marginEnd = dp(6) })
            }
            // 남는 칸은 빈 자리로 폭을 맞춘다
            for (i in chunk.size until 4) {
                row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(6) })
            }
            thresholdRows.addView(row, lpMatch(top = if (ci == 0) 0 else 6))
        }
        val mins = alertMins.sortedDescending()
        thresholdHint.text = if (mins.isEmpty()) "알림 기준을 하나 이상 골라 주세요"
        else "${mins.joinToString(" · ") { "${it}분" }} 전에 알림을 보내요"
    }

    // ───────── 노선 찾기 ─────────

    private fun runSearch(force: Boolean = false) {
        val keyword = routeInput.text.toString().trim()
        if (keyword.isEmpty()) {
            if (force) Toast.makeText(this, "노선 번호를 입력해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        lastQuery = keyword
        routeResults.removeAllViews()
        routeResults.addView(tv("찾는 중…", 14f, pal.dim).apply { setPadding(dp(2), dp(10), 0, 0) })
        io.execute {
            val result = runCatching { Gbis.searchRoutes(keyword) }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                if (keyword != lastQuery) return@post
                routeResults.removeAllViews()
                result.onSuccess { routes ->
                    if (routes.isEmpty()) {
                        routeResults.addView(tv("‘$keyword’ 노선을 못 찾았어요. 번호를 확인해 주세요.", 14f, pal.dim)
                            .apply { setPadding(dp(2), dp(10), 0, 0) })
                        return@post
                    }
                    for (r in routes.take(8)) {
                        val cat = RouteTypes.label(r.routeTypeCd)
                        val label = buildString {
                            append(r.routeNm).append("번")
                            if (!r.region.isNullOrEmpty()) append("  ·  ").append(r.region)
                            if (cat != null) append("  ·  ").append(cat)
                        }
                        routeResults.addView(optionRow(label, selected = r.routeId == routeId) { selectRoute(r) },
                            lpMatch(top = 8))
                    }
                    if (routes.size > 8) {
                        routeResults.addView(tv("외 ${routes.size - 8}개 — 번호를 더 자세히 입력해 보세요", 12f, pal.dim)
                            .apply { setPadding(dp(2), dp(8), 0, 0) })
                    }
                }.onFailure { e ->
                    val msg = (e as? GbisException)?.message ?: "노선을 찾지 못했어요"
                    routeResults.addView(tv("⚠ $msg", 14f, pal.coralSoftText).apply { setPadding(dp(2), dp(10), 0, 0) })
                    routeResults.addView(pill("다시 시도", pal.coral, 0xFFFFFFFF.toInt(), size = 13f, hPad = 12, vPad = 9) {
                        runSearch(force = true)
                    }, lpMatch(top = 8))
                }
            }
        }
    }

    private fun selectRoute(r: RouteInfo) {
        routeId = r.routeId
        routeNm = r.routeNm
        routeTypeCd = r.routeTypeCd
        stationId = ""
        stationName = ""
        stationLat = 0.0
        stationLng = 0.0
        directionLabel = ""
        direction = 0
        routeResults.removeAllViews()
        stopFilterInput.setText("")
        renderSettingLine()
        updateSummary()
        renderGeoLine()
        loadDetail(r.routeId, preselect = false)
    }

    private fun loadDetail(routeId: String, preselect: Boolean) {
        detail = null
        directionRow.removeAllViews()
        directionRow.addView(tv("정류장 목록을 불러오는 중…", 14f, pal.dim).apply { setPadding(dp(2), dp(12), 0, 0) })
        stopList.removeAllViews()
        stopFilterInput.visibility = View.GONE
        stopCountLabel.visibility = View.GONE
        io.execute {
            val result = runCatching { Gbis.routeDetail(routeId) }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                result.onSuccess { d ->
                    if (d == null || d.stops.isEmpty()) {
                        renderDetailError("노선 정보를 찾지 못했어요") { loadDetail(routeId, preselect) }
                        return@post
                    }
                    detail = d
                    if (d.routeTypeCd.isNotEmpty() && routeTypeCd.isEmpty()) routeTypeCd = d.routeTypeCd
                    direction = when {
                        d.turnSeq <= 0 -> 0
                        preselect && directionLabel.isNotEmpty() && directionLabel == "${d.farName} 방면" -> 1
                        preselect && directionLabel.isNotEmpty() && directionLabel == "${d.startName} 방면" -> 2
                        preselect && stationId.isNotEmpty() -> {
                            val found = d.stops.firstOrNull { it.stationId == stationId }
                            if (found != null && found.staOrder > d.turnSeq) 2 else 1
                        }
                        else -> 1
                    }
                    if (direction == 1) directionLabel = "${d.farName} 방면"
                    if (direction == 2) directionLabel = "${d.startName} 방면"
                    stopFilterInput.visibility = View.VISIBLE
                    stopCountLabel.visibility = View.VISIBLE
                    renderDirections()
                    renderStops()
                    renderSettingLine()
                    updateSummary()
                }.onFailure { e ->
                    val msg = (e as? GbisException)?.message ?: "노선 정보를 불러오지 못했어요"
                    renderDetailError(msg) { loadDetail(routeId, preselect) }
                }
            }
        }
    }

    private fun renderDetailError(msg: String, onRetry: () -> Unit) {
        directionRow.removeAllViews()
        directionRow.addView(tv("⚠ $msg", 14f, pal.coralSoftText).apply { setPadding(dp(2), dp(12), 0, 0) })
        directionRow.addView(pill("다시 시도", pal.coral, 0xFFFFFFFF.toInt(), size = 13f, hPad = 12, vPad = 9, onClick = onRetry),
            lpMatch(top = 8))
    }

    private fun renderDirections() {
        directionRow.removeAllViews()
        val d = detail ?: return
        if (d.turnSeq <= 0) {
            direction = 0
            directionLabel = ""
            directionRow.addView(tv("정류장 ${d.stops.size}개 · 방향 구분 없음", 12.5f, pal.dim)
                .apply { setPadding(dp(2), dp(10), 0, 0) })
            return
        }
        directionRow.addView(tv("어느 쪽으로 가는 버스를 타세요?", 12.5f, pal.dim)
            .apply { setPadding(dp(2), dp(10), 0, dp(6)) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val opts = listOf(1 to "${d.farName} 방면", 2 to "${d.startName} 방면")
        for ((idx, pair) in opts.withIndex()) {
            val (dir, label) = pair
            val on = direction == dir
            val chip = TextView(this).apply {
                text = label
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(11), dp(8), dp(11))
                isClickable = true
                includeFontPadding = false
                maxLines = 2
                setTextColor(if (on) pal.onPrimary else pal.text)
                if (on) setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = ripple(rounded(if (on) pal.primary else pal.surface2, 14f))
                setOnClickListener {
                    direction = dir
                    directionLabel = label
                    renderDirections()
                    renderStops()
                    updateSummary()
                }
            }
            row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (idx == 0) marginEnd = dp(8) })
        }
        directionRow.addView(row)
    }

    private fun renderStops() {
        stopList.removeAllViews()
        val d = detail ?: return
        val stops = when (direction) {
            1 -> d.stops.filter { it.staOrder <= d.turnSeq }
            2 -> d.stops.filter { it.staOrder > d.turnSeq }
            else -> d.stops
        }
        val query = stopFilterInput.text.toString().trim()
        val filtered = if (query.isEmpty()) stops else stops.filter { it.name.contains(query, ignoreCase = true) }
        stopCountLabel.text = if (query.isEmpty()) "정류장 ${stops.size}개 · 이름으로 검색할 수 있어요"
        else "정류장 ${stops.size}개 중 ‘$query’ 검색 결과 ${filtered.size}개"
        if (filtered.isEmpty()) {
            stopList.addView(tv("검색 결과가 없어요. 다른 이름으로 찾아보세요.", 13.5f, pal.dim).apply {
                setPadding(dp(2), dp(10), 0, 0)
            })
            return
        }
        val maxShow = 80
        for (s in filtered.take(maxShow)) {
            val selected = s.stationId == stationId
            stopList.addView(optionRow(
                (if (selected) "✓ " else "") + "${s.staOrder}. ${s.name}",
                selected = selected
            ) { selectStop(s) }, lpMatch(top = 6))
        }
        if (filtered.size > maxShow) {
            stopList.addView(tv("외 ${filtered.size - maxShow}개 — 정류장 이름을 검색해 좁혀 보세요", 12f, pal.dim).apply {
                setPadding(dp(2), dp(8), 0, 0)
            })
        }
    }

    private fun selectStop(s: StopInfo) {
        val d = detail
        stationId = s.stationId
        stationName = s.name
        directionLabel = when {
            d == null || d.turnSeq <= 0 -> ""
            direction == 2 -> "${d.startName} 방면"
            else -> "${d.farName} 방면"
        }
        stationLat = 0.0
        stationLng = 0.0
        renderStops()
        renderSettingLine()
        updateSummary()
        renderGeoLine()
        geocodeStation(s.name)
    }

    private fun geocodeStation(name: String) {
        geoLine.text = "📍 정류장 위치 확인 중…"
        val appCtx = applicationContext
        // 현재 위치(마지막 저장 위치) 주변을 먼저 찾게 해 동명 정류장이 다른 도시로 잡히는 것을 줄인다
        val near = Loc.last(appCtx, prefs)
        io.execute {
            val p = try { Loc.geocode(appCtx, name, near) } catch (e: Exception) { null }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                if (stationName != name) return@post
                // 현재 위치에서 너무 멀거나(80km 밖) 좌표를 못 찾으면 0.0 으로 두어 반경 판정을 건너뛰게 한다
                if (p != null && (near == null ||
                        Loc.distanceMeters(near.first, near.second, p.first, p.second) <= 80_000.0)) {
                    stationLat = p.first
                    stationLng = p.second
                } else {
                    stationLat = 0.0
                    stationLng = 0.0
                }
                renderGeoLine()
            }
        }
    }

    private fun save() {
        if (routeId.isEmpty() || stationId.isEmpty()) {
            Toast.makeText(this, "노선과 정류장을 먼저 골라 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        if (ScheduleLogic.daySet(days).isEmpty()) {
            Toast.makeText(this, "요일을 하나 이상 골라 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        if (alertMins.isEmpty()) {
            Toast.makeText(this, "알림 기준을 하나 이상 골라 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        // 시작과 끝이 같으면 빈 시간대로 보고 알림을 울리지 않는다(ScheduleLogic.isInWindow). 저장 전에 막는다.
        if (startMin == endMin) {
            Toast.makeText(this, "시작과 끝 시각이 같으면 알림이 울리지 않아요. 시간을 다르게 골라 주세요", Toast.LENGTH_LONG).show()
            return
        }
        val list = prefs.loadSettings()
        val old = existing
        val id = if (editId.isNotEmpty()) editId else BusSetting.newId()
        val base = old?.copy(
            id = id,
            routeId = routeId,
            routeNm = routeNm,
            routeTypeCd = if (routeTypeCd.isNotEmpty()) routeTypeCd else old.routeTypeCd,
            directionLabel = directionLabel,
            stationId = stationId,
            stationName = stationName,
            stationLat = stationLat,
            stationLng = stationLng,
            days = ScheduleLogic.daySet(days).sorted().joinToString(","),
            startMin = startMin,
            endMin = endMin,
            alertMins = alertMins.toSet()
        ) ?: BusSetting(
            id = id,
            routeId = routeId,
            routeNm = routeNm,
            directionLabel = directionLabel,
            stationId = stationId,
            stationName = stationName,
            stationLat = stationLat,
            stationLng = stationLng,
            days = ScheduleLogic.daySet(days).sorted().joinToString(","),
            startMin = startMin,
            endMin = endMin,
            alertMins = alertMins.toSet(),
            enabled = true,
            pinned = false,
            routeTypeCd = routeTypeCd
        )
        val i = list.indexOfFirst { it.id == base.id }
        if (i >= 0) list[i] = base else list.add(base)
        prefs.saveSettings(list)
        // 저장한 설정이 위젯에 바로 반영되게 한다 (W5)
        WidgetUpdater.notifySettingsChanged(this)
        // 정류장 좌표·켜짐이 바뀌었으니 지오펜스도 다시 등록한다 (v0.9.0)
        GeofenceManager.sync(applicationContext)
        // 새 시간대가 생겼거나 시각이 바뀌었으면 다음 시간대 시작 예약도 다시 잡는다
        AlertWorker.armNextWindow(this)
        Toast.makeText(this, "저장했어요", Toast.LENGTH_SHORT).show()
        finish()
    }
}
