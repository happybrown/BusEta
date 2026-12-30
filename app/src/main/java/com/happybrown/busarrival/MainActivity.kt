package com.happybrown.busarrival

import android.Manifest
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
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : StyledActivity() {

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var hero: LinearLayout
    private lateinit var heroStation: TextView
    private lateinit var heroRoute: TextView
    private lateinit var heroBadge: TextView
    private lateinit var heroDirection: TextView
    private lateinit var heroBig: TextView
    private lateinit var heroUnit: TextView
    private lateinit var heroUrgency: TextView
    private lateinit var heroSeat: TextView
    private lateinit var heroSeatHint: TextView
    private lateinit var heroSub: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroAsOf: TextView
    private lateinit var heroRefresh: TextView
    private lateinit var banner: TextView
    private lateinit var errorCard: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var retryBtn: TextView
    private lateinit var nextWrap: LinearLayout
    private lateinit var nextBody: LinearLayout
    private lateinit var permWrap: LinearLayout
    private lateinit var settingsList: LinearLayout
    private lateinit var emptyCard: LinearLayout
    private lateinit var countChip: TextView
    private lateinit var subtitle: TextView

    private var settings: MutableList<BusSetting> = ArrayList()
    private var heroSetting: BusSetting? = null
    private var arrival: Arrival? = null
    private var asOfText: String = ""
    private var myLoc: Pair<Double, Double>? = null
    private var loadingId: String? = null
    private var nextRefreshAt = 0L

    private val ticker = object : Runnable {
        override fun run() {
            updateAsOf()
            val s = heroSetting
            if (s != null && loadingId == null && nextRefreshAt > 0 && System.currentTimeMillis() >= nextRefreshAt) {
                captureLocation()
                refreshArrival(false)
            }
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        AlertWorker.ensurePeriodic(this)
        Notify.ensureChannels(this)

        swipe = SwipeRefreshLayout(this).apply {
            setBackgroundColor(pal.bg)
            setColorSchemeColors(pal.primary, pal.amber, pal.teal)
            setProgressBackgroundColorSchemeColor(pal.surface)
            setOnRefreshListener { refreshArrival(true) }
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        applyInsetsPadding(root, 16, 8, 16, 28)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(pal.bg)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root)
        }
        swipe.addView(scroll)
        setContentView(swipe)

        // ── 머리글 ──
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, dp(8), 4, dp(10))
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(tv("버스에타", 26f, pal.text, true))
        subtitle = tv("경기버스정보 실시간 도착판", 12.5f, pal.dim).apply { setPadding(0, dp(4), 0, 0) }
        titleCol.addView(subtitle)
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(pill("⚙ 설정", pal.surface2, pal.text, size = 13f, hPad = 12, vPad = 9) {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        })
        root.addView(header)

        // ── 히어로: 다음 버스 도착판 ──
        hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradient(pal.heroFrom, pal.heroTo, 28f, GradientDrawable.Orientation.TL_BR)
            setPadding(dp(20), dp(18), dp(20), dp(16))
            elevation = dp(5).toFloat()
        }
        root.addView(hero, lpMatch())

        val heroTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroStation = tv("📍 정류장", 13.5f, pal.heroSub, true)
        heroTop.addView(heroStation, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heroTop.addView(pill("● 실시간", pal.heroGlass, pal.heroText, size = 11f, hPad = 9, vPad = 5))
        hero.addView(heroTop)

        val routeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        heroRoute = tv("—", 25f, pal.heroText, true, tnum = true)
        heroBadge = pill("광역", argb(0.22f, pal.heroAccent), pal.heroAccent, size = 11.5f, hPad = 8, vPad = 4).apply {
            visibility = View.GONE
        }
        heroDirection = tv("", 13f, pal.heroSub).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        heroUrgency = pill("여유", pal.heroGlass, pal.heroText, size = 12.5f, hPad = 12, vPad = 7).apply {
            visibility = View.GONE
        }
        routeRow.addView(heroRoute)
        routeRow.addView(heroBadge, lpWrap(start = 8))
        routeRow.addView(heroDirection, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(8); marginEnd = dp(8)
        })
        routeRow.addView(heroUrgency)
        hero.addView(routeRow)

        val bigRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        heroBig = tv("—", 74f, pal.heroText, true, tnum = true)
        heroUnit = tv("", 22f, pal.heroText, true)
        heroSeat = pill("좌석 정보 없음", pal.heroGlass, pal.heroSub, size = 18f, hPad = 14, vPad = 11).apply {
            visibility = View.GONE
            fontFeatureSettings = "tnum"
        }
        bigRow.addView(heroBig)
        bigRow.addView(heroUnit, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) })
        bigRow.addView(TextView(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        bigRow.addView(heroSeat)
        hero.addView(bigRow)

        heroSeatHint = tv("", 13f, pal.heroText, true).apply {
            setPadding(0, dp(7), 0, 0)
            visibility = View.GONE
        }
        hero.addView(heroSeatHint)

        heroSub = tv("", 13.5f, pal.heroSub).apply { setPadding(0, dp(2), 0, 0) }
        hero.addView(heroSub)
        heroMeta = tv("", 12.5f, argb(0.82f, pal.heroSub)).apply { setPadding(0, dp(5), 0, 0) }
        hero.addView(heroMeta)

        hero.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(14); bottomMargin = dp(10)
            }
            setBackgroundColor(argb(0.18f, 0xFFFFFFFF.toInt()))
        })

        val heroBottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroAsOf = tv("", 11.5f, argb(0.78f, pal.heroSub))
        heroBottom.addView(heroAsOf, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heroRefresh = pill("↻ 새로고침", pal.heroGlass, pal.heroText, size = 12.5f, hPad = 12, vPad = 8) {
            refreshArrival(true)
        }
        heroBottom.addView(heroRefresh)
        hero.addView(heroBottom)

        // ── 앱 안 배너 ──
        banner = tv("", 14.5f, pal.amberSoftText, true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = rounded(pal.amberSoft, 18f, argb(0.45f, pal.amber))
            visibility = View.GONE
        }
        root.addView(banner, lpMatch(top = 12))

        // ── 오류 카드 (한 번에 다시 시도) ──
        errorCard = card(radiusDp = 20f, fill = pal.coralSoft, stroke = argb(0.35f, pal.coral), elev = 0).apply {
            visibility = View.GONE
        }
        val errRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        errorText = tv("", 13.5f, pal.coralSoftText, true)
        errRow.addView(errorText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        retryBtn = pill("다시 시도", pal.coral, 0xFFFFFFFF.toInt(), size = 13f, hPad = 12, vPad = 9) {
            refreshArrival(true)
        }
        errRow.addView(retryBtn)
        errorCard.addView(errRow)
        root.addView(errorCard, lpMatch(top = 12))

        // ── 다다음 버스 ──
        nextWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        nextWrap.addView(tv("다다음 버스", 15.5f, pal.text, true).apply { setPadding(dp(2), dp(16), 0, dp(8)) })
        nextBody = card(radiusDp = 22f)
        nextWrap.addView(nextBody)
        root.addView(nextWrap)

        // ── 권한 건강 카드 ──
        permWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(permWrap)

        // ── 내 정류장 ──
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(20), 0, 0)
        }
        section.addView(tv("내 정류장", 17f, pal.text, true))
        countChip = pill("0개", pal.surface2, pal.dim, size = 12f, hPad = 9, vPad = 5)
        section.addView(countChip, lpWrap(start = 8))
        section.addView(TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        section.addView(pill("+ 정류장 추가", pal.primary, pal.onPrimary, size = 13.5f, hPad = 14, vPad = 10) {
            openEditor(null)
        })
        root.addView(section)

        emptyCard = card(radiusDp = 24f).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            visibility = View.GONE
        }
        emptyCard.addView(tv("🚌", 42f, pal.text))
        emptyCard.addView(tv("아직 등록한 정류장이 없어요", 16f, pal.text, true).apply { setPadding(0, dp(10), 0, 0) })
        emptyCard.addView(tv("노선 번호로 검색해 출퇴근 정류장을 추가해 보세요.", 13f, pal.dim).apply {
            setPadding(0, dp(6), 0, 0)
            gravity = Gravity.CENTER
        })
        emptyCard.addView(primaryPill("첫 정류장 추가") { openEditor(null) }, lpMatch(top = 14))
        root.addView(emptyCard, lpMatch(top = 12))

        settingsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(settingsList)

        // ── 알림 전역 설정 ──
        val alertCard = card(radiusDp = 24f)
        alertCard.addView(tv("알림", 16f, pal.text, true))
        alertCard.addView(switchRow("알림 받기", "끄면 도착 알림을 보내지 않아요", prefs.enabled) {
            prefs.enabled = it
            updateBanner()
        })
        root.addView(alertCard, lpMatch(top = 16))

        root.addView(tv("경기버스정보 실시간 도착 정보 기준 · 버스에타", 11f, pal.dim).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERM)
        }
    }

    override fun onResume() {
        super.onResume()
        renderPermissions()
        captureLocation()
        reload()
        nextRefreshAt = System.currentTimeMillis() + prefs.refreshSec * 1000L
        subtitle.text = "${prefs.refreshSec}초마다 자동 갱신 · 경기버스정보 실시간"
        ui.removeCallbacks(ticker)
        ui.post(ticker)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        reload()
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(ticker)
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERM) {
            if (Build.VERSION.SDK_INT >= 29 &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQ_BG_LOC)
            }
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            ) {
                captureLocation()
            }
            renderPermissions()
        }
    }

    private fun renderPermissions() {
        permWrap.removeAllViews()
        val cards = ArrayList<View>()

        val notifRuntime = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 33 && !notifRuntime) {
            cards.add(permCard("🔔", "알림 권한이 꺼져 있어요", "버스 도착 알림을 받으려면 알림 권한을 허용해 주세요.", "권한 허용") {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERM)
            })
        } else if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            cards.add(permCard("🔕", "앱 알림이 꺼져 있어요", "기기 설정에서 버스에타 알림을 켜 주세요.", "알림 설정 열기") {
                try {
                    startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    )
                } catch (e: Exception) {
                    openAppDetailsSettings()
                }
            })
        }

        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine) {
            cards.add(permCard("📍", "위치 권한이 꺼져 있어요", "정류장 반경 밖 자동 끄기와 가까운 정류장 안내에 사용해요.", "권한 허용") {
                requestPermissions(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    ), REQ_PERM
                )
            })
        }
        for (v in cards) permWrap.addView(v, lpMatch(top = 12))
    }

    private fun openAppDetailsSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) { }
    }

    private fun permCard(icon: String, title: String, hint: String, action: String, onClick: () -> Unit): View {
        val c = card(radiusDp = 22f, fill = pal.amberSoft, stroke = argb(0.35f, pal.amber), elev = 0)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(tv(icon, 22f, pal.amberSoftText))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(title, 14.5f, pal.amberSoftText, true))
        col.addView(tv(hint, 12f, pal.text).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(10)
        })
        c.addView(row)
        c.addView(pill(action, pal.amber, pal.onAmber, size = 13f, hPad = 12, vPad = 9, onClick = onClick), lpMatch(top = 10))
        return c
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
                try {
                    lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, listener, Looper.getMainLooper())
                } catch (e2: Exception) { }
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

    private fun fmtKm(m: Int): String = if (m % 1000 == 0) "${m / 1000}km" else String.format(Locale.KOREA, "%.1fkm", m / 1000.0)

    // ───────── 목록 ─────────

    private fun reload() {
        if (myLoc == null) myLoc = Loc.last(this, prefs)
        settings = prefs.loadSettings()
        val enabled = settings.filter { it.enabled }
        heroSetting = enabled.firstOrNull { it.pinned }
            ?: enabled.mapNotNull { s -> distTo(s)?.let { s to it } }.minByOrNull { it.second }?.first
            ?: enabled.firstOrNull() ?: settings.firstOrNull()
        countChip.text = "${settings.size}개"
        renderSettingsList()
        if (heroSetting == null) {
            arrival = null
            loadingId = null
            showPlaceholder()
        } else {
            refreshArrival(false)
        }
    }

    private fun renderSettingsList() {
        settingsList.removeAllViews()
        emptyCard.visibility = if (settings.isEmpty()) View.VISIBLE else View.GONE
        for ((index, s) in settings.withIndex()) {
            settingsList.addView(buildSettingCard(index, s), lpMatch(top = 12))
        }
    }

    private fun buildSettingCard(index: Int, s: BusSetting): View {
        val c = card(radiusDp = 24f)

        // 1행: 고정 + 노선 + 켜기/끄기
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(pill(
            if (s.pinned) "★" else "☆",
            if (s.pinned) pal.amberSoft else pal.surface2,
            if (s.pinned) pal.amberSoftText else pal.dim,
            size = 16f, hPad = 10, vPad = 7
        ) { togglePin(s) })
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(tv("${s.routeNm}번", 18f, if (s.enabled) pal.text else pal.dim, true))
        routeBadge(s.routeTypeCd)?.let { b -> titleRow.addView(b, lpWrap(start = 6)) }
        titleCol.addView(titleRow)
        titleCol.addView(tv(s.directionLabel.ifEmpty { "방향 미지정" }, 12.5f, pal.dim).apply {
            setPadding(0, dp(3), 0, 0)
        })
        top.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(10)
        })
        top.addView(switchWidget(s.enabled) { v -> setEnabled(s, v) })
        c.addView(top)

        // 정류장 이름
        c.addView(tv("📍 ${s.stationName}", 14.5f, if (s.enabled) pal.text else pal.dim, true).apply {
            setPadding(0, dp(10), 0, 0)
        })

        // 시간대 · 기준
        val window = "🕒 ${ScheduleLogic.daySummary(s.days)} ${ScheduleLogic.formatHHmm(s.startMin)}~${ScheduleLogic.formatHHmm(s.endMin)}"
        val alertText = if (s.alertMins.isEmpty()) "알림 기준 없음"
        else s.alertMins.sortedDescending().joinToString("·") { "${it}분" } + " 전"
        c.addView(tv("$window  ·  $alertText", 12.5f, pal.dim).apply { setPadding(0, dp(5), 0, 0) })

        // 거리 안내
        distTo(s)?.let { d ->
            val radius = prefs.autoDisableRadiusM
            val txt: String
            val col: Int
            if (radius == 0) {
                txt = "지금 위치에서 ${fmtDist(d)}"
                col = pal.dim
            } else if (d <= radius) {
                txt = "지금 위치에서 ${fmtDist(d)} · 반경 ${fmtKm(radius)} 안"
                col = pal.tealSoftText
            } else {
                txt = "지금 위치에서 ${fmtDist(d)} · 반경 ${fmtKm(radius)} 밖이면 오늘 알림을 쉬어요"
                col = pal.amberSoftText
            }
            c.addView(tv(txt, 12f, col).apply { setPadding(0, dp(4), 0, 0) })
        }

        // 오늘 상태 · 1회 알림 대기
        val today = ScheduleLogic.dateKey(Calendar.getInstance())
        val st = prefs.stateOf(s.id)
        val resting = ScheduleLogic.isRestingToday(st, today)
        val oneOffs = OneOffLogic.forSetting(prefs.oneOffs(), s.id, System.currentTimeMillis())
        val statusParts = ArrayList<String>()
        if (resting) statusParts.add(if (ScheduleLogic.isSkippedToday(st, today)) "오늘만 건너뜀" else "오늘 알림 꺼짐")
        oneOffs.minByOrNull { it.thresholdMin }?.let { statusParts.add("🔔 1회 알림 대기 · ${it.thresholdMin}분 전") }
        if (statusParts.isNotEmpty()) {
            val statusTv = tv(statusParts.joinToString(" · "), 12.5f, pal.amberSoftText, true).apply {
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = rounded(pal.amberSoft, 12f)
            }
            c.addView(statusTv, lpMatch(top = 8))
        }

        // 빠른 동작: 1회 알림 · 오늘만 건너뛰기
        val rowA = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        rowA.addView(pill("🔔 지금 1회 알림", pal.primarySoft, pal.primarySoftText, size = 13f, hPad = 10, vPad = 10) {
            showOneOffDialog(s)
        }, lpWeight(1f))
        rowA.addView(pill(
            if (resting) "↺ 오늘 다시 켜기" else "⏭ 오늘만 건너뛰기",
            if (resting) pal.amberSoft else pal.surface2,
            if (resting) pal.amberSoftText else pal.text,
            size = 13f, hPad = 10, vPad = 10
        ) { toggleRestToday(s) }, lpWeight(1f, start = 8))
        c.addView(rowA)

        // 관리: 수정 · 복제 · 삭제 · 순서
        val rowB = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        rowB.addView(pill("수정", pal.surface2, pal.text, size = 13f, hPad = 8, vPad = 9) { openEditor(s.id) }, lpWeight(1f))
        rowB.addView(pill("복제", pal.surface2, pal.text, size = 13f, hPad = 8, vPad = 9) { duplicate(s) }, lpWeight(1f, start = 6))
        rowB.addView(pill("삭제", pal.surface2, pal.coralSoftText, size = 13f, hPad = 8, vPad = 9) { confirmDelete(s) }, lpWeight(1f, start = 6))
        rowB.addView(pill(
            "▲",
            if (index > 0) pal.surface2 else pal.surface3,
            if (index > 0) pal.text else pal.dim,
            size = 12f, hPad = 9, vPad = 9
        ) { if (index > 0) move(s, -1) }, lpWrap(start = 6))
        rowB.addView(pill(
            "▼",
            if (index < settings.size - 1) pal.surface2 else pal.surface3,
            if (index < settings.size - 1) pal.text else pal.dim,
            size = 12f, hPad = 9, vPad = 9
        ) { if (index < settings.size - 1) move(s, 1) }, lpWrap(start = 6))
        c.addView(rowB)
        return c
    }

    private fun setEnabled(s: BusSetting, v: Boolean) {
        val list = prefs.loadSettings()
        val i = list.indexOfFirst { it.id == s.id }
        if (i >= 0) {
            list[i] = list[i].copy(enabled = v)
            prefs.saveSettings(list)
        }
        reload()
    }

    private fun togglePin(s: BusSetting) {
        val list = prefs.loadSettings()
        val i = list.indexOfFirst { it.id == s.id }
        if (i >= 0) {
            list[i] = list[i].copy(pinned = !list[i].pinned)
            prefs.saveSettings(list)
        }
        reload()
    }

    private fun toggleRestToday(s: BusSetting) {
        val today = ScheduleLogic.dateKey(Calendar.getInstance())
        val st = prefs.stateOf(s.id)
        if (ScheduleLogic.isRestingToday(st, today)) {
            ScheduleLogic.clearToday(st, today)
            Toast.makeText(this, "${s.routeNm}번 오늘 알림을 다시 켰어요", Toast.LENGTH_SHORT).show()
        } else {
            ScheduleLogic.setSkipToday(st, today, true)
            Toast.makeText(this, "${s.routeNm}번은 내일 다시 켜져요", Toast.LENGTH_SHORT).show()
        }
        prefs.putState(s.id, st)
        reload()
    }

    private fun duplicate(s: BusSetting) {
        val list = prefs.loadSettings()
        val i = list.indexOfFirst { it.id == s.id }
        val copy = s.copy(id = BusSetting.newId(), pinned = false)
        if (i >= 0) list.add(i + 1, copy) else list.add(copy)
        prefs.saveSettings(list)
        Toast.makeText(this, "${s.routeNm}번 설정을 복제했어요", Toast.LENGTH_SHORT).show()
        reload()
    }

    private fun move(s: BusSetting, dir: Int) {
        val list = prefs.loadSettings()
        val i = list.indexOfFirst { it.id == s.id }
        val j = i + dir
        if (i < 0 || j < 0 || j >= list.size) return
        val tmp = list[i]
        list[i] = list[j]
        list[j] = tmp
        prefs.saveSettings(list)
        reload()
    }

    private fun confirmDelete(s: BusSetting) {
        MaterialAlertDialogBuilder(this)
            .setTitle("정류장 삭제")
            .setMessage("${s.routeNm}번 · ${s.stationName} 설정을 지울까요?")
            .setPositiveButton("삭제") { _, _ ->
                val list = prefs.loadSettings()
                list.removeAll { it.id == s.id }
                prefs.saveSettings(list)
                prefs.putOneOffs(prefs.oneOffs().filter { it.settingId != s.id })
                reload()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun showOneOffDialog(s: BusSetting) {
        val labels = OneOffLogic.CHOICES.map { "${it}분 전에 알림" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("🔔 지금 1회 알림")
            .setMessage("${s.routeNm}번 버스가 고른 시간 안에 오면 한 번만 알려드려요. (${OneOffLogic.TTL_MS / 60000}분 동안 유효)")
            .setItems(labels) { _, which ->
                val th = OneOffLogic.CHOICES[which]
                prefs.addOneOff(OneOffLogic.create(s.id, th, System.currentTimeMillis()))
                AlertWorker.runNow(this)
                Toast.makeText(this, "${s.routeNm}번 ${th}분 전에 한 번 알려드릴게요", Toast.LENGTH_SHORT).show()
                renderSettingsList()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun openEditor(id: String?) {
        startActivity(Intent(this, EditActivity::class.java).apply { putExtra("id", id ?: "") })
    }

    // ───────── 도착 정보 ─────────

    private fun showPlaceholder() {
        heroStation.text = "📍 아직 등록한 정류장이 없어요"
        heroRoute.text = "버스에타"
        heroBadge.visibility = View.GONE
        heroDirection.text = ""
        heroBig.text = "—"
        heroUnit.text = ""
        heroUrgency.visibility = View.GONE
        heroSeat.visibility = View.GONE
        heroSeatHint.visibility = View.GONE
        heroSub.text = "아래 '정류장 추가'로 노선과 정류장을 골라 주세요"
        heroMeta.text = ""
        heroAsOf.text = ""
        heroRefresh.text = "↻ 새로고침"
        banner.visibility = View.GONE
        nextWrap.visibility = View.GONE
        errorCard.visibility = View.GONE
        applyHeroBackground("")
    }

    /** 도착판 배경에 노선색 반투명 버스 실루엣을 깐다 */
    private fun applyHeroBackground(routeTypeCd: String) {
        val wm = RouteVisuals.watermark(routeTypeCd)
        val base = gradient(
            pal.heroFrom, pal.heroTo, 28f, GradientDrawable.Orientation.TL_BR,
            strokeColor = argb(0.34f, wm.color)
        )
        hero.background = arrivalCardBackground(
            base, routeTypeCd, 28f,
            washAlpha = 0.12f, markAlpha = 0.18f,
            markWidthDp = 132, markHeightDp = 80, insetEndDp = 8, insetBottomDp = 2
        )
    }

    /** 다다음 버스 카드 배경에 같은 노선색 반투명 버스 실루엣을 깐다 */
    private fun applyNextBackground(routeTypeCd: String) {
        val wm = RouteVisuals.watermark(routeTypeCd)
        val base = rounded(pal.surface, 22f, argb(if (pal.isDark) 0.34f else 0.26f, wm.color))
        nextBody.background = arrivalCardBackground(
            base, routeTypeCd, 22f,
            washAlpha = if (pal.isDark) 0.10f else 0.06f,
            markAlpha = if (pal.isDark) 0.16f else 0.10f,
            markWidthDp = 104, markHeightDp = 62, insetEndDp = 10, insetBottomDp = 4
        )
    }

    private fun refreshArrival(manual: Boolean) {
        val s = heroSetting
        if (s == null || s.stationId.isEmpty()) {
            swipe.isRefreshing = false
            showPlaceholder()
            return
        }
        val radius = prefs.autoDisableRadiusM
        val d = distTo(s)
        if (radius > 0 && d != null && d > radius) {
            arrival = null
            loadingId = null
            swipe.isRefreshing = false
            errorCard.visibility = View.GONE
            renderFar(s, d, radius)
            prefs.setWidgetSnapshot(WidgetSnapshot.fromArrival(s, null, System.currentTimeMillis(), "정류장 반경 밖에 있어요"))
            WidgetUpdater.updateAllWidgets(applicationContext)
            return
        }
        if (loadingId == s.id && !manual) return
        loadingId = s.id
        errorCard.visibility = View.GONE
        heroRefresh.text = "↻ 갱신 중"
        if (arrival == null) renderLoading()
        updateAsOf()

        val stationId = s.stationId
        val routeId = s.routeId
        val setting = s
        io.execute {
            val result: Result<List<Arrival>> = runCatching { Gbis.arrivals(stationId) }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                if (loadingId != setting.id) {
                    swipe.isRefreshing = false
                    return@post
                }
                loadingId = null
                swipe.isRefreshing = false
                heroRefresh.text = "↻ 새로고침"
                nextRefreshAt = System.currentTimeMillis() + prefs.refreshSec * 1000L
                val cur = heroSetting
                if (cur == null || cur.id != setting.id) return@post

                result.onSuccess { list ->
                    errorCard.visibility = View.GONE
                    arrival = list.firstOrNull { it.routeId == routeId }
                    asOfText = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date())
                    renderArrival()
                    updateBanner()
                    handleOneOffs(setting, arrival)
                    prefs.setWidgetSnapshot(
                        WidgetSnapshot.fromArrival(
                            setting, arrival, System.currentTimeMillis(),
                            if (arrival == null) "지금은 이 노선 도착 정보가 없어요" else ""
                        )
                    )
                    WidgetUpdater.updateAllWidgets(applicationContext)
                }.onFailure { e ->
                    val msg = (e as? GbisException)?.message ?: "도착 정보를 불러오지 못했어요"
                    showError(msg)
                    if (arrival == null) {
                        heroStation.text = "📍 ${setting.stationName}"
                        heroRoute.text = "${setting.routeNm}번"
                        heroBig.text = "—"
                        heroUnit.text = ""
                        heroUrgency.visibility = View.GONE
                        heroSeat.visibility = View.GONE
                        heroSeatHint.visibility = View.GONE
                        heroSub.text = "도착 정보를 불러오지 못했어요"
                        heroMeta.text = "인터넷 연결을 확인하고 다시 시도해 주세요"
                        nextWrap.visibility = View.GONE
                        applyHeroBackground(setting.routeTypeCd)
                    }
                }
            }
        }
    }

    private fun renderLoading() {
        val s = heroSetting ?: return
        applyHeroBackground(s.routeTypeCd)
        heroStation.text = "📍 ${s.stationName}"
        heroRoute.text = "${s.routeNm}번"
        val cat = RouteTypes.label(s.routeTypeCd)
        if (cat != null) {
            heroBadge.visibility = View.VISIBLE
            heroBadge.text = cat
        } else heroBadge.visibility = View.GONE
        heroDirection.text = if (s.directionLabel.isNotEmpty()) "  ${s.directionLabel}" else ""
        heroBig.text = "…"
        heroUnit.text = ""
        heroUrgency.visibility = View.GONE
        heroSeat.visibility = View.GONE
        heroSeatHint.visibility = View.GONE
        heroSub.text = "도착 정보를 불러오는 중…"
        heroMeta.text = ""
        nextWrap.visibility = View.GONE
    }

    private fun showError(msg: String) {
        errorText.text = "⚠ $msg"
        errorCard.visibility = View.VISIBLE
    }

    private fun updateAsOf() {
        if (heroSetting == null) return
        heroAsOf.text = when {
            loadingId != null -> "경기버스정보 · 불러오는 중…"
            asOfText.isEmpty() -> "경기버스정보 실시간"
            else -> {
                val sec = Math.ceil((nextRefreshAt - System.currentTimeMillis()) / 1000.0).toInt().coerceAtLeast(0)
                "경기버스정보 · $asOfText 기준 · ${sec}초 후 갱신"
            }
        }
    }

    private fun handleOneOffs(s: BusSetting, a: Arrival?) {
        if (a == null) return
        val nowMs = System.currentTimeMillis()
        val active = prefs.oneOffs().filter { OneOffLogic.isActive(it, nowMs) }
        val hit = active.filter { it.settingId == s.id }
            .filter { OneOffLogic.shouldFire(it, a.predictTime1, nowMs) }
            .minByOrNull { it.thresholdMin } ?: return
        Notify.alert(this, prefs, s, a, hit.thresholdMin, oneOff = true)
        prefs.putOneOffs(active.filter { it.id != hit.id })
        renderSettingsList()
    }

    private fun renderArrival() {
        val s = heroSetting ?: return
        val a = arrival
        val routeType = a?.routeTypeCd?.ifEmpty { null } ?: s.routeTypeCd
        applyHeroBackground(routeType)
        applyNextBackground(routeType)
        heroStation.text = "📍 ${s.stationName}"
        heroRoute.text = "${s.routeNm}번"
        val cat = RouteTypes.label(routeType)
        if (cat != null) {
            heroBadge.visibility = View.VISIBLE
            heroBadge.text = cat
        } else heroBadge.visibility = View.GONE
        heroDirection.text = if (s.directionLabel.isNotEmpty()) "  ${s.directionLabel}" else ""
        updateAsOf()

        if (a == null) {
            heroBig.text = "—"
            heroUnit.text = ""
            heroUrgency.visibility = View.GONE
            heroSeat.visibility = View.GONE
            heroSeatHint.visibility = View.GONE
            heroSub.text = "지금은 이 노선 도착 정보가 없어요"
            heroMeta.text = "운행 시간이 아닐 수 있어요"
            nextWrap.visibility = View.GONE
            return
        }
        val t = a.predictTime1
        heroBig.text = EtaLogic.bigText(t)
        heroUnit.text = EtaLogic.unitText(t)

        val u = EtaLogic.urgency(t)
        heroUrgency.visibility = View.VISIBLE
        heroUrgency.text = EtaLogic.urgencyLabel(t)
        val (ubg, ufg) = when (u) {
            Urgency.SOON -> 0xFFEF4444.toInt() to 0xFFFFFFFF.toInt()
            Urgency.NEAR -> 0xFFFBBF24.toInt() to 0xFF201500.toInt()
            Urgency.RELAXED -> 0xFF2DD4BF.toInt() to 0xFF04211F.toInt()
            Urgency.UNKNOWN -> pal.heroGlass to 0xFFFFFFFF.toInt()
        }
        heroUrgency.background = rounded(ubg, 999f)
        heroUrgency.setTextColor(ufg)

        // 빈좌석 수: 도착 시간 옆의 큰 배지로 강조 (0석 만석은 강한 경고색)
        val seat = a.remainSeat1
        val seatUrgency = SeatLogic.urgency(seat)
        heroSeat.visibility = View.VISIBLE
        styleSeatBadge(heroSeat, seat, onHero = true)
        heroSeat.setTextSize(
            android.util.TypedValue.COMPLEX_UNIT_SP,
            if (seatUrgency == SeatUrgency.UNKNOWN) 13.5f else 18f
        )
        val seatHint = SeatLogic.hint(seat)
        if (seatHint != null) {
            heroSeatHint.visibility = View.VISIBLE
            heroSeatHint.text = seatHint
            heroSeatHint.setTextColor(when (seatUrgency) {
                SeatUrgency.FULL -> 0xFFFECACA.toInt()
                SeatUrgency.LOW -> 0xFFFDE68A.toInt()
                else -> pal.heroText
            })
        } else {
            heroSeatHint.visibility = View.GONE
        }

        val nowCal = Calendar.getInstance()
        val etaClock = EtaLogic.etaClock(nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE), t)
        heroSub.text = listOfNotNull(
            EtaLogic.stopsLabel(a.locationNo1),
            a.stationNm1.ifEmpty { null },
            if (t > 0) "예상 도착 $etaClock" else "지금 도착 예정"
        ).joinToString(" · ").ifEmpty { "위치 정보 없음" }
        heroMeta.text = listOfNotNull(
            if (a.endBus1) "막차" else null,
            if (a.firstTime.isNotEmpty() && a.lastTime.isNotEmpty()) "첫차 ${a.firstTime} · 막차 ${a.lastTime}" else null
        ).joinToString(" · ")

        if (a.predictTime2 > 0) {
            nextWrap.visibility = View.VISIBLE
            nextBody.removeAllViews()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(tv("${a.predictTime2}분 후", 20f, pal.text, true, tnum = true))
            left.addView(tv(listOfNotNull(
                EtaLogic.stopsLabel(a.locationNo2),
                a.stationNm2.ifEmpty { null }
            ).joinToString(" · ").ifEmpty { "위치 정보 없음" }, 12.5f, pal.dim).apply { setPadding(0, dp(3), 0, 0) })
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            })
            // 다다음 버스도 차량번호 없이 빈좌석 수를 같은 색 배지로 크게 보여 준다
            row.addView(seatChip(a.remainSeat2, size = 15f, hPad = 13, vPad = 9))
            nextBody.addView(row)
        } else {
            nextWrap.visibility = View.GONE
        }
    }

    private fun updateBanner() {
        val s = heroSetting
        val t = arrival?.predictTime1 ?: -1
        val radius = prefs.autoDisableRadiusM
        val far = s != null && radius > 0 && (distTo(s) ?: 0.0) > radius
        val hit = if (prefs.enabled && t >= 0 && s != null && !far) EtaLogic.nextThresholdHit(s.alertMins, t) else null
        if (hit != null) {
            banner.text = "⏰ ${hit}분 전이에요 — 나갈 준비하세요"
            banner.visibility = View.VISIBLE
        } else {
            banner.visibility = View.GONE
        }
    }

    /** 정류장 반경 밖에 있을 때: 도착 정보 대신 위치 안내 */
    private fun renderFar(s: BusSetting, dist: Double, radius: Int) {
        applyHeroBackground(s.routeTypeCd)
        heroStation.text = "📍 ${s.stationName}"
        heroRoute.text = "${s.routeNm}번"
        val cat = RouteTypes.label(s.routeTypeCd)
        if (cat != null) {
            heroBadge.visibility = View.VISIBLE
            heroBadge.text = cat
        } else heroBadge.visibility = View.GONE
        heroDirection.text = if (s.directionLabel.isNotEmpty()) "  ${s.directionLabel}" else ""
        heroBig.text = "—"
        heroUnit.text = ""
        heroUrgency.visibility = View.GONE
        heroSeat.visibility = View.GONE
        heroSeatHint.visibility = View.GONE
        heroSub.text = "지금 정류장에서 ${fmtDist(dist)} 떨어져 있어요"
        heroMeta.text = "정류장 반경 ${fmtKm(radius)} 안에 들어오면 도착 정보를 보여드려요"
        heroAsOf.text = "위치 기준 · " + SimpleDateFormat("HH:mm", Locale.KOREA).format(Date())
        heroRefresh.text = "↻ 새로고침"
        banner.visibility = View.GONE
        nextWrap.visibility = View.GONE
    }

    companion object {
        private const val REQ_PERM = 1
        private const val REQ_BG_LOC = 2
    }
}
