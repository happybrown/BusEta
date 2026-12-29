package com.happybrown.busarrival

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var arrivalView: TextView
    private lateinit var routeInput: EditText
    private lateinit var routeResults: LinearLayout
    private lateinit var directionRow: LinearLayout
    private lateinit var stopList: LinearLayout
    private lateinit var windowLabel: TextView
    private lateinit var dayRow: LinearLayout
    private lateinit var summary: TextView

    private var detail: RouteDetail? = null
    private var direction: Int = 0 // 1 = 회차점 방면, 2 = 기점 방면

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

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(24))
        }
        setContentView(ScrollView(this).apply { addView(root) })

        root.addView(heading("버스 도착 알림"))

        arrivalView = TextView(this).apply {
            textSize = 17f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(4), 0, dp(8))
        }
        root.addView(arrivalView)
        root.addView(button("지금 도착 정보 보기") { refreshArrival() })

        root.addView(section("노선"))
        val routeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        routeInput = EditText(this).apply {
            hint = "노선 번호"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        routeRow.addView(routeInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        routeRow.addView(button("찾기") { searchRoute() })
        root.addView(routeRow)

        routeResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(routeResults)

        root.addView(section("방향"))
        directionRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(directionRow)

        root.addView(section("정류장"))
        stopList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(stopList)

        root.addView(section("출퇴근 시간"))
        windowLabel = TextView(this).apply { textSize = 16f }
        root.addView(windowLabel)
        val timeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        timeRow.addView(button("시작 시간") { pickTime(true) })
        timeRow.addView(button("끝 시간") { pickTime(false) })
        root.addView(timeRow)
        dayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(dayRow)

        root.addView(section("알림"))
        root.addView(CheckBox(this).apply {
            text = "20분 전 알림"
            isChecked = prefs.alert20
            setOnCheckedChangeListener { _, v -> prefs.alert20 = v }
        })
        root.addView(CheckBox(this).apply {
            text = "15분 전 알림"
            isChecked = prefs.alert15
            setOnCheckedChangeListener { _, v -> prefs.alert15 = v }
        })
        root.addView(CheckBox(this).apply {
            text = "알림 켜기"
            isChecked = prefs.enabled
            setOnCheckedChangeListener { _, v -> prefs.enabled = v }
        })

        summary = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.GRAY)
            setPadding(0, dp(12), 0, 0)
        }
        root.addView(summary)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        routeInput.setText(prefs.routeNm)
        renderDays()
        renderWindow()
        renderSummary()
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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun heading(text: String) = TextView(this).apply {
        this.text = text
        textSize = 22f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, 0, 0, dp(8))
    }

    private fun section(text: String) = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(20), 0, dp(4))
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun pickTime(isStart: Boolean) {
        val current = if (isStart) prefs.startMin else prefs.endMin
        TimePickerDialog(this, { _, h, m ->
            if (isStart) prefs.startMin = h * 60 + m else prefs.endMin = h * 60 + m
            renderWindow()
        }, current / 60, current % 60, true).show()
    }

    private fun fmt(min: Int): String = String.format("%02d:%02d", min / 60, min % 60)

    private fun dayNames(csv: String): String {
        val order = listOf(2 to "월", 3 to "화", 4 to "수", 5 to "목", 6 to "금", 7 to "토", 1 to "일")
        val set = csv.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
        val s = order.filter { it.first in set }.joinToString("") { it.second }
        return if (s.isEmpty()) "없음" else s + "요일"
    }

    private fun renderWindow() {
        windowLabel.text = "매주 ${dayNames(prefs.days)}  ${fmt(prefs.startMin)} ~ ${fmt(prefs.endMin)}"
    }

    private fun renderDays() {
        dayRow.removeAllViews()
        val items = listOf(2 to "월", 3 to "화", 4 to "수", 5 to "목", 6 to "금", 7 to "토", 1 to "일")
        val set = prefs.days.split(",").mapNotNull { it.trim().toIntOrNull() }.toMutableSet()
        for ((dow, name) in items) {
            dayRow.addView(CheckBox(this).apply {
                text = name
                isChecked = dow in set
                setOnCheckedChangeListener { _, v ->
                    if (v) set.add(dow) else set.remove(dow)
                    prefs.days = set.sorted().joinToString(",")
                    renderWindow()
                }
            })
        }
    }

    private fun renderSummary() {
        val dir = prefs.directionLabel
        summary.text = "지금 설정: ${prefs.routeNm} · ${prefs.stationName}" + if (dir.isEmpty()) "" else " · $dir"
    }

    private fun searchRoute() {
        val keyword = routeInput.text.toString().trim()
        if (keyword.isEmpty()) return
        routeResults.removeAllViews()
        routeResults.addView(TextView(this).apply { text = "찾는 중…" })
        io.execute {
            val routes = try { Gbis.searchRoutes(keyword) } catch (e: Exception) { emptyList() }
            ui.post {
                routeResults.removeAllViews()
                if (routes.isEmpty()) {
                    routeResults.addView(TextView(this).apply { text = "노선을 못 찾았어요. 번호를 확인해 주세요." })
                    return@post
                }
                for (r in routes) {
                    routeResults.addView(button("${r.routeNm}  (${r.region})") { selectRoute(r) })
                }
            }
        }
    }

    private fun selectRoute(r: RouteInfo) {
        prefs.routeId = r.routeId
        prefs.routeNm = r.routeNm
        routeResults.removeAllViews()
        routeResults.addView(TextView(this).apply { text = "노선: ${r.routeNm}" })
        directionRow.removeAllViews()
        directionRow.addView(TextView(this).apply { text = "정류장 목록을 불러오는 중…" })
        stopList.removeAllViews()
        renderSummary()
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
            directionRow.addView(TextView(this).apply { text = "노선 정보를 못 불러왔어요." })
            return
        }
        if (d.turnSeq <= 0) {
            direction = 0
            renderStops()
            return
        }
        directionRow.addView(TextView(this).apply { text = "어느 쪽으로 가는 버스를 타세요?" })
        directionRow.addView(button("${d.farName} 방면") { direction = 1; renderStops() })
        directionRow.addView(button("${d.startName} 방면") { direction = 2; renderStops() })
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
            stopList.addView(TextView(this).apply { text = "정류장이 없어요." })
            return
        }
        for (s in stops) {
            stopList.addView(button("${s.staOrder}. ${s.name}") { selectStop(d, s) })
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
        stopList.addView(TextView(this).apply { text = "선택한 정류장: ${s.name}" })
        renderSummary()
        refreshArrival()
    }

    private fun refreshArrival() {
        if (prefs.stationId.isEmpty()) {
            arrivalView.text = "노선을 찾고 정류장을 골라 주세요."
            return
        }
        val stationId = prefs.stationId
        val routeId = prefs.routeId
        io.execute {
            val list = try { Gbis.arrivals(stationId) } catch (e: Exception) { null }
            ui.post {
                if (list == null) {
                    arrivalView.text = "도착 정보를 못 불러왔어요. 잠시 뒤 다시 해 보세요."
                    return@post
                }
                val a = list.firstOrNull { it.routeId == routeId }
                arrivalView.text = if (a == null) {
                    "지금은 ${prefs.routeNm} 도착 정보가 없어요 (운행 시간이 아닐 수 있어요)"
                } else {
                    val where = if (a.stationNm1.isNotEmpty()) " · 지금 ${a.stationNm1} (${a.locationNo1}정류장 전)" else ""
                    val next = if (a.predictTime2 > 0) " · 다음 버스 ${a.predictTime2}분 후" else ""
                    "다음 버스: ${a.predictTime1}분 후$where$next"
                }
            }
        }
    }
}
