package com.happybrown.busarrival

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * 실시간 노선도·지도 화면.
 * - 노선도(기본): 세로 정류장 목록 위에 지금 달리는 버스와 남은 좌석 배지를 보여 주고 내 정류장으로 자동 스크롤
 * - 지도: OpenStreetMap + Leaflet(WebView, API 키 없음). 노선 선·정류장·내 정류장·버스 좌석 배지
 * - 20초마다 자동 갱신(화면이 보일 때만), 방향(상행/하행) 자동 선택
 */
class RouteMapActivity : StyledActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val guard = RequestGuard()

    private var routeId = ""
    private var routeNm = ""
    private var routeTypeCd = ""
    private var targetStationId = ""
    private var targetStationName = ""
    private var directionLabel = ""

    private var data: LiveRouteData? = null
    private var direction: LiveRouteLogic.Direction = LiveRouteLogic.Direction.UP
    /** 사용자가 방향 탭을 직접 눌렀으면 자동 선택으로 덮지 않는다 */
    private var directionChosen = false
    private var mode = MODE_DIAGRAM
    private var resumed = false
    private var loadingSeq = 0L
    private var nextRefreshAt = 0L
    private var lastUpdatedAt = 0L
    private var lastError = ""

    private var routeColor = 0

    // ── 화면 요소 ──
    private lateinit var headerTitle: TextView
    private lateinit var headerSub: TextView
    private lateinit var headerBadgeHost: LinearLayout
    private lateinit var refreshBtn: TextView
    private lateinit var upTab: TextView
    private lateinit var downTab: TextView
    private lateinit var diagramTab: TextView
    private lateinit var mapTab: TextView
    private lateinit var statusText: TextView
    private lateinit var statusRetry: TextView
    private lateinit var contentFrame: FrameLayout
    private lateinit var diagramScroll: ScrollView
    private lateinit var diagramList: LinearLayout

    // ── 지도(WebView) ──
    private lateinit var mapContainer: FrameLayout
    private var webView: WebView? = null
    private lateinit var mapOverlay: LinearLayout
    private lateinit var mapOverlayTitle: TextView
    private lateinit var mapOverlaySub: TextView
    private lateinit var mapOverlayRetry: TextView
    private var mapReady = false
    private var mapPushedKey = ""
    private var mapTimeoutPosted = false

    // ── 노선도 ──
    private val busChipHosts = HashMap<Int, LinearLayout>()
    private var unplacedHost: LinearLayout? = null
    private var unplacedWrap: LinearLayout? = null
    private var renderedStopKey = ""
    private var renderedBusesKey = ""
    private var scrolledForDir: LiveRouteLogic.Direction? = null
    private var targetRow: View? = null

    // ── 상태 줄 표시 캐시 (v0.11.0: 매초 바뀌는 값만 갱신하고, 매초 새로 계산·재할당하지 않는다) ──
    private var busCountCache = 0
    private var statusHhmm = ""
    private var statusHhmmFor = Long.MIN_VALUE
    private var lastStatusText = ""
    private var lastStatusColor = Int.MIN_VALUE
    private var lastStatusRetryVis = Int.MIN_VALUE

    /** 지도 로딩 시간 초과 안내 (onDestroy 에서 콜백을 지운다) */
    private val mapTimeoutRunnable = Runnable {
        if (webView != null && !mapReady && mode == MODE_MAP) {
            showMapError("지도를 불러오는 데 시간이 오래 걸려요")
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!resumed) return
            updateStatus()
            val now = System.currentTimeMillis()
            if (nextRefreshAt > 0 && now >= nextRefreshAt && loadingSeq == 0L) refresh(false)
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        routeId = intent?.getStringExtra(EXTRA_ROUTE_ID) ?: ""
        routeNm = intent?.getStringExtra(EXTRA_ROUTE_NM) ?: ""
        routeTypeCd = intent?.getStringExtra(EXTRA_ROUTE_TYPE_CD) ?: ""
        targetStationId = intent?.getStringExtra(EXTRA_TARGET_STATION_ID) ?: ""
        targetStationName = intent?.getStringExtra(EXTRA_TARGET_STATION_NAME) ?: ""
        directionLabel = intent?.getStringExtra(EXTRA_DIRECTION_LABEL) ?: ""
        savedInstanceState?.let {
            directionChosen = it.getBoolean(KEY_DIR_CHOSEN, false)
            it.getString(KEY_DIRECTION)?.let { n ->
                LiveRouteLogic.Direction.values().firstOrNull { d -> d.name == n }?.let { d -> direction = d }
            }
            mode = it.getInt(KEY_MODE, MODE_DIAGRAM)
        }
        routeColor = routeLineColor(routeTypeCd)

        setContentView(buildRoot())
        renderHeaderBadge()
        styleTabs()
        styleMode()

        if (routeId.isEmpty()) {
            lastError = "노선 정보가 없어요"
            showDiagramPlaceholder("노선 정보가 없어 이 화면을 열 수 없어요")
        } else {
            showDiagramPlaceholder("노선 정보를 불러오는 중…")
            refresh(false)
        }
    }

    // ───────────────────────── 화면 구성 ─────────────────────────

    private fun buildRoot(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
        }
        applyInsetsPadding(root, 16, 8, 16, 12)

        // ── 머리글: 뒤로 · 노선 번호/배지 · 내 정류장 · 새로고침 ──
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        header.addView(pill("←", pal.surface2, pal.text, size = 16f, hPad = 12, vPad = 8) { finish() })
        val headCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerTitle = tv(if (routeNm.isNotEmpty()) "${routeNm}번" else "노선", 21f, pal.text, true, tnum = true)
        titleRow.addView(headerTitle)
        headerBadgeHost = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        titleRow.addView(headerBadgeHost, lpWrap(start = 7))
        headCol.addView(titleRow)
        headerSub = tv("", 12.5f, pal.dim).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        }
        headCol.addView(headerSub)
        header.addView(headCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(12); marginEnd = dp(8)
        })
        refreshBtn = pill("↻", pal.surface2, pal.text, size = 17f, hPad = 12, vPad = 7) { refresh(true) }
        refreshBtn.contentDescription = "새로고침"
        header.addView(refreshBtn)
        root.addView(header)

        // ── 방향 탭: 상행 | 하행 ──
        val dirRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        upTab = segmentButton { selectDirection(LiveRouteLogic.Direction.UP) }
        downTab = segmentButton { selectDirection(LiveRouteLogic.Direction.DOWN) }
        dirRow.addView(upTab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        dirRow.addView(downTab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(6)
        })
        root.addView(dirRow)

        // ── 보기 전환: 노선도 | 지도 ──
        val modeWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(pal.surface2, 16f, pal.border)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        diagramTab = segmentButton { setMode(MODE_DIAGRAM) }
        mapTab = segmentButton { setMode(MODE_MAP) }
        modeWrap.addView(diagramTab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        modeWrap.addView(mapTab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(4)
        })
        root.addView(modeWrap, lpMatch(top = 8))

        // ── 상태 줄: 운행 대수 · 기준 시각 · 갱신 카운트다운 · 오류 ──
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
        }
        statusText = tv("", 12f, pal.dim).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        statusRow.addView(statusText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        statusRetry = pill("다시 시도", pal.coral, 0xFFFFFFFF.toInt(), size = 12f, hPad = 10, vPad = 6) { refresh(true) }.apply {
            visibility = View.GONE
        }
        statusRow.addView(statusRetry)
        root.addView(statusRow)

        // ── 본문: 노선도 / 지도 ──
        contentFrame = FrameLayout(this)
        root.addView(contentFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        diagramScroll = ScrollView(this).apply {
            setBackgroundColor(pal.bg)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
        }
        diagramList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(28))
        }
        diagramScroll.addView(diagramList)
        contentFrame.addView(diagramScroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        mapContainer = buildMapContainer()
        mapContainer.visibility = View.GONE
        contentFrame.addView(mapContainer, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        headerSub.text = buildHeaderSub()
        diagramScroll.visibility = if (mode == MODE_DIAGRAM) View.VISIBLE else View.GONE
        mapContainer.visibility = if (mode == MODE_MAP) View.VISIBLE else View.GONE
        return root
    }

    private fun buildHeaderSub(): String {
        val stop = if (targetStationName.isNotEmpty()) "📍 $targetStationName" else "📍 내 정류장"
        return if (directionLabel.isNotEmpty()) "$stop · $directionLabel" else stop
    }

    private fun segmentButton(onClick: () -> Unit): TextView = TextView(this).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(dp(8), dp(11), dp(8), dp(11))
        maxLines = 1
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun styleTabs() {
        val d = data
        val upN = d?.upStops?.size ?: 0
        val downN = d?.downStops?.size ?: 0
        upTab.text = if (upN > 0) "↑ 상행 $upN" else "↑ 상행"
        downTab.text = if (downN > 0) "↓ 하행 $downN" else "↓ 하행"
        styleSegment(upTab, direction == LiveRouteLogic.Direction.UP, radius = 999f)
        styleSegment(downTab, direction == LiveRouteLogic.Direction.DOWN, radius = 999f)
    }

    private fun styleMode() {
        diagramTab.text = "노선도"
        mapTab.text = "지도"
        styleSegment(diagramTab, mode == MODE_DIAGRAM, radius = 12f, inactiveBg = Color.TRANSPARENT, inactiveStroke = false)
        styleSegment(mapTab, mode == MODE_MAP, radius = 12f, inactiveBg = Color.TRANSPARENT, inactiveStroke = false)
    }

    private fun styleSegment(v: TextView, on: Boolean, radius: Float, inactiveBg: Int = pal.surface, inactiveStroke: Boolean = true) {
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f)
        if (on) {
            v.setTextColor(if (radius < 100f) pal.primarySoftText else pal.onPrimary)
            v.setTypeface(v.typeface, Typeface.BOLD)
            v.background = ripple(rounded(if (radius < 100f) pal.surface else pal.primary, radius, if (radius < 100f) pal.border else null))
            v.elevation = if (radius < 100f) dp(1).toFloat() else 0f
        } else {
            v.setTextColor(pal.dim)
            v.setTypeface(v.typeface, Typeface.NORMAL)
            v.background = ripple(rounded(inactiveBg, radius, if (inactiveStroke) pal.border else null))
            v.elevation = 0f
        }
        v.isSelected = on
    }

    private fun renderHeaderBadge() {
        headerBadgeHost.removeAllViews()
        routeBadge(routeTypeCd)?.let { headerBadgeHost.addView(it) }
    }

    // ───────────────────────── 지도 컨테이너 ─────────────────────────

    private fun buildMapContainer(): FrameLayout {
        val frame = FrameLayout(this).apply {
            background = rounded(pal.surface2, 22f, pal.border)
            clipToOutline = true
        }
        // 로딩/오류 안내 카드 (지도 위 가운데)
        mapOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(pal.surface, 20f, pal.border)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            elevation = dp(4).toFloat()
            isClickable = true
        }
        mapOverlayTitle = tv("지도를 불러오는 중…", 14.5f, pal.text, true).apply { gravity = Gravity.CENTER }
        mapOverlaySub = tv("OpenStreetMap 지도와 노선을 준비하고 있어요", 12.5f, pal.dim).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        mapOverlay.addView(mapOverlayTitle)
        mapOverlay.addView(mapOverlaySub)
        mapOverlayRetry = pill("다시 시도", pal.primary, pal.onPrimary, size = 13f, hPad = 14, vPad = 9) { retryMap() }.apply {
            visibility = View.GONE
        }
        mapOverlay.addView(mapOverlayRetry, lpWrap(top = 12))
        frame.addView(mapOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ).apply { marginStart = dp(24); marginEnd = dp(24) })

        // 아래쪽 버튼: 내 정류장으로 · 전체 노선
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        btnRow.addView(pill("📍 내 정류장", pal.primary, pal.onPrimary, size = 13f, hPad = 14, vPad = 10) {
            centerMapOnUser()
        }, lpWrap(end = 8))
        btnRow.addView(pill("전체 노선", pal.surface, pal.text, size = 13f, hPad = 14, vPad = 10, stroke = pal.border) {
            fitMapRoute()
        })
        frame.addView(btnRow, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(12) })
        return frame
    }

    private fun showMapOverlay(title: String, sub: String, retry: Boolean) {
        mapOverlayTitle.text = title
        mapOverlaySub.text = sub
        mapOverlayTitle.setTextColor(if (retry) pal.coralSoftText else pal.text)
        mapOverlayRetry.visibility = if (retry) View.VISIBLE else View.GONE
        mapOverlay.visibility = View.VISIBLE
    }

    private fun hideMapOverlay() {
        mapOverlay.visibility = View.GONE
    }

    private fun showMapError(message: String) {
        mapReady = false
        showMapOverlay(
            "⚠ ${message.ifEmpty { "지도를 불러오지 못했어요" }}",
            "인터넷 연결을 확인하고 다시 시도하거나, 위의 ‘노선도’로 전환해 주세요.",
            retry = true
        )
    }

    private fun retryMap() {
        val wv = webView ?: run { ensureMap(); return }
        mapReady = false
        mapPushedKey = ""
        mapTimeoutPosted = false
        showMapOverlay("지도를 다시 불러오는 중…", "OpenStreetMap 지도와 노선을 준비하고 있어요", retry = false)
        wv.loadDataWithBaseURL(RouteMapHtml.BASE_URL, RouteMapHtml.HTML, "text/html", "UTF-8", null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureMap() {
        if (webView != null) return
        mapReady = false
        val wv = try {
            WebView(this)
        } catch (t: Throwable) {
            showMapError("이 기기에서는 지도 화면을 열 수 없어요")
            return
        }
        wv.setBackgroundColor(pal.surface2)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = false
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.settings.builtInZoomControls = false
        wv.settings.displayZoomControls = false
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
        wv.isVerticalScrollBarEnabled = false
        wv.isHorizontalScrollBarEnabled = false
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                // 이 화면(로컬 HTML) 밖으로 나가는 링크(저작권 안내 등)는 앱 안에서 열지 않는다
                val url = request?.url?.toString() ?: return true
                return !url.startsWith(RouteMapHtml.BASE_URL)
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return !(url?.startsWith(RouteMapHtml.BASE_URL) ?: false)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                // 스크립트가 끝내 준비 신호를 보내지 않으면 오류 안내로 바꾼다
                if (!mapReady && !mapTimeoutPosted) {
                    mapTimeoutPosted = true
                    ui.removeCallbacks(mapTimeoutRunnable)
                    ui.postDelayed(mapTimeoutRunnable, 13000)
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true && mode == MODE_MAP) {
                    showMapError("지도를 불러오지 못했어요")
                }
            }
        }
        wv.addJavascriptInterface(MapBridge(), "BusEtaBridge")
        webView = wv
        mapContainer.addView(wv, 0, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        showMapOverlay("지도를 불러오는 중…", "OpenStreetMap 지도와 노선을 준비하고 있어요", retry = false)
        wv.loadDataWithBaseURL(RouteMapHtml.BASE_URL, RouteMapHtml.HTML, "text/html", "UTF-8", null)
    }

    /** WebView 안 Leaflet 페이지 → 화면 (JS 스레드에서 불리므로 ui 핸들러로 옮긴다) */
    inner class MapBridge {
        @JavascriptInterface
        fun onMapReady() {
            ui.post {
                if (webView == null) return@post
                mapReady = true
                hideMapOverlay()
                pushMapData()
            }
        }

        @JavascriptInterface
        fun onMapOk() {
            ui.post {
                if (webView == null) return@post
                if (!mapReady) mapReady = true
                if (mode == MODE_MAP) hideMapOverlay()
            }
        }

        @JavascriptInterface
        fun onMapError(message: String) {
            ui.post {
                if (webView == null || mode != MODE_MAP) return@post
                showMapError(message)
            }
        }
    }

    private fun centerMapOnUser() {
        val wv = webView ?: return
        if (!mapReady) {
            Toast.makeText(this, "지도를 아직 불러오는 중이에요", Toast.LENGTH_SHORT).show()
            return
        }
        wv.evaluateJavascript("window.BusEtaMap && window.BusEtaMap.centerOnUser();") { res ->
            if (res == "false") Toast.makeText(this, "내 정류장 좌표를 찾지 못했어요", Toast.LENGTH_SHORT).show()
        }
    }

    private fun fitMapRoute() {
        val wv = webView ?: return
        if (!mapReady) {
            Toast.makeText(this, "지도를 아직 불러오는 중이에요", Toast.LENGTH_SHORT).show()
            return
        }
        wv.evaluateJavascript("window.BusEtaMap && window.BusEtaMap.fitRoute();", null)
    }

    /** 지금 방향의 정류장·버스·좌석 색을 JSON 으로 만들어 Leaflet 에 넘긴다 (페이지는 다시 읽지 않는다) */
    private fun pushMapData() {
        val wv = webView ?: return
        if (!mapReady) return
        val d = data ?: return
        val stops = LiveRouteLogic.stopsFor(d, direction)
        val buses = LiveRouteLogic.busesFor(d, direction)
        val root = JSONObject()
        root.put("color", hexColor(routeColor))
        root.put("userColor", hexColor(pal.primary))
        val stopsArr = JSONArray()
        var userObj: JSONObject? = null
        for (s in stops) {
            if (s.lat == 0.0 && s.lng == 0.0) continue
            val isTarget = s.stationId == targetStationId
            val o = JSONObject()
                .put("id", s.stationId)
                .put("name", s.name)
                .put("lat", s.lat)
                .put("lng", s.lng)
                .put("target", isTarget)
            stopsArr.put(o)
            if (isTarget) userObj = o
        }
        root.put("stops", stopsArr)
        if (userObj != null) {
            root.put("user", JSONObject()
                .put("lat", userObj.getDouble("lat"))
                .put("lng", userObj.getDouble("lng"))
                .put("name", targetStationName.ifEmpty { userObj.optString("name") }))
        }
        val busArr = JSONArray()
        for (b in buses) {
            if (b.lat == 0.0 && b.lng == 0.0) continue
            val st = seatStyle(SeatLogic.urgency(b.remainSeat), pal)
            val o = JSONObject()
                .put("id", b.vehId)
                .put("lat", b.lat)
                .put("lng", b.lng)
                .put("label", SeatLogic.shortLabel(b.remainSeat) ?: "")
                .put("bg", hexColor(st.bg))
                .put("fg", hexColor(st.fg))
            busArr.put(o)
        }
        root.put("buses", busArr)
        val key = direction.name + "|" + stops.joinToString(",") { "${it.stationId}:${it.lat}:${it.lng}" } + "|" + routeColor
        val doFit = key != mapPushedKey
        mapPushedKey = key
        val js = buildString {
            append("window.BusEtaMap && window.BusEtaMap.update(").append(root.toString()).append(");")
            if (doFit) append(" window.BusEtaMap && window.BusEtaMap.fitRoute();")
        }
        wv.evaluateJavascript(js, null)
    }

    // ───────────────────────── 보기 전환 ─────────────────────────

    private fun setMode(m: Int) {
        if (mode == m) return
        mode = m
        styleMode()
        diagramScroll.visibility = if (m == MODE_DIAGRAM) View.VISIBLE else View.GONE
        mapContainer.visibility = if (m == MODE_MAP) View.VISIBLE else View.GONE
        if (m == MODE_MAP) {
            ensureMap()
            webView?.onResume()
            if (mapReady) pushMapData()
        } else {
            webView?.onPause()
        }
    }

    private fun selectDirection(dir: LiveRouteLogic.Direction) {
        if (direction == dir) return
        directionChosen = true
        direction = dir
        scrolledForDir = null
        styleTabs()
        val d = data ?: return
        applyDataToViews(d, forceRebuild = true)
    }

    // ───────────────────────── 데이터 갱신 ─────────────────────────

    private fun refresh(manual: Boolean) {
        if (routeId.isEmpty()) return
        if (loadingSeq != 0L) return
        if (manual) mapTimeoutPosted = false
        val seq = guard.next()
        loadingSeq = seq
        lastError = ""
        refreshBtn.alpha = 0.5f
        updateStatus()
        io.execute {
            val res = runCatching { Gbis.liveRoute(routeId) }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                if (!guard.isLatest(seq)) return@post
                loadingSeq = 0L
                refreshBtn.alpha = 1f
                nextRefreshAt = System.currentTimeMillis() + REFRESH_MS
                res.onSuccess { d ->
                    if (d == null || (d.upStops.isEmpty() && d.downStops.isEmpty() && d.routeNm.isEmpty())) {
                        lastError = "노선 정보를 찾지 못했어요"
                    } else {
                        lastError = ""
                        lastUpdatedAt = System.currentTimeMillis()
                        applyData(d)
                    }
                }.onFailure { e ->
                    lastError = (e as? GbisException)?.message ?: "실시간 노선 정보를 불러오지 못했어요"
                }
                if (data == null && lastError.isNotEmpty()) {
                    showDiagramPlaceholder("⚠ $lastError\n오른쪽 위 새로고침(↻)으로 다시 시도해 주세요")
                }
                updateStatus()
            }
        }
    }

    private fun applyData(d: LiveRouteData) {
        data = d
        if (d.routeNm.isNotEmpty() && routeNm.isEmpty()) {
            routeNm = d.routeNm
            headerTitle.text = "${routeNm}번"
        }
        if (d.routeTypeCd.isNotEmpty() && routeTypeCd.isEmpty()) {
            routeTypeCd = d.routeTypeCd
            routeColor = routeLineColor(routeTypeCd)
            renderHeaderBadge()
        }
        if (!directionChosen) {
            direction = LiveRouteLogic.autoDirection(d, targetStationId)
        }
        applyDataToViews(d, forceRebuild = false)
    }

    private fun applyDataToViews(d: LiveRouteData, forceRebuild: Boolean) {
        val stops = LiveRouteLogic.stopsFor(d, direction)
        val stopKey = direction.name + "|" + routeColor + "|" +
            stops.joinToString(",") { "${it.stationId}:${it.seq}:${it.name}:${it.lat}:${it.lng}" }
        if (forceRebuild || stopKey != renderedStopKey) {
            renderedStopKey = stopKey
            buildDiagram(stops)
        }
        val buses = LiveRouteLogic.busesFor(d, direction)
        busCountCache = buses.size
        updateDiagramBuses(stops, buses, force = forceRebuild)
        styleTabs()
        updateStatus()
        if (mode == MODE_MAP) pushMapData()
    }

    private fun updateStatus() {
        val d = data
        val now = System.currentTimeMillis()
        val text: String
        var errorOnly = false
        when {
            routeId.isEmpty() -> { text = "⚠ 노선 정보가 없어요"; errorOnly = true }
            loadingSeq != 0L && d == null -> text = "🔄 노선 정보를 불러오는 중…"
            loadingSeq != 0L -> text = "🔄 새로 불러오는 중…"
            lastError.isNotEmpty() && d == null -> { text = "⚠ $lastError"; errorOnly = true }
            lastError.isNotEmpty() -> text = "⚠ $lastError · 이전 정보 표시 중"
            d == null -> text = ""
            else -> {
                // 기준 시각 문자열은 갱신될 때만 만든다 (예전에는 1초 틱마다 SimpleDateFormat 을 새로 만들었다)
                if (statusHhmmFor != lastUpdatedAt) {
                    statusHhmmFor = lastUpdatedAt
                    statusHhmm = WidgetText.clock(lastUpdatedAt)
                }
                val sec = Math.ceil((nextRefreshAt - now) / 1000.0).toInt().coerceAtLeast(0)
                text = "🚌 운행 중 ${busCountCache}대 · $statusHhmm 기준 · ${sec}초 후 갱신"
            }
        }
        // 문구·색·버튼이 바뀔 때만 TextView 에 쓴다 (같은 글자를 매초 다시 setText 하지 않는다)
        if (text != lastStatusText) {
            lastStatusText = text
            statusText.text = text
        }
        val color = if (errorOnly) pal.coralSoftText else pal.dim
        if (color != lastStatusColor) {
            lastStatusColor = color
            statusText.setTextColor(color)
        }
        val retryVis = if (errorOnly) View.VISIBLE else View.GONE
        if (retryVis != lastStatusRetryVis) {
            lastStatusRetryVis = retryVis
            statusRetry.visibility = retryVis
        }
    }

    // ───────────────────────── 노선도 ─────────────────────────

    private fun showDiagramPlaceholder(text: String) {
        diagramList.removeAllViews()
        busChipHosts.clear()
        renderedBusesKey = ""
        unplacedHost = null
        unplacedWrap = null
        targetRow = null
        diagramList.addView(tv(text, 14f, pal.dim, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(60), dp(12), dp(60))
        }, lpMatch())
    }

    private fun buildDiagram(stops: List<RouteStopPoint>) {
        diagramList.removeAllViews()
        busChipHosts.clear()
        renderedBusesKey = ""
        unplacedHost = null
        unplacedWrap = null
        targetRow = null
        if (stops.isEmpty()) {
            showDiagramPlaceholder(
                when {
                    data == null -> "노선 정보를 불러오는 중…"
                    lastError.isNotEmpty() -> "⚠ $lastError"
                    else -> "이 방향의 정류장 정보가 없어요"
                }
            )
            return
        }
        val targetIndex = stops.indexOfFirst { it.stationId == targetStationId }
        for ((i, s) in stops.withIndex()) {
            val isTarget = i == targetIndex
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            val rail = RouteRailView(
                this,
                lineColor = routeColor,
                dotFill = pal.surface,
                isFirst = i == 0,
                isLast = i == stops.lastIndex,
                isTarget = isTarget
            )
            row.addView(rail, LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT))

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(14))
            }
            val nameRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val name = tv(s.name.ifEmpty { "정류장" }, 15f, pal.text, isTarget)
            name.maxLines = 2
            name.ellipsize = TextUtils.TruncateAt.END
            nameRow.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (s.stationNo.isNotEmpty()) {
                nameRow.addView(tv("${s.stationNo}", 11.5f, pal.dim, tnum = true).apply {
                    setPadding(dp(6), 0, 0, 0)
                })
            }
            if (isTarget) {
                val mine = pill("내 정류장", pal.primary, pal.onPrimary, size = 11f, hPad = 8, vPad = 4)
                nameRow.addView(mine, lpWrap(start = 6))
            }
            col.addView(nameRow)

            val chips = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, 0)
            }
            col.addView(chips)
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            })

            if (isTarget) {
                row.background = rounded(pal.primarySoft, 18f, argb(0.45f, pal.primary))
                row.setPadding(0, dp(2), dp(10), dp(2))
                targetRow = row
            }
            diagramList.addView(row, lpMatch())
            busChipHosts[i] = chips
        }

        // 자리를 찾지 못한 버스(정류장 ID·좌표 모두 없음)가 있으면 맨 아래에 따로
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), 0)
            visibility = View.GONE
        }
        wrap.addView(tv("위치 확인 중인 버스", 12f, pal.dim, true))
        val host = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        wrap.addView(host)
        diagramList.addView(wrap, lpMatch())
        unplacedWrap = wrap
        unplacedHost = host

        // 내 정류장으로 자동 스크롤 (방향이 바뀌어 다시 그릴 때도)
        val t = targetRow
        if (t != null) {
            if (scrolledForDir != direction) {
                scrolledForDir = direction
                scrollToView(t)
            }
        } else {
            if (scrolledForDir != direction) {
                scrolledForDir = direction
                diagramScroll.post { diagramScroll.scrollTo(0, 0) }
            }
        }
    }

    private fun scrollToView(target: View) {
        val run = Runnable {
            val y = (target.top - dp(28)).coerceAtLeast(0)
            diagramScroll.smoothScrollTo(0, y)
        }
        diagramScroll.post {
            if (target.height > 0) {
                run.run()
            } else {
                target.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        target.viewTreeObserver.removeOnGlobalLayoutListener(this)
                        run.run()
                    }
                })
            }
        }
    }

    private fun updateDiagramBuses(stops: List<RouteStopPoint>, buses: List<LiveBus>, force: Boolean = false) {
        val byStop = LiveRouteLogic.busesByStopIndex(stops, buses)
        // v0.11.0: 버스 위치·좌석이 직전과 같으면 칩 뷰를 다시 만들지 않는다 (20초마다 전체 재생성하던 것 생략)
        val key = buildString {
            for ((idx, list) in byStop) {
                for (b in list) append(idx).append(':').append(b.vehId).append(':').append(b.remainSeat).append(':').append(b.density).append(';')
            }
        }
        if (!force && key == renderedBusesKey) return
        renderedBusesKey = key
        for ((idx, host) in busChipHosts) {
            host.removeAllViews()
            val list = byStop[idx] ?: continue
            for ((k, b) in list.withIndex()) {
                host.addView(busChip(b), lpWrap(start = if (k == 0) 0 else 6))
            }
        }
        val unplaced = byStop[-1] ?: emptyList()
        unplacedWrap?.visibility = if (unplaced.isEmpty()) View.GONE else View.VISIBLE
        unplacedHost?.removeAllViews()
        unplacedHost?.let { host ->
            for ((k, b) in unplaced.withIndex()) host.addView(busChip(b), lpWrap(start = if (k == 0) 0 else 6))
        }
    }

    /** 노선도의 실시간 버스 칩: 🚌 + 좌석 배지 (23석 틸 / 1~5석 앰버 / 만석 레드 / 정보 없음 중립) */
    private fun busChip(b: LiveBus): TextView {
        val u = SeatLogic.urgency(b.remainSeat)
        val st = seatStyle(u, pal)
        val label = SeatLogic.shortLabel(b.remainSeat)
        val text = if (label != null) "🚌 $label" else "🚌"
        return pill(
            text, st.bg, st.fg,
            size = if (u == SeatUrgency.UNKNOWN) 12f else 12.5f,
            hPad = 10, vPad = 6,
            stroke = if (u == SeatUrgency.UNKNOWN) pal.border else null
        ).apply {
            fontFeatureSettings = "tnum"
            contentDescription = if (label != null) "운행 중 버스 · 빈자리 $label" else "운행 중 버스 · 좌석 정보 없음"
        }
    }

    // ───────────────────────── 생명주기 ─────────────────────────

    override fun onResume() {
        super.onResume()
        resumed = true
        // v0.11.0: 지도 보기일 때만 WebView 를 재개한다 (노선도 보기에서 숨은 WebView 의 JS 가 계속 돌지 않게)
        if (mode == MODE_MAP) webView?.onResume()
        if (routeId.isNotEmpty() && loadingSeq == 0L) {
            val stale = lastUpdatedAt == 0L || System.currentTimeMillis() - lastUpdatedAt >= REFRESH_MS
            if (stale) refresh(false) else nextRefreshAt = lastUpdatedAt + REFRESH_MS
        }
        ui.removeCallbacks(ticker)
        ui.post(ticker)
        if (mode == MODE_MAP) {
            ensureMap()
            if (mapReady) pushMapData()
        }
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        ui.removeCallbacks(ticker)
        webView?.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_DIRECTION, direction.name)
        outState.putBoolean(KEY_DIR_CHOSEN, directionChosen)
        outState.putInt(KEY_MODE, mode)
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacks(ticker)
        ui.removeCallbacks(mapTimeoutRunnable)
        webView?.let { wv ->
            try {
                wv.stopLoading()
                wv.removeJavascriptInterface("BusEtaBridge")
                wv.webViewClient = WebViewClient()
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.destroy()
            } catch (_: Throwable) { }
        }
        webView = null
        io.shutdownNow()
    }

    /** 노선 선 옆에 붙는 정류장 점과 세로선 */
    private class RouteRailView(
        ctx: Context,
        private val lineColor: Int,
        private val dotFill: Int,
        private val isFirst: Boolean,
        private val isLast: Boolean,
        private val isTarget: Boolean
    ) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = 14f * d
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f * d
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = lineColor
            val top = if (isFirst) cy else 0f
            val bottom = if (isLast) cy else height.toFloat()
            if (bottom > top) canvas.drawLine(cx, top, cx, bottom, paint)

            if (isTarget) {
                paint.style = Paint.Style.FILL
                paint.color = argb(0.18f, lineColor)
                canvas.drawCircle(cx, cy, 13f * d, paint)
                paint.color = lineColor
                canvas.drawCircle(cx, cy, 8f * d, paint)
                paint.color = Color.WHITE
                canvas.drawCircle(cx, cy, 2.6f * d, paint)
            } else {
                paint.style = Paint.Style.FILL
                paint.color = dotFill
                canvas.drawCircle(cx, cy, 6f * d, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.5f * d
                paint.color = lineColor
                canvas.drawCircle(cx, cy, 6f * d, paint)
            }
        }
    }

    companion object {
        const val EXTRA_ROUTE_ID = "routeId"
        const val EXTRA_ROUTE_NM = "routeNm"
        const val EXTRA_ROUTE_TYPE_CD = "routeTypeCd"
        const val EXTRA_TARGET_STATION_ID = "targetStationId"
        const val EXTRA_TARGET_STATION_NAME = "targetStationName"
        const val EXTRA_DIRECTION_LABEL = "directionLabel"

        private const val MODE_DIAGRAM = 0
        private const val MODE_MAP = 1
        private const val KEY_DIRECTION = "route_map_direction"
        private const val KEY_DIR_CHOSEN = "route_map_direction_chosen"
        private const val KEY_MODE = "route_map_mode"
        private const val REFRESH_MS = 20 * 1000L

        fun intent(ctx: Context, s: BusSetting): Intent =
            Intent(ctx, RouteMapActivity::class.java).apply {
                putExtra(EXTRA_ROUTE_ID, s.routeId)
                putExtra(EXTRA_ROUTE_NM, s.routeNm)
                putExtra(EXTRA_ROUTE_TYPE_CD, s.routeTypeCd)
                putExtra(EXTRA_TARGET_STATION_ID, s.stationId)
                putExtra(EXTRA_TARGET_STATION_NAME, s.stationName)
                putExtra(EXTRA_DIRECTION_LABEL, s.directionLabel)
            }
    }
}
