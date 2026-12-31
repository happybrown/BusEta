package com.happybrown.busarrival

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * BusEta 메인 화면: 하단 3탭(모니터링 · 정류장 · 설정)을 담는 한 Activity.
 * - 모니터링: 지금 타야 할 버스 도착판 (히어로 카드 + 다다음 버스 + 빠른 동작)
 * - 정류장: StopsPanel (등록한 정류장·운행 시간 관리)
 * - 설정: SettingsPanel (테마·새로고침·반경·알림·권한·백업)
 */
class MainActivity : StyledActivity() {

    private lateinit var prefs: Prefs
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    // ── 탭 ──
    private lateinit var pages: List<View>
    private lateinit var tabItems: MutableList<LinearLayout>
    private lateinit var tabIcons: MutableList<ImageView>
    private lateinit var tabLabels: MutableList<TextView>
    private var currentTab = TAB_MONITOR
    private var resumed = false
    private lateinit var stopsPanel: StopsPanel
    private lateinit var settingsPanel: SettingsPanel

    // ── 인앱 업데이트 ──
    /** 이번 화면 세션에서 조용한 업데이트 확인을 이미 했는지 (쿨다운은 UpdateCheck 가 따로 지킨다) */
    private var updateCheckedThisSession = false
    private var activeUpdateDialog: UpdateDialog? = null

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        settingsPanel.onExportResult(uri)
    }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) settingsPanel.importFrom(uri)
    }

    // ── 모니터링 탭 ──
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
    private lateinit var emptyMonitor: LinearLayout
    private lateinit var quickCard: LinearLayout
    private lateinit var quickTarget: TextView
    private lateinit var quickRow: LinearLayout
    private lateinit var alertSwitchHost: LinearLayout
    private lateinit var countPill: TextView
    private lateinit var subtitle: TextView

    private var settings: MutableList<BusSetting> = ArrayList()
    private var heroSetting: BusSetting? = null
    private var arrival: Arrival? = null
    private var asOfText: String = ""
    private var myLoc: Pair<Double, Double>? = null
    /** myLoc 의 측위 시각(ms). 이 시각이 5분보다 오래되면 자동 반경 판정을 건너뛴다 */
    private var myLocTime: Long = 0L
    private var loadingId: String? = null
    private val requestGuard = RequestGuard()
    private var loadingSeq: Long = 0L
    private var manualQueued = false
    private var nextRefreshAt = 0L
    private var lastCaptureAt = 0L
    /** 반경 밖 안내를 표시 중인지 — updateAsOf 가 그 문구를 덮어쓰지 않게 한다 */
    private var farMode = false
    /** 수동 새로고침이 반경 밖에서 성공했을 때 보여 줄 작은 안내 */
    private var farHint = ""
    /** 반경 밖 스냅샷을 이미 쓴 설정 id (상태 전환 시에만 쓴다) */
    private var farSnapshotKey: String? = null
    /** 알림 탭으로 임시로 히어로에 고정할 설정 id */
    private var heroOverrideId: String? = null
    /** 시간대·날짜 전환 확인을 마친 마지막 분(now / 60000). 매초 상태 JSON 을 다시 읽지 않게 한다 */
    private var lastWindowCheckMinute = -1L

    private val ticker = object : Runnable {
        override fun run() {
            if (!resumed || currentTab != TAB_MONITOR) return
            updateAsOf()
            val now = System.currentTimeMillis()
            // 분이 바뀔 때만 시간대·날짜 전환을 확인한다 (자정·시간대 경계를 넘으면 자동 전환)
            val minuteKey = now / 60000L
            if (minuteKey != lastWindowCheckMinute) {
                lastWindowCheckMinute = minuteKey
                checkTimeWindowSwitch()
            }
            val s = heroSetting
            if (s != null && loadingSeq == 0L && nextRefreshAt > 0 && now >= nextRefreshAt) {
                // 위치 갱신은 자동 반경 끄기를 쓸 때만, 3분에 한 번만 한다 (매초·매분 requestSingleUpdate 하지 않는다)
                // v0.11.0: 반경 자동 끄기가 꺼져 있으면 도착 갱신에 위치가 필요 없어 요청 자체를 하지 않는다
                if (prefs.autoDisableRadiusM > 0 && now - lastCaptureAt >= LOC_CAPTURE_INTERVAL_MS) captureLocation()
                refreshArrival(false)
            }
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        // 캐시에 남은 지난 업데이트 파일 정리 (지금 버전 이하이면 삭제, 더 새 버전이면 유지)
        UpdateDownload.clean(this, UpdateCheck.installedVersion(this))
        heroOverrideId = intent?.getStringExtra("settingId")?.takeIf { it.isNotEmpty() }
        AlertWorker.ensurePeriodic(this)
        Notify.ensureChannels(this)
        currentTab = savedInstanceState?.getInt(KEY_TAB, TAB_MONITOR)?.coerceIn(0, TAB_COUNT - 1) ?: TAB_MONITOR
        // 홈 화면 위젯(핵심·상세)을 눌러 열면 어느 탭에 있었든 모니터링 탭으로 연다
        if (intent?.getBooleanExtra(EXTRA_FROM_WIDGET, false) == true) currentTab = TAB_MONITOR

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
        }
        val host = FrameLayout(this)
        root.addView(host, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        buildMonitorPage()

        stopsPanel = StopsPanel(this, prefs)
        settingsPanel = SettingsPanel(
            this, prefs,
            launchExport = {
                val stamp = SimpleDateFormat("yyyyMMdd", Locale.KOREA).format(Date())
                try {
                    exportLauncher.launch("buseta-backup-$stamp.json")
                } catch (e: Exception) {
                    settingsPanel.showStatus("⚠ 파일 저장 화면을 열지 못했어요")
                }
            },
            launchImport = {
                try {
                    importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                } catch (e: Exception) {
                    settingsPanel.showStatus("⚠ 파일 선택 화면을 열지 못했어요")
                }
            }
        )
        val stopsPage = stopsPanel.build()
        val settingsPage = settingsPanel.build()

        pages = listOf(swipe, stopsPage, settingsPage)
        for (p in pages) host.addView(p, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        root.addView(buildBottomNav(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)

        // 저장된 탭(테마 변경으로 다시 만들어진 경우)을 복원한다. 알림·위젯으로 다시 열면 기본은 모니터링.
        showTab(currentTab, fromUser = false)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERM)
        }
    }

    // ───────────────────────── 하단 탭 바 ─────────────────────────

    private fun buildBottomNav(): View {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            elevation = dp(12).toFloat()
        }
        // 상단 얇은 구분선으로 본문과 탭 바 경계를 또렷하게 나눈다
        outer.addView(View(this).apply { setBackgroundColor(pal.border) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))

        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
        }
        // 제스처·3버튼 내비게이션 바 위에 서도록 아래쪽 inset 을 더한다
        applyBottomInsetPadding(wrap, 16, 8, 16, 8)
        outer.addView(wrap, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(pal.surface, 26f, pal.border)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val tabs = listOf(
            Triple("모니터링", R.drawable.ic_tab_monitor, TAB_MONITOR),
            Triple("정류장", R.drawable.ic_tab_stops, TAB_STOPS),
            Triple("설정", R.drawable.ic_tab_settings, TAB_SETTINGS)
        )
        tabItems = ArrayList()
        tabIcons = ArrayList()
        tabLabels = ArrayList()
        for ((label, icon, index) in tabs) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener { showTab(index, fromUser = true) }
            }
            val iv = ImageView(this).apply {
                setImageResource(icon)
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val lbl = tv(label, 11.5f, pal.dim, true).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            item.addView(iv)
            item.addView(lbl, lpWrap(top = 3))
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            if (index > 0) lp.marginStart = dp(4)
            bar.addView(item, lp)
            tabItems.add(item)
            tabIcons.add(iv)
            tabLabels.add(lbl)
        }
        wrap.addView(bar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return outer
    }

    private fun styleTabs() {
        for (i in tabItems.indices) {
            val on = i == currentTab
            val fg = if (on) pal.primary else pal.dim
            tabIcons[i].setColorFilter(fg)
            tabLabels[i].setTextColor(fg)
            tabLabels[i].typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            tabItems[i].background = ripple(rounded(if (on) pal.primarySoft else Color.TRANSPARENT, 20f))
            tabItems[i].isSelected = on
        }
    }

    /** 탭을 바꾼다. 데이터는 탭마다 보존되고, 바뀐 게 있을 때만 다시 그린다. */
    private fun showTab(index: Int, fromUser: Boolean) {
        val changed = index != currentTab
        currentTab = index
        for (i in pages.indices) pages[i].visibility = if (i == index) View.VISIBLE else View.GONE
        styleTabs()
        stopTicker()
        if (index == TAB_MONITOR) {
            applyRefreshSubtitle()
            if (::quickCard.isInitialized) {
                renderQuickActions()
                updateBanner()
            }
            updateAsOf()
            if (resumed) {
                // 모니터링 탭으로 돌아오면 다음 틱에서 바로 시간대 전환을 점검한다
                lastWindowCheckMinute = -1L
                ui.post(ticker)
            }
        }
        if (changed || !fromUser) {
            when (index) {
                TAB_STOPS -> if (changed) stopsPanel.refresh()
                TAB_SETTINGS -> if (changed) settingsPanel.refresh()
            }
        }
    }

    private fun stopTicker() {
        ui.removeCallbacks(ticker)
    }

    // ───────────────────────── 모니터링 탭 화면 ─────────────────────────

    private fun buildMonitorPage() {
        swipe = SwipeRefreshLayout(this).apply {
            setBackgroundColor(pal.bg)
            setColorSchemeColors(pal.primary, pal.amber, pal.teal)
            setProgressBackgroundColorSchemeColor(pal.surface)
            setOnRefreshListener { refreshArrival(true) }
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // 위쪽·좌우만 시스템 바 여백을 더한다 (아래는 하단 탭 바가 따로 받는다)
        applyTopInsetPadding(root, 16, 8, 16, 24)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(pal.bg)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root)
        }
        swipe.addView(scroll)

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
        countPill = pill("＋ 정류장", pal.surface2, pal.text, size = 13f, hPad = 12, vPad = 9) {
            showTab(TAB_STOPS, fromUser = true)
        }
        header.addView(countPill)
        root.addView(header)

        // ── 권한 배너 자리 (조치가 필요할 때만 보인다) ──
        permWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(permWrap)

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
        heroStation = tv("📍 정류장", 13.5f, pal.heroSub, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        heroTop.addView(heroStation, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heroTop.addView(pill("🗺 노선도", pal.heroGlass, pal.heroText, size = 11.5f, hPad = 10, vPad = 6) {
            openRouteMap(heroSetting)
        }, lpWrap(end = 6))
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

        // ── 빈 상태: 정류장 탭으로 안내 ──
        emptyMonitor = card(radiusDp = 24f).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(26), dp(20), dp(26))
            visibility = View.GONE
        }
        emptyMonitor.addView(tv("🚌", 42f, pal.text))
        emptyMonitor.addView(tv("아직 등록한 정류장이 없어요", 16f, pal.text, true).apply {
            setPadding(0, dp(10), 0, 0)
        })
        emptyMonitor.addView(tv("정류장 탭에서 노선 번호로 검색해 출퇴근 정류장을 추가해 보세요.", 13f, pal.dim).apply {
            setPadding(0, dp(6), 0, 0)
            gravity = Gravity.CENTER
        })
        emptyMonitor.addView(primaryPill("정류장 추가하러 가기") { showTab(TAB_STOPS, fromUser = true) }, lpMatch(top = 14))
        root.addView(emptyMonitor, lpMatch(top = 2))

        // ── 빠른 동작: 지금 보는 버스의 1회 알림 · 오늘만 건너뛰기 · 알림 ON/OFF ──
        quickCard = card(radiusDp = 24f)
        quickCard.addView(tv("빠른 동작", 16f, pal.text, true))
        quickTarget = tv("", 13f, pal.primarySoftText, true).apply { setPadding(0, dp(4), 0, dp(10)) }
        quickCard.addView(quickTarget)
        quickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quickCard.addView(quickRow)
        quickCard.addView(hDivider())
        alertSwitchHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        quickCard.addView(alertSwitchHost)
        root.addView(quickCard, lpMatch(top = 16))

        root.addView(tv("경기버스정보 실시간 도착 정보 기준 · 버스에타", 11f, pal.dim).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        })
    }

    private fun renderQuickActions() {
        val s = heroSetting
        quickRow.removeAllViews()
        alertSwitchHost.removeAllViews()
        alertSwitchHost.addView(switchRow("알림 받기", "끄면 도착 알림을 보내지 않아요", prefs.enabled) {
            prefs.enabled = it
            updateBanner()
            AlertWorker.armNextWindow(applicationContext)
            GeofenceManager.sync(applicationContext)
        })
        if (s == null) {
            quickCard.visibility = View.GONE
            return
        }
        quickCard.visibility = View.VISIBLE
        quickTarget.text = "지금 보는 버스 · ${s.routeNm}번 · ${s.stationName}"
        val today = ScheduleLogic.dateKey(Calendar.getInstance())
        val resting = ScheduleLogic.isRestingToday(prefs.stateOf(s.id), today)
        quickRow.addView(pill("🔔 지금 1회 알림", pal.primarySoft, pal.primarySoftText, size = 13f, hPad = 10, vPad = 10) {
            showOneOffDialog(s)
        }, lpWeight(1f))
        quickRow.addView(pill(
            if (resting) "↺ 오늘 다시 켜기" else "⏭ 오늘만 건너뛰기",
            if (resting) pal.amberSoft else pal.surface2,
            if (resting) pal.amberSoftText else pal.text,
            size = 13f, hPad = 10, vPad = 10
        ) { toggleRestToday(s) }, lpWeight(1f, start = 8))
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
                renderQuickActions()
                stopsPanel.refresh(force = true)
            }
            .setNegativeButton("취소", null)
            .show()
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
        renderQuickActions()
        updateBanner()
        stopsPanel.refresh(force = true)
        AlertWorker.armNextWindow(applicationContext)
        // 오늘 쉼(restingIds)이 바뀌면 그 정류장의 지오펜스를 즉시 빼거나 다시 올린다
        GeofenceManager.sync(applicationContext)
    }

    // ───────────────────────── 생명주기 ─────────────────────────

    override fun onResume() {
        super.onResume()
        resumed = true
        renderPermissions()
        captureLocation()
        // 앱을 열 때마다 지금 설정 기준으로 지오펜스를 다시 맞춘다 (설정 변경·권한 부여를 반영)
        GeofenceManager.sync(applicationContext)
        reload(refetch = true)
        applyRefreshSubtitle()
        if (currentTab == TAB_STOPS) stopsPanel.refresh()
        if (currentTab == TAB_SETTINGS) settingsPanel.refresh()
        nextRefreshAt = System.currentTimeMillis() + prefs.refreshSec * 1000L
        stopTicker()
        if (currentTab == TAB_MONITOR) ui.post(ticker)
        // 설치 허용 설정에서 돌아오면 업데이트 설치를 이어 간다
        activeUpdateDialog?.onResume()
        maybeCheckUpdateSilently()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 알림을 누르면 그 알림의 정류장을 잠시 히어로로 고정하고 모니터링 탭으로
        intent.getStringExtra("settingId")?.takeIf { it.isNotEmpty() }?.let { heroOverrideId = it }
        showTab(TAB_MONITOR, fromUser = false)
        reload(refetch = true)
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        stopTicker()
        // 알림으로 연 정류장 고정은 이번 화면 표시 동안만 유지한다
        heroOverrideId = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, currentTab)
    }

    override fun onDestroy() {
        super.onDestroy()
        activeUpdateDialog?.dismiss()
        activeUpdateDialog = null
        ui.removeCallbacks(ticker)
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
                // 권한이 바뀌었으니 지오펜스를 강제로 다시 맞춘다
                GeofenceManager.sync(applicationContext, force = true)
            }
            renderPermissions()
            if (::settingsPanel.isInitialized) settingsPanel.refresh()
        }
    }

    // ───────────────────────── 권한 ─────────────────────────

    private fun renderPermissions() {
        permWrap.removeAllViews()
        val cards = ArrayList<View>()

        val notifRuntime = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 33 && !notifRuntime) {
            cards.add(permBanner("🔔", "알림 권한이 꺼져 있어요", "권한 허용") { requestNotifPermission() })
        } else if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            cards.add(permBanner("🔕", "앱 알림이 꺼져 있어요", "설정 열기") { openNotificationSettings() })
        }

        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        // '대략적 위치'만 허용해도 위치 기능(반경 판정·주변 정류장)은 동작하므로 배너를 띄우지 않는다
        if (!fine && !coarse) {
            cards.add(permBanner("📍", "위치 권한이 꺼져 있어요", "권한 허용") { requestLocationPermission() })
        }

        if (cards.isEmpty()) {
            permWrap.visibility = View.GONE
            return
        }
        permWrap.visibility = View.VISIBLE
        for (v in cards) permWrap.addView(v, lpMatch(top = 10))
    }

    private fun permBanner(icon: String, title: String, action: String, onClick: () -> Unit): View {
        val c = card(radiusDp = 18f, fill = pal.amberSoft, stroke = argb(0.35f, pal.amber), elev = 0)
        c.setPadding(dp(14), dp(10), dp(12), dp(10))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(tv(icon, 16f, pal.amberSoftText))
        row.addView(tv(title, 13.5f, pal.amberSoftText, true).apply { setPadding(dp(8), 0, dp(8), 0) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(pill(action, pal.amber, pal.onAmber, size = 12.5f, hPad = 11, vPad = 7, onClick = onClick))
        c.addView(row)
        return c
    }

    fun requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERM)
        }
    }

    fun requestLocationPermission() {
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            REQ_PERM
        )
    }

    fun openNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        } catch (e: Exception) {
            openAppDetailsSettings()
        }
    }

    fun openAppDetailsSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) { }
    }

    /** 앱을 열었을 때 위치를 한 번 받아 저장해 둔다 (백그라운드 알림이 거리를 재는 데 쓴다) */
    private fun captureLocation() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return
        lastCaptureAt = System.currentTimeMillis()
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
            // 마지막으로 알려진 위치는 5분 이내로 신선할 때만 채택한다.
            // 더 오래된 위치로는 myLoc / 자동 반경 판정을 덮지 않는다.
            val now = System.currentTimeMillis()
            if (best != null && now - best.time <= Loc.FRESH_MS) saveLocation(best, false)
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    // 콜백으로 온 위치도 오래된 값이면 버리고
                    if (System.currentTimeMillis() - location.time <= Loc.FRESH_MS) {
                        saveLocation(location, true)
                    }
                }
            }
            // v0.11.0: 반경 판정·가까운 정류장 고르기에는 네트워크 위치(수백 m)로 충분하다.
            // GPS 단발 요청은 칩을 깨우느라 배터리를 더 쓴다 — 네트워크 위치를 먼저 묻고, 안 되면 GPS 로 넘어간다.
            val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            for (prov in providers) {
                try {
                    lm.requestSingleUpdate(prov, listener, Looper.getMainLooper())
                    break
                } catch (e: Exception) {
                    // 다음 제공자로 넘어간다
                }
            }
        } catch (e: Exception) {
            // 위치 서비스를 못 쓰면 거리 확인은 건너뛴다
        }
    }

    private fun saveLocation(l: Location, notify: Boolean) {
        // v0.11.0: 세 번의 apply 를 한 번의 edit 로 묶어 저장한다
        prefs.saveLocation(l.latitude, l.longitude, l.time)
        myLoc = l.latitude to l.longitude
        myLocTime = l.time
        if (notify) ui.post {
            if (!isFinishing) {
                reload(refetch = true)
                stopsPanel.refresh()
            }
        }
    }

    /** 자동 반경 판정에 쓸 수 있는 신선한 위치인지 (5분 이내) */
    private fun hasFreshLoc(): Boolean =
        myLoc != null && myLocTime > 0L && System.currentTimeMillis() - myLocTime <= Loc.FRESH_MS

    /** 현재 위치가 반경 밖이면 그 거리(m), 아니면 null. 오래된 위치면 판정하지 않는다 */
    private fun farDistance(s: BusSetting): Double? {
        if (!hasFreshLoc()) return null
        return LocationGate.farDistance(s, myLoc, prefs.autoDisableRadiusM)
    }

    // ───────────────────────── 탭 간 공용 ─────────────────────────

    fun openEditor(id: String?) {
        startActivity(Intent(this, EditActivity::class.java).apply { putExtra("id", id ?: "") })
    }

    /** 지금 보는 정류장의 실시간 노선도·지도 화면을 연다 */
    fun openRouteMap(s: BusSetting?) {
        if (s == null || s.routeId.isEmpty()) {
            Toast.makeText(this, "노선 정보가 없어 노선도를 열 수 없어요", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(RouteMapActivity.intent(this, s))
    }

    /** 위치 서명: 위치가 바뀔 때만 정류장 목록의 거리 안내를 다시 그리게 한다 */
    fun myLocKey(): String = myLoc?.let { String.format(Locale.US, "%.5f,%.5f", it.first, it.second) } ?: ""

    /** 정류장 탭에서 설정을 바꿨을 때: 도착판을 다시 맞춘다 (같은 정류장이면 새로 받지 않는다) */
    fun onSettingsChanged() {
        reload(refetch = false)
    }

    // ───────────────────────── 인앱 업데이트 ─────────────────────────

    /**
     * 앱을 열 때 한 번, 쿨다운(6시간)이 지났을 때만 조용히 새 버전을 확인한다.
     * 새 버전이 있고 아직 안내하지 않은 버전이면 업데이트 다이얼로그를 띄운다.
     */
    private fun maybeCheckUpdateSilently() {
        if (updateCheckedThisSession || isFinishing) return
        updateCheckedThisSession = true
        UpdateCheck.checkIfDue(UpdateCheck.prefs(this), UpdateCheck.installedVersion(this)) { release ->
            if (isFinishing || isDestroyed) return@checkIfDue
            showUpdateDialog(release)
        }
    }

    /** 업데이트 다이얼로그를 연다 (설정 탭의 '업데이트 확인'과 조용한 확인이 함께 쓴다). */
    fun showUpdateDialog(release: UpdateCheck.Release) {
        if (isFinishing || isDestroyed) return
        if (activeUpdateDialog != null) return
        // 한 버전은 한 번만 조용히 안내한다 (수동 확인은 언제든 다시 열 수 있다)
        UpdateCheck.told(UpdateCheck.prefs(this), release)
        val dlg = UpdateDialog(
            this, release,
            onProgress = { percent -> settingsPanel.onUpdateProgress(percent) },
            onClose = {
                activeUpdateDialog = null
                if (!isFinishing && !isDestroyed && ::settingsPanel.isInitialized) {
                    settingsPanel.onUpdateDialogClosed()
                }
            }
        )
        activeUpdateDialog = dlg
        dlg.show()
    }

    /** 설정 탭에서 새로고침 간격·반경·알림 여부를 바꿨을 때 */
    fun onGlobalSettingsChanged() {
        applyRefreshSubtitle()
        nextRefreshAt = System.currentTimeMillis() + prefs.refreshSec * 1000L
        updateBanner()
        if (::stopsPanel.isInitialized) stopsPanel.refresh()
        // 알림 켜기/끄기·공휴일 설정이 바뀌면 다음 시간대 예약도 다시 잡는다
        AlertWorker.armNextWindow(applicationContext)
        GeofenceManager.sync(applicationContext)
    }

    private fun applyRefreshSubtitle() {
        if (::subtitle.isInitialized) {
            subtitle.text = "${prefs.refreshSec}초마다 자동 갱신 · 경기버스정보 실시간"
        }
    }

    /** 지금 위치에서 그 설정의 정류장까지 거리(m). 위치나 좌표를 모르면 null */
    fun distTo(s: BusSetting): Double? {
        val loc = myLoc ?: return null
        if (s.stationLat == 0.0 || s.stationLng == 0.0) return null
        return Loc.distanceMeters(loc.first, loc.second, s.stationLat, s.stationLng)
    }

    fun fmtDist(m: Double): String =
        if (m < 1000) "${Math.round(m)}m" else String.format(Locale.KOREA, "%.1fkm", m / 1000)

    fun fmtKm(m: Int): String = if (m % 1000 == 0) "${m / 1000}km" else String.format(Locale.KOREA, "%.1fkm", m / 1000.0)

    // ───────────────────────── 도착 정보 ─────────────────────────

    private fun reload(refetch: Boolean = true) {
        if (myLoc == null) {
            myLoc = Loc.last(this, prefs)
            myLocTime = 0L // 저장값으로 되살린 위치는 신선하다고 보지 않는다 (captureLocation 이 신선하면 채운다)
        }
        val prevHero = heroSetting
        settings = prefs.loadSettings()
        // 위젯과 같은 공용 선택 로직: 알림 override → 지금 시간대 활성 → 고정(★) → 가까운 곳 → 첫 켜진 설정
        val ctx = StopSelector.nowContext(Calendar.getInstance(), prefs.skipHolidays)
        val resting = StopSelector.restingIds(settings, ctx.today) { prefs.stateOf(it) }
        heroSetting = StopSelector.pick(
            settings, myLoc, ctx, resting,
            lastHeroId = prefs.lastHeroSettingId,
            overrideId = heroOverrideId
        )
        countPill.text = if (settings.isEmpty()) "＋ 정류장" else "정류장 ${settings.size}개"

        val cur = heroSetting
        if (cur == null) {
            arrival = null
            invalidateInFlight()
            farMode = false
            showEmptyMonitoring()
            renderQuickActions()
            return
        }
        // 알림을 눌러 들어온 임시 고정(override)은 위젯·다음 실행의 기본 정류장을 바꾸지 않는다
        if (heroOverrideId == null && prefs.lastHeroSettingId != cur.id) prefs.lastHeroSettingId = cur.id
        emptyMonitor.visibility = View.GONE
        hero.visibility = View.VISIBLE
        renderQuickActions()

        val same = prevHero != null && prevHero.id == cur.id &&
            prevHero.stationId == cur.stationId && prevHero.routeId == cur.routeId
        if (!same) {
            arrival = null
            asOfText = ""
            farMode = false
            farHint = ""
            farSnapshotKey = null
            invalidateInFlight()
        }
        if (refetch || !same || arrival == null) {
            refreshArrival(false)
        } else {
            renderArrival()
            updateBanner()
        }
    }

    private fun invalidateInFlight() {
        requestGuard.invalidate()
        loadingSeq = 0L
        loadingId = null
        manualQueued = false
    }

    /**
     * 분 티커에서 호출: 날짜·시간대·공휴일·오늘 건너뛰기 변화로 지금 보여야 할 정류장이 달라졌으면
     * 히어로를 전환하고 도착 정보와 위젯을 새로 고친다. 알림을 눌러 들어온 override 중에는 전환하지 않는다.
     */
    private fun checkTimeWindowSwitch() {
        if (heroOverrideId != null) return
        val ctx = StopSelector.nowContext(Calendar.getInstance(), prefs.skipHolidays)
        val resting = StopSelector.restingIds(settings, ctx.today) { prefs.stateOf(it) }
        if (StopSelector.shouldSwitchHero(
                heroSetting?.id, false, settings, myLoc, ctx, resting, prefs.lastHeroSettingId
            )
        ) {
            reload(refetch = true)
        }
    }

    private fun showEmptyMonitoring() {
        hero.visibility = View.GONE
        banner.visibility = View.GONE
        errorCard.visibility = View.GONE
        nextWrap.visibility = View.GONE
        quickCard.visibility = View.GONE
        emptyMonitor.visibility = View.VISIBLE
    }

    private fun showPlaceholder() {
        heroStation.text = "📍 아직 등록한 정류장이 없어요"
        heroRoute.text = "버스에타"
        heroBadge.visibility = View.GONE
        heroDirection.text = ""
        resetHeroBig("—")
        heroUnit.text = ""
        heroUrgency.visibility = View.GONE
        heroSeat.visibility = View.GONE
        heroSeatHint.visibility = View.GONE
        heroSub.text = "정류장 탭에서 노선과 정류장을 골라 주세요"
        heroMeta.text = ""
        heroAsOf.text = ""
        heroRefresh.text = "↻ 새로고침"
        banner.visibility = View.GONE
        nextWrap.visibility = View.GONE
        errorCard.visibility = View.GONE
    }

    /** 히어로 큰 숫자 영역을 기본 크기(74sp)로 되돌린다 (상태 문구 때는 작게 쓴다) */
    private fun resetHeroBig(text: String) {
        heroBig.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 74f)
        heroBig.text = text
    }

    private fun refreshArrival(manual: Boolean) {
        val s = heroSetting
        if (s == null) {
            swipe.isRefreshing = false
            return
        }
        if (s.stationId.isEmpty()) {
            swipe.isRefreshing = false
            nextRefreshAt = System.currentTimeMillis() + prefs.refreshSec * 1000L
            showPlaceholder()
            return
        }
        val radius = prefs.autoDisableRadiusM
        val farD = farDistance(s)
        // 자동 갱신만 반경 밖에서 막는다. 수동 새로고침(당겨서/↻ 버튼)은 항상 GBIS 를 부른다.
        if (!manual && farD != null) {
            arrival = null
            invalidateInFlight()
            swipe.isRefreshing = false
            errorCard.visibility = View.GONE
            farHint = ""
            renderFar(s, farD, radius)
            // 반경 밖 스냅샷은 상태가 바뀔 때(설정 id 가 달라질 때)만 한 번 쓴다
            if (farSnapshotKey != s.id) {
                farSnapshotKey = s.id
                val prev = prefs.widgetSnapshot()
                prefs.setWidgetSnapshot(WidgetSnapshot.fromError(prev, s, System.currentTimeMillis(), "정류장 반경 밖에 있어요"))
                WidgetUpdater.updateAllWidgetsAsync(applicationContext)
            }
            // 반경 밖 분기에서도 다음 자동 갱신 시각을 다시 잡아 1초 무한루프를 막는다
            nextRefreshAt = System.currentTimeMillis() + prefs.refreshSec * 1000L
            updateAsOf()
            return
        }
        farSnapshotKey = null
        if (loadingSeq != 0L) {
            // 진행 중인 요청이 있으면 큐에 쌓지 않는다. 수동이면 끝난 뒤 한 번만 다시 요청한다
            if (manual) {
                manualQueued = true
                swipe.isRefreshing = false
                heroRefresh.text = "↻ 갱신 중"
            }
            return
        }
        manualQueued = false
        val seq = requestGuard.next()
        loadingSeq = seq
        loadingId = s.id
        farHint = if (manual && farD != null) "📍 정류장에서 ${fmtDist(farD)} 떨어져 있어 자동 알림은 쉬어요" else ""
        errorCard.visibility = View.GONE
        heroRefresh.text = "↻ 갱신 중"
        if (arrival == null && !farMode) renderLoading()
        updateAsOf()

        val stationId = s.stationId
        val routeId = s.routeId
        val setting = s
        io.execute {
            // 수동 새로고침은 항상 새로 받고, 자동 갱신은 10초 안의 같은 정류장 응답을 재사용한다
            val result: Result<List<Arrival>> = runCatching { Gbis.arrivals(stationId, fresh = manual) }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                // 가장 최근 요청의 응답만 반영한다 (이전 요청·무효화된 요청은 버림)
                if (!requestGuard.isLatest(seq)) return@post
                loadingSeq = 0L
                loadingId = null
                swipe.isRefreshing = false
                heroRefresh.text = "↻ 새로고침"
                nextRefreshAt = System.currentTimeMillis() + prefs.refreshSec * 1000L
                val cur = heroSetting
                if (cur == null || cur.id != setting.id) {
                    if (manualQueued) {
                        manualQueued = false
                        refreshArrival(true)
                    }
                    return@post
                }
                val now = System.currentTimeMillis()

                result.onSuccess { list ->
                    farMode = false
                    errorCard.visibility = View.GONE
                    arrival = list.firstOrNull { it.routeId == routeId }
                    asOfText = WidgetText.clock(now)
                    renderArrival()
                    updateBanner()
                    handleOneOffs(setting, arrival)
                    val prev = prefs.widgetSnapshot()
                    prefs.setWidgetSnapshot(
                        WidgetSnapshot.fromFetch(
                            prev, setting, arrival, now,
                            if (arrival == null) "지금은 이 노선 도착 정보가 없어요" else ""
                        )
                    )
                    WidgetUpdater.updateAllWidgetsAsync(applicationContext)
                }.onFailure { e ->
                    val msg = (e as? GbisException)?.message ?: "도착 정보를 불러오지 못했어요"
                    farMode = false
                    showError(msg)
                    if (arrival == null) {
                        heroStation.text = "📍 ${setting.stationName}"
                        heroRoute.text = "${setting.routeNm}번"
                        resetHeroBig("—")
                        heroUnit.text = ""
                        heroUrgency.visibility = View.GONE
                        heroSeat.visibility = View.GONE
                        heroSeatHint.visibility = View.GONE
                        heroSub.text = "도착 정보를 불러오지 못했어요"
                        heroMeta.text = "인터넷 연결을 확인하고 다시 시도해 주세요"
                        nextWrap.visibility = View.GONE
                    }
                    // 위젯에도 실패를 기록하되 마지막 정상값과 성공 시각은 유지한다 (W2)
                    val prev = prefs.widgetSnapshot()
                    prefs.setWidgetSnapshot(WidgetSnapshot.fromFetch(prev, setting, null, now, msg))
                    WidgetUpdater.updateAllWidgetsAsync(applicationContext)
                }
                if (manualQueued) {
                    manualQueued = false
                    refreshArrival(true)
                }
            }
        }
    }

    private fun renderLoading() {
        val s = heroSetting ?: return
        farMode = false
        heroStation.text = "📍 ${s.stationName}"
        heroRoute.text = "${s.routeNm}번"
        val cat = RouteTypes.label(s.routeTypeCd)
        if (cat != null) {
            heroBadge.visibility = View.VISIBLE
            heroBadge.text = cat
        } else heroBadge.visibility = View.GONE
        heroDirection.text = if (s.directionLabel.isNotEmpty()) "  ${s.directionLabel}" else ""
        resetHeroBig("…")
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
        if (heroSetting == null || !::heroAsOf.isInitialized) return
        // 반경 밖 안내 중에는 renderFar 가 쓴 "위치 기준 · HH:mm" 을 그대로 둔다 ("0초 후 갱신"으로 덮지 않는다)
        if (farMode) return
        heroAsOf.text = when {
            loadingSeq != 0L -> "경기버스정보 · 불러오는 중…"
            asOfText.isEmpty() -> "경기버스정보 실시간"
            else -> {
                val sec = Math.ceil((nextRefreshAt - System.currentTimeMillis()) / 1000.0).toInt().coerceAtLeast(0)
                "경기버스정보 · $asOfText 기준 · ${sec}초 후 갱신"
            }
        }
    }

    private fun handleOneOffs(s: BusSetting, a: Arrival?) {
        if (a == null) return
        // 전역 '알림 받기'를 끈 상태에서는 앱을 열고 있어도 1회 알림을 울리지 않는다 (AlertWorker 와 같은 기준)
        if (!prefs.enabled) return
        val nowMs = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val nowMinute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        // 알림의 '다음 버스'로 건너뛴 차량이 1순위면 다음 차량으로 판단한다 (AlertWorker 와 같은 기준)
        val eff = AlertActionLogic.effectiveArrival(
            prefs.stateOf(s.id), ScheduleLogic.dateKey(cal), a, nowMinute
        ) ?: return
        val hit = prefs.oneOffs()
            .filter { it.settingId == s.id && OneOffLogic.isActive(it, nowMs) }
            .filter { OneOffLogic.shouldFire(it, eff.predictTime1, nowMs) }
            .minByOrNull { it.thresholdMin } ?: return
        Notify.alert(this, prefs, s, eff, hit.thresholdMin, oneOff = true)
        prefs.updateOneOffs { list -> list.filter { it.id != hit.id } }
        stopsPanel.refresh(force = true)
    }

    private fun renderArrival() {
        val s = heroSetting ?: return
        val a = arrival
        farMode = false
        val routeType = a?.routeTypeCd?.ifEmpty { null } ?: s.routeTypeCd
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
            resetHeroBig("—")
            heroUnit.text = ""
            heroUrgency.visibility = View.GONE
            heroSeat.visibility = View.GONE
            heroSeatHint.visibility = View.GONE
            heroSub.text = "지금은 이 노선 도착 정보가 없어요"
            heroMeta.text = "운행 시간이 아닐 수 있어요"
            nextWrap.visibility = View.GONE
            return
        }

        // flag(PASS/STOP/WAIT) 또는 빈 도착 예정값 → "정보 없음 + 지금 도착 예정" 모순 대신 상태 문구
        val status = EtaLogic.statusFor(a.flag, a.runBusFlag, a.predictTime1)
        if (!status.isRun) {
            heroBig.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 27f)
            heroBig.text = status.headline
            heroUnit.text = ""
            heroUrgency.visibility = View.VISIBLE
            heroUrgency.text = status.badge
            heroUrgency.background = rounded(pal.heroGlass, 999f)
            heroUrgency.setTextColor(pal.heroText)
            heroSeat.visibility = View.GONE
            heroSeatHint.visibility = View.GONE
            heroSub.text = status.hint
            heroMeta.text = listOfNotNull(
                if (a.endBus1) "막차" else null,
                if (a.firstTime.isNotEmpty() && a.lastTime.isNotEmpty()) "첫차 ${a.firstTime} · 막차 ${a.lastTime}" else null
            ).joinToString(" · ")
            nextWrap.visibility = View.GONE
            return
        }

        val t = a.predictTime1
        resetHeroBig(EtaLogic.bigText(t))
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
        val nowMin = nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)
        heroSub.text = listOfNotNull(
            EtaLogic.stopsLabel(a.locationNo1),
            a.stationNm1.ifEmpty { null },
            EtaLogic.etaClockText(t, nowMin)
        ).joinToString(" · ").ifEmpty { "위치 정보 없음" }
        heroMeta.text = listOfNotNull(
            if (a.endBus1) "막차" else null,
            if (a.firstTime.isNotEmpty() && a.lastTime.isNotEmpty()) "첫차 ${a.firstTime} · 막차 ${a.lastTime}" else null
        ).joinToString(" · ")

        if (a.predictTime2 >= 0) {
            nextWrap.visibility = View.VISIBLE
            nextBody.removeAllViews()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(tv(if (a.predictTime2 == 0) "곧 도착" else "${a.predictTime2}분 후", 20f, pal.text, true, tnum = true))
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
        if (!::banner.isInitialized) return
        val s = heroSetting
        val t = arrival?.predictTime1 ?: -1
        val far = s != null && farDistance(s) != null
        val today = ScheduleLogic.dateKey(Calendar.getInstance())
        val holiday = prefs.enabled && prefs.skipHolidays && Holidays.isHoliday(today)
        val resting = s != null && ScheduleLogic.isRestingToday(prefs.stateOf(s.id), today)
        // 공휴일·오늘만 건너뛰기로 쉬는 날에는 '나갈 준비하세요' 배너를 띄우지 않는다
        val hit = if (prefs.enabled && t >= 0 && s != null && !far && !holiday && !resting) {
            EtaLogic.nextThresholdHit(s.alertMins, t)
        } else null
        if (hit != null) {
            banner.text = "⏰ ${hit}분 전이에요 — 나갈 준비하세요"
            banner.visibility = View.VISIBLE
        } else if (farHint.isNotEmpty()) {
            banner.text = farHint
            banner.visibility = View.VISIBLE
        } else if (holiday) {
            banner.text = "🎉 오늘은 공휴일이라 알림을 쉬어요"
            banner.visibility = View.VISIBLE
        } else if (resting) {
            banner.text = "⏸ 오늘은 알림을 쉬어요"
            banner.visibility = View.VISIBLE
        } else {
            // 지금은 알림 시간대 밖: 다음에 언제 알림이 시작되는지 알려 준다
            val nextText = nextWindowBanner()
            if (nextText != null) {
                banner.text = nextText
                banner.visibility = View.VISIBLE
            } else {
                banner.visibility = View.GONE
            }
        }
    }

    /** 지금 켜진 설정 중 알림 시간대 안인 것이 없으면 "🕒 다음 알림 내일 07:00 · 7007번", 있으면 null */
    private fun nextWindowBanner(): String? {
        if (!prefs.enabled) return null
        val now = Calendar.getInstance()
        val ctx = StopSelector.nowContext(now, prefs.skipHolidays)
        val resting = StopSelector.restingIds(settings, ctx.today) { prefs.stateOf(it) }
        val activeNow = settings.any { StopSelector.isActiveNow(it, ctx, resting) }
        if (activeNow) return null
        val next = ScheduleLogic.nextWindowStart(settings, now, prefs.skipHolidays, resting) ?: return null
        return "🕒 " + ScheduleLogic.nextWindowText(next)
    }

    /** 정류장 반경 밖에 있을 때: 도착 정보 대신 위치 안내 */
    private fun renderFar(s: BusSetting, dist: Double, radius: Int) {
        farMode = true
        heroStation.text = "📍 ${s.stationName}"
        heroRoute.text = "${s.routeNm}번"
        val cat = RouteTypes.label(s.routeTypeCd)
        if (cat != null) {
            heroBadge.visibility = View.VISIBLE
            heroBadge.text = cat
        } else heroBadge.visibility = View.GONE
        heroDirection.text = if (s.directionLabel.isNotEmpty()) "  ${s.directionLabel}" else ""
        resetHeroBig("—")
        heroUnit.text = ""
        heroUrgency.visibility = View.GONE
        heroSeat.visibility = View.GONE
        heroSeatHint.visibility = View.GONE
        heroSub.text = "지금 정류장에서 ${fmtDist(dist)} 떨어져 있어요"
        heroMeta.text = "정류장 반경 ${fmtKm(radius)} 안에 들어오면 도착 정보를 보여드려요"
        heroAsOf.text = "위치 기준 · " + WidgetText.clock(System.currentTimeMillis())
        heroRefresh.text = "↻ 새로고침"
        banner.visibility = View.GONE
        nextWrap.visibility = View.GONE
    }

    companion object {
        private const val REQ_PERM = 1
        private const val REQ_BG_LOC = 2
        private const val KEY_TAB = "buseta_tab"
        /** v0.11.0: 위치 재측정 간격 60초 → 180초 (신선도 기준 5분 안을 유지하면서 요청 횟수를 1/3 로) */
        private const val LOC_CAPTURE_INTERVAL_MS = 180 * 1000L
        const val TAB_MONITOR = 0
        const val TAB_STOPS = 1
        const val TAB_SETTINGS = 2
        private const val TAB_COUNT = 3
        /** 위젯 카드를 눌러 열었을 때 true — 모니터링 탭으로 연다 */
        const val EXTRA_FROM_WIDGET = "from_widget"
    }
}
