package com.happybrown.busarrival

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.content.res.ColorStateList
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : StyledActivity() {

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var settingsList: LinearLayout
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

    private var settings: MutableList<BusSetting> = ArrayList()
    private var heroSetting: BusSetting? = null
    private var arrival: Arrival? = null
    private var asOfText: String = ""
    private var myLoc: Pair<Double, Double>? = null

    private val autoRefresh = object : Runnable {
        override fun run() {
            captureLocation()
            reload()
            ui.postDelayed(this, 30000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        AlertWorker.ensurePeriodic(this)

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

        // ── 설정 목록 ──
        root.addView(tv("내 설정", 16f, pal.text, true).apply { setPadding(0, dp(18), 0, dp(2)) })
        settingsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(settingsList)
        root.addView(pill("+ 새 설정 추가", pal.accent, pal.accentText) { openEditor(null) }, lpMatch(top = 10))

        // ── 알림 스위치 ──
        val alertCard = card()
        alertCard.addView(tv("알림", 16f, pal.text, true))
        alertCard.addView(switchRow("알림 켜기", "끄면 도착 알림을 보내지 않아요", prefs.enabled) {
            prefs.enabled = it
            updateBanner()
        })
        alertCard.addView(switchRow(
            "정류장 2km 밖이면 알림 끄기",
            "이미 정류장에서 멀어졌으면 그날 알림을 멈춰요",
            prefs.locationOff
        ) { prefs.locationOff = it })
        alertCard.addView(switchRow(
            "공휴일엔 알림 끄기",
            "신정·설날·추석 같은 공휴일 아침엔 알림을 쉬어요",
            prefs.skipHolidays
        ) { prefs.skipHolidays = it; updateBanner() })
        root.addView(alertCard, lpMatch(top = 14))

        root.addView(tv("경기버스정보 실시간 도착 정보 기준", 11f, pal.dim).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        })

        requestPermissionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        captureLocation()
        reload()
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

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) {
            if (Build.VERSION.SDK_INT >= 29 &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 2)
            }
            captureLocation()
        }
    }

    private fun requestPermissionsIfNeeded() {
        val need = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)
    }

    /** 앱을 열었을 때 위치를 한 번 받아 저장해 둔다 (백그라운드 알림이 거리를 재는 데 쓴다) */
    private fun captureLocation() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return
        try {
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            var best: Location? = null
            for (prov in listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )) {
                val l = try { lm.getLastKnownLocation(prov) } catch (e: SecurityException) { null } ?: continue
                if (best == null || l.time > best.time) best = l
            }
            if (best != null) saveLocation(best, false)
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) { saveLocation(location, true) }
            }
            val prov = if (fine) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
            try {
                lm.requestSingleUpdate(prov, listener, Looper.getMainLooper())
            } catch (e: Exception) {
                try { lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, listener, Looper.getMainLooper()) } catch (e2: Exception) { }
            }
        } catch (e: Exception) {
            // 위치 서비스를 못 쓰면 거리 확인은 건너뛴다
        }
    }

    private fun saveLocation(l: Location, notify: Boolean) {
        prefs.lastLat = l.latitude
        prefs.lastLng = l.longitude
        prefs.lastLocTime = l.time
        myLoc = l.latitude to l.longitude
        if (notify) ui.post { if (!isFinishing) reload() }
    }

    /** 지금 위치에서 그 설정의 정류장까지 거리(m). 위치나 좌표를 모르면 null */
    private fun distTo(s: BusSetting): Double? {
        val loc = myLoc ?: return null
        if (s.stationLat == 0.0 || s.stationLng == 0.0) return null
        return Loc.distanceMeters(loc.first, loc.second, s.stationLat, s.stationLng)
    }

    private fun fmtDist(m: Double): String =
        if (m < 1000) "${Math.round(m)}m" else String.format(Locale.KOREA, "%.1fkm", m / 1000)

    // ───────── 목록 ─────────

    private fun reload() {
        if (myLoc == null) myLoc = Loc.last(this, prefs)
        settings = prefs.loadSettings()
        val enabled = settings.filter { it.enabled }
        // 지금 위치에서 가장 가까운 설정을 도착판에 보여 준다
        heroSetting = enabled
            .mapNotNull { s -> distTo(s)?.let { s to it } }
            .minByOrNull { it.second }?.first
            ?: enabled.firstOrNull() ?: settings.firstOrNull()
        renderSettingsList()
        if (heroSetting == null) {
            arrival = null
            showPlaceholder()
        } else {
            refreshArrival()
        }
    }

    private fun renderSettingsList() {
        settingsList.removeAllViews()
        if (settings.isEmpty()) {
            settingsList.addView(tv("아직 설정이 없어요. '+ 새 설정 추가'로 노선과 정류장을 골라 주세요.", 14f, pal.dim)
                .apply { setPadding(0, dp(10), 0, 0) })
            return
        }
        for (s in settings) {
            val c = card()
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(tv("${s.routeNm} · ${s.stationName}", 15f, pal.text, true))
            if (s.directionLabel.isNotEmpty()) col.addView(tv(s.directionLabel, 13f, pal.dim))
            top.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            top.addView(Switch(this).apply {
                isChecked = s.enabled
                thumbTintList = ColorStateList(states, intArrayOf(pal.accent, pal.dim))
                trackTintList = ColorStateList(states, intArrayOf(pal.accent, pal.surface2))
                setOnCheckedChangeListener { _, v ->
                    val list = prefs.loadSettings()
                    val i = list.indexOfFirst { it.id == s.id }
                    if (i >= 0) {
                        list[i] = list[i].copy(enabled = v)
                        prefs.saveSettings(list)
                    }
                    reload()
                }
            })
            c.addView(top)
            val alertText = if (s.alertMins.isEmpty()) "알림 기준 없음"
            else s.alertMins.sortedDescending().joinToString("·") { "${it}분" } + " 전"
            c.addView(tv("${dayNames(s.days)} ${fmt(s.startMin)}~${fmt(s.endMin)} · $alertText", 13f, pal.dim)
                .apply { setPadding(0, dp(6), 0, 0) })
            distTo(s)?.let { d ->
                val near = d <= 2000.0
                val tail = if (near) " · 가까워요" else " · 2km 밖이라 알림을 쉬어요"
                c.addView(tv("지금 위치에서 ${fmtDist(d)}$tail", 12f, if (near) pal.accent else pal.dim)
                    .apply { setPadding(0, dp(3), 0, 0) })
            }
            val btns = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            btns.addView(pill("수정", pal.surface2, pal.text) { openEditor(s.id) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            btns.addView(pill("삭제", pal.surface2, 0xFFB3261E.toInt()) { confirmDelete(s) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
            c.addView(btns)
            settingsList.addView(c, lpMatch(top = 10))
        }
    }

    private fun confirmDelete(s: BusSetting) {
        AlertDialog.Builder(this)
            .setTitle("설정 삭제")
            .setMessage("${s.routeNm} · ${s.stationName} 설정을 지울까요?")
            .setPositiveButton("삭제") { _, _ ->
                val list = prefs.loadSettings()
                list.removeAll { it.id == s.id }
                prefs.saveSettings(list)
                reload()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun openEditor(id: String?) {
        startActivity(Intent(this, EditActivity::class.java).apply { putExtra("id", id ?: "") })
    }

    private fun fmt(min: Int): String = String.format(Locale.KOREA, "%02d:%02d", min / 60, min % 60)

    private fun dayNames(csv: String): String {
        val order = listOf(2 to "월", 3 to "화", 4 to "수", 5 to "목", 6 to "금", 7 to "토", 1 to "일")
        val set = csv.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
        val s = order.filter { it.first in set }.joinToString("") { it.second }
        return if (s.isEmpty()) "없음" else s + "요일"
    }

    // ───────── 도착 정보 ─────────

    private fun showPlaceholder() {
        heroStation.text = "📍 아직 설정이 없어요"
        heroRoute.text = "아래 '+ 새 설정 추가'로 노선과 정류장을 골라 주세요"
        heroBig.text = "—"
        heroUnit.text = ""
        heroSub.text = ""
        heroMeta.text = ""
        heroAsOf.text = ""
        banner.visibility = View.GONE
        nextWrap.visibility = View.GONE
    }

    private fun refreshArrival() {
        val s = heroSetting
        if (s == null || s.stationId.isEmpty()) {
            showPlaceholder()
            return
        }
        val d = distTo(s)
        if (d != null && d > 2000.0) {
            arrival = null
            renderFar(s, d)
            return
        }
        heroRefresh.text = "불러오는 중…"
        val stationId = s.stationId
        val routeId = s.routeId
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
        val s = heroSetting ?: return
        val a = arrival
        heroStation.text = "📍 ${s.stationName}"
        heroRoute.text = buildString {
            append(s.routeNm.ifEmpty { "노선" })
            if (s.directionLabel.isNotEmpty()) append(" · ").append(s.directionLabel)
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

    private fun isHolidayToday(): Boolean {
        val key = SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(Date())
        return Holidays.isHoliday(key)
    }

    private fun updateBanner() {
        val s = heroSetting
        val t = arrival?.predictTime1 ?: -1
        val far = s != null && (distTo(s) ?: 0.0) > 2000.0
        val hit = if (prefs.enabled && t >= 0 && s != null && !far)
            s.alertMins.filter { it >= t }.minOrNull() else null
        if (hit != null) {
            banner.text = "⏰ ${hit}분 전이에요 — 나갈 준비하세요"
            banner.visibility = View.VISIBLE
        } else if (prefs.enabled && prefs.skipHolidays && isHolidayToday()) {
            banner.text = "🎉 오늘은 공휴일이라 알림을 쉬어요"
            banner.visibility = View.VISIBLE
        } else {
            banner.visibility = View.GONE
        }
    }

    /** 정류장에서 2km 넘게 떨어져 있을 때: 도착 정보 대신 위치 안내 */
    private fun renderFar(s: BusSetting, dist: Double) {
        heroStation.text = "📍 ${s.stationName}"
        heroRoute.text = buildString {
            append(s.routeNm.ifEmpty { "노선" })
            if (s.directionLabel.isNotEmpty()) append(" · ").append(s.directionLabel)
        }
        heroBig.text = "—"
        heroUnit.text = ""
        heroSub.text = "지금 정류장에서 ${fmtDist(dist)} 떨어져 있어요"
        heroMeta.text = "정류장 2km 안에 들어오면 도착 정보를 보여드려요"
        heroAsOf.text = "위치 기준 · " + SimpleDateFormat("HH:mm", Locale.KOREA).format(Date())
        heroRefresh.text = "새로고침"
        banner.visibility = View.GONE
        nextWrap.visibility = View.GONE
    }
}
