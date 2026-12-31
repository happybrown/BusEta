package com.happybrown.busarrival

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * 홈 화면 '버스에타 · 상세' 위젯 (4×2): 지금 시간대에 맞는(없으면 고정·가까운·첫) 정류장의
 * 노선·도착 시간·빈좌석·다음 차를 보여 준다. 선택 로직은 StopSelector 하나를 앱과 함께 쓴다.
 * 같은 데이터·갱신 파이프라인(WidgetSnapshot · WidgetRefreshWorker · WidgetUpdater)을 핵심 위젯과 함께 쓴다.
 */
class ArrivalWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        // 위젯이 새로 놓였거나 런처가 다시 그릴 때는 내용이 같아도 반드시 그린다 (v0.11.0)
        WidgetUpdater.updateAllWidgets(context, force = true)
        WidgetUpdater.enqueueRefresh(context, showRefreshing = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            WidgetUpdater.onRefreshTap(context)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.brown.buseta.action.WIDGET_REFRESH"
    }
}

/**
 * 홈 화면 '버스에타 · 핵심' 위젯 (2×1 / 가로로 늘려 3×1): 노선 번호·도착 시간·빈좌석만 담은 작은 판.
 * 상세 위젯과 같은 스냅샷을 읽고, ↻ 갱신도 같은 작업(WidgetRefreshWorker)을 쓴다.
 */
class CompactWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.updateAllWidgets(context, force = true)
        WidgetUpdater.enqueueRefresh(context, showRefreshing = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ArrivalWidgetProvider.ACTION_REFRESH) {
            WidgetUpdater.onRefreshTap(context)
        }
    }
}

/** 위젯 새로고침 버튼: WorkManager OneTime 작업으로 HTTP 를 마저 끝낸다 (두 위젯 공용) */
class WidgetRefreshWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        try {
            // 사용자가 ↻ 를 직접 누른 경우(manual)는 앱의 수동 새로고침처럼 반경 밖이어도 실제 도착 정보를 받는다
            WidgetUpdater.refreshNow(applicationContext, manual = inputData.getBoolean(WidgetUpdater.KEY_MANUAL, false))
        } catch (e: Exception) {
            // 실패해도 다음 갱신 때 다시 시도한다
        }
        return Result.success()
    }
}

object WidgetUpdater {
    private const val WORK_NAME = "widget_refresh"
    private const val TAP_DEBOUNCE_MS = 3000L
    private const val STALE_MS = 2 * 60 * 1000L

    /** Worker 입력값: 사용자가 직접 누른 새로고침인지 */
    const val KEY_MANUAL = "manual"

    /** 앱 화면의 반경 밖 안내와 같은 문구 */
    const val FAR_ERROR = "정류장 반경 밖에 있어요"

    // 화면 갱신(binder 호출)을 메인 스레드 밖에서 처리하기 위한 실행기
    private val exec = Executors.newSingleThreadExecutor()

    @Volatile
    private var lastTapAt = 0L

    private fun idsFor(ctx: Context, cls: Class<*>): IntArray = try {
        val mgr = AppWidgetManager.getInstance(ctx)
        mgr.getAppWidgetIds(ComponentName(ctx, cls))
    } catch (e: Exception) {
        IntArray(0)
    }

    /** 상세 위젯(ArrivalWidgetProvider) 인스턴스 id 목록 */
    fun detailWidgetIds(ctx: Context): IntArray = idsFor(ctx, ArrivalWidgetProvider::class.java)

    /** 핵심 위젯(CompactWidgetProvider) 인스턴스 id 목록 */
    fun compactWidgetIds(ctx: Context): IntArray = idsFor(ctx, CompactWidgetProvider::class.java)

    /** 어느 한 종류라도 홈 화면에 놓여 있으면 true */
    fun hasWidgets(ctx: Context): Boolean =
        detailWidgetIds(ctx).isNotEmpty() || compactWidgetIds(ctx).isNotEmpty()

    /** 두 위젯 모두 같은 스냅샷에서 다시 그린다. v0.11.0: 그릴 내용이 직전과 같으면 updateAppWidget IPC 를 건너뛴다(force 제외) */
    fun updateAllWidgets(ctx: Context, force: Boolean = false) {
        try {
            val detailIds = detailWidgetIds(ctx)
            val compactIds = compactWidgetIds(ctx)
            if (detailIds.isEmpty() && compactIds.isEmpty()) return
            val mgr = AppWidgetManager.getInstance(ctx)
            val p = Prefs(ctx)
            val now = System.currentTimeMillis()
            val night = isNight(ctx)
            val display = WidgetText.resolve(p.widgetSnapshot(), now)
            if (detailIds.isNotEmpty()) {
                val sig = WidgetSnapshotDiff.signature(night, display)
                if (WidgetSnapshotDiff.shouldUpdate(force, p.widgetRenderSigDetail, sig)) {
                    val detail = buildDetailViews(ctx, display, night)
                    for (id in detailIds) mgr.updateAppWidget(id, detail)
                    p.widgetRenderSigDetail = sig
                }
            }
            if (compactIds.isNotEmpty()) {
                val sig = WidgetSnapshotDiff.signature(night, display)
                if (WidgetSnapshotDiff.shouldUpdate(force, p.widgetRenderSigCompact, sig)) {
                    val compact = buildCompactViews(ctx, display, night)
                    for (id in compactIds) mgr.updateAppWidget(id, compact)
                    p.widgetRenderSigCompact = sig
                }
            }
        } catch (e: Exception) {
            // 위젯 갱신 실패는 앱 동작에 영향을 주지 않는다
        }
    }

    /** 메인 스레드에서 위젯 binder 호출을 하지 않도록 백그라운드에서 그린다 */
    fun updateAllWidgetsAsync(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        try {
            exec.execute { updateAllWidgets(app, force) }
        } catch (e: Exception) {
            // 실행기가 종료된 경우 등은 무시
        }
    }

    /** 탭 즉시: 마지막 정상값은 그대로 두고 '갱신 중…' 상태로 먼저 그린다 */
    private fun markRefreshing(ctx: Context, now: Long) {
        val p = Prefs(ctx)
        val marked = WidgetSnapshot.startRefreshing(p.widgetSnapshot(), now)
        if (marked != null) p.setWidgetSnapshot(marked)
        updateAllWidgets(ctx)
    }

    /** 위젯 ↻ 버튼 탭 처리: 즉시 시각 피드백 후 WorkManager 로 새로고침 */
    fun onRefreshTap(ctx: Context) {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        if (!shouldAcceptTap(app, now)) return
        lastTapAt = now
        markRefreshing(app, now)
        enqueueRefresh(app, showRefreshing = false, manual = true)
    }

    /**
     * 짧은 간격의 반복 탭은 무시한다 (W9 위생).
     * 단, 스냅샷이 없거나 오류/오래된 상태면 바로 다시 시도하게 허용한다.
     */
    fun shouldAcceptTap(ctx: Context, now: Long): Boolean {
        if (now - lastTapAt >= TAP_DEBOUNCE_MS) return true
        val snap = Prefs(ctx).widgetSnapshot()
        val staleOrError = snap == null || snap.error.isNotEmpty() || now - snap.lastAttemptAt > STALE_MS
        return staleOrError
    }

    /** 새로고침 작업을 고유 이름으로 하나만 유지한다 (연타해도 큐가 쌓이지 않는다) */
    fun enqueueRefresh(ctx: Context, showRefreshing: Boolean = true, manual: Boolean = false) {
        val app = ctx.applicationContext
        if (!hasWidgets(app)) return
        if (showRefreshing) markRefreshing(app, System.currentTimeMillis())
        try {
            val req = OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
                .apply {
                    if (manual) setInputData(workDataOf(KEY_MANUAL to true))
                    // v0.11.0: 자동(refreshIfPresent·onUpdate·설정 변경) 갱신은 네트워크가 있을 때만 돈다.
                    // 사용자가 직접 누른 ↻(manual)는 바로 시도해 결과(성공/실패)를 즉시 보여 준다.
                    else setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                }
                .build()
            WorkManager.getInstance(app).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        } catch (e: Exception) {
            // WorkManager 를 못 쓰면 실행기로라도 시도
            try { exec.execute { try { refreshNow(app) } catch (e2: Exception) { } } } catch (e3: Exception) { }
        }
    }

    /** 설정·정류장을 저장/삭제/고정/토글/가져오기 한 직후 위젯을 새 설정에 맞춘다 */
    fun notifySettingsChanged(ctx: Context) {
        val app = ctx.applicationContext
        if (!hasWidgets(app)) return
        try {
            val p = Prefs(app)
            val snap = p.widgetSnapshot()
            val settings = p.loadSettings()
            // 삭제된 정류장의 스냅샷이 남아 있으면 비운다
            if (snap != null && settings.none { it.id == snap.settingId }) {
                p.setWidgetSnapshot(null)
            }
        } catch (e: Exception) { }
        updateAllWidgetsAsync(app)
        enqueueRefresh(app, showRefreshing = false)
    }

    /** 백그라운드 작업 스레드에서 호출: 위젯이 있을 때만 새로 받는다 */
    fun refreshIfPresent(ctx: Context, p: Prefs) {
        if (!hasWidgets(ctx)) return
        try { refreshNow(ctx) } catch (e: Exception) { }
    }

    /**
     * 반경 자동 끄기가 켜져 있고 지금 위치가 정류장 반경 밖이면 오류 스냅샷을 돌려준다.
     * 앱 화면(자동 갱신)과 같은 기준이라 위젯이 '반경 밖'과 도착 시간을 번갈아 보여 주지 않는다.
     * 위치가 없거나 오래됐으면(5분 초과) 판정하지 않고 null.
     */
    private fun farSnapshot(p: Prefs, s: BusSetting, prev: WidgetSnapshot?, now: Long, loc: Pair<Double, Double>?): WidgetSnapshot? {
        val radius = p.autoDisableRadiusM
        if (radius <= 0) return null
        val at = loc ?: Loc.cached(p, Loc.FRESH_MS)
        if (LocationGate.farDistance(s, at, radius) == null) return null
        return WidgetSnapshot.fromFetch(prev, s, null, now, FAR_ERROR)
    }

    @Synchronized
    fun refreshNow(ctx: Context, manual: Boolean = false) {
        val app = ctx.applicationContext
        val p = Prefs(app)
        val settings = p.loadSettings()
        val now = System.currentTimeMillis()
        // v0.10.0: 자동/주기 갱신(manual == false)은 지금 열린 시간대 안의 설정이나 대기 중인 1회 알림이
        // 없으면 GBIS 도착 API 호출 0회 — 마지막 저장 스냅샷만 그대로 그린다.
        // manual == true(사용자 ↻ 탭)와 앱 포그라운드 조회는 시간대와 무관하게 즉시 조회한다.
        if (shouldSkipAuto(p, settings, now, manual)) {
            updateAllWidgets(app, force = manual)
            return
        }
        // 위젯 갱신은 백그라운드에서 돌므로 LocationManager 를 부르지 않고 저장해 둔 위치만 쓴다
        val s = pickNow(p, settings, Loc.cached(p))
        val prev = p.widgetSnapshot()
        if (s == null) {
            p.setWidgetSnapshot(null)
            updateAllWidgets(app, force = manual)
            return
        }
        // 사용자가 직접 누른 새로고침(manual)은 앱의 수동 새로고침처럼 반경 밖이어도 실제 정보를 받는다
        val snap = (if (manual) null else farSnapshot(p, s, prev, now, null))
            ?: fetchSnapshot(app, s, prev, now, fresh = manual)
        p.setWidgetSnapshot(snap)
        updateAllWidgets(app, force = manual)
    }

    /**
     * 앱(모니터링 히어로)과 같은 공용 선택 로직으로 지금 시각에 보여 줄 정류장을 고른다.
     * 날짜·시간대·공휴일·오늘 건너뛰기 상태를 그대로 넘겨 지난 날의 lastHeroSettingId 가 시간대를 막지 않게 한다.
     */
    private fun pickNow(p: Prefs, settings: List<BusSetting>, loc: Pair<Double, Double>?): BusSetting? {
        val ctx = StopSelector.nowContext(Calendar.getInstance(), p.skipHolidays)
        val resting = StopSelector.restingIds(settings, ctx.today) { p.stateOf(it) }
        return StopSelector.pick(settings, loc, ctx, resting, p.lastHeroSettingId)
    }

    /**
     * v0.10.0 위젯 시간대 게이트: 지금 열린 모니터링 시간대 안의 설정(또는 대기 중인 1회 알림)이 없으면
     * manual == false 자동 갱신은 건너뛴다. manual == true 는 항상 조회한다.
     */
    private fun shouldSkipAuto(p: Prefs, settings: List<BusSetting>, nowMs: Long, manual: Boolean): Boolean {
        val tctx = StopSelector.nowContext(Calendar.getInstance(), p.skipHolidays)
        val resting = StopSelector.restingIds(settings, tctx.today) { p.stateOf(it) }
        val open = WidgetGate.hasOpenWindow(p.enabled, settings, tctx, resting)
        val oneOff = WidgetGate.hasPendingOneOff(p.enabled, p.oneOffs(), settings, nowMs)
        return WidgetGate.shouldSkipAutoRefresh(manual, open, oneOff)
    }

    private fun fetchSnapshot(ctx: Context, s: BusSetting, prev: WidgetSnapshot?, now: Long, fresh: Boolean = false): WidgetSnapshot =
        try {
            val a = Gbis.arrivals(s.stationId, fresh = fresh).firstOrNull { it.routeId == s.routeId }
            WidgetSnapshot.fromFetch(prev, s, a, now, if (a == null) "지금은 이 노선 도착 정보가 없어요" else "")
        } catch (e: Exception) {
            WidgetSnapshot.fromFetch(prev, s, null, now, "도착 정보를 불러오지 못했어요")
        }

    /**
     * AlertWorker 가 이번 주기에 이미 받아 둔 도착 목록(cache)을 재사용해 위젯 스냅샷을 만든다.
     * 같은 정류장을 두 번 요청하지 않는다 (W9). cache 에 없는 정류장만 새로 요청한다.
     */
    @Synchronized
    fun updateFromWorker(ctx: Context, p: Prefs, cache: Map<String, List<Arrival>?>, loc: Pair<Double, Double>?) {
        val app = ctx.applicationContext
        if (!hasWidgets(app)) return
        val settings = p.loadSettings()
        val now = System.currentTimeMillis()
        // v0.10.0: 시간대 밖(또는 1회 알림 없음)이면 워커가 받아 둔 도착 정보도 없으므로
        // 새 GBIS 요청·스냅샷 변경 없이 마지막 저장 스냅샷만 그린다.
        if (shouldSkipAuto(p, settings, now, manual = false)) {
            updateAllWidgets(app)
            return
        }
        // AlertWorker 가 이미 조회한 위치가 있으면 그대로 쓰고, 없으면 저장해 둔 위치만 쓴다
        val s = pickNow(p, settings, loc ?: Loc.cached(p))
        val prev = p.widgetSnapshot()
        if (s == null) {
            p.setWidgetSnapshot(null)
            updateAllWidgets(app)
            return
        }
        val snap = farSnapshot(p, s, prev, now, loc)
            ?: if (cache.containsKey(s.stationId)) {
                val list = cache[s.stationId]
                if (list == null) {
                    WidgetSnapshot.fromFetch(prev, s, null, now, "도착 정보를 불러오지 못했어요")
                } else {
                    val a = list.firstOrNull { it.routeId == s.routeId }
                    WidgetSnapshot.fromFetch(prev, s, a, now, if (a == null) "지금은 이 노선 도착 정보가 없어요" else "")
                }
            } else {
                fetchSnapshot(app, s, prev, now)
            }
        p.setWidgetSnapshot(snap)
        updateAllWidgets(app)
    }

    // ───────────────────────────── 상세 위젯 (4×2) ─────────────────────────────

    private fun isNight(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** 빈좌석 배지 색·배경: 만석(코랄) / 1~5석(앰버) / 여유(틸) / 정보 없음(중립 칩) */
    private fun applySeatStyle(
        rv: RemoteViews,
        viewId: Int,
        urgency: SeatUrgency,
        neutral: Boolean,
        night: Boolean,
        subColor: Int
    ) {
        if (neutral) {
            rv.setInt(viewId, "setBackgroundResource", if (night) R.drawable.widget_chip_dark else R.drawable.widget_chip_light)
            rv.setTextColor(viewId, subColor)
            return
        }
        when (urgency) {
            SeatUrgency.FULL -> {
                rv.setInt(viewId, "setBackgroundResource", R.drawable.widget_seat_full)
                rv.setTextColor(viewId, 0xFFFFFFFF.toInt())
            }
            SeatUrgency.LOW -> {
                rv.setInt(viewId, "setBackgroundResource", R.drawable.widget_seat_low)
                rv.setTextColor(viewId, 0xFF201500.toInt())
            }
            SeatUrgency.AVAILABLE -> {
                rv.setInt(viewId, "setBackgroundResource", R.drawable.widget_seat_ok)
                rv.setTextColor(viewId, 0xFF04211F.toInt())
            }
            SeatUrgency.UNKNOWN -> {
                rv.setInt(viewId, "setBackgroundResource", if (night) R.drawable.widget_chip_dark else R.drawable.widget_chip_light)
                rv.setTextColor(viewId, subColor)
            }
        }
    }

    fun buildDetailViews(ctx: Context, p: Prefs): RemoteViews =
        buildDetailViews(ctx, WidgetText.resolve(p.widgetSnapshot(), System.currentTimeMillis()), isNight(ctx))

    private fun buildDetailViews(ctx: Context, d: WidgetDisplay, night: Boolean): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_buseta)

        val brand = if (night) 0xFFFBBF24.toInt() else 0xFFB45309.toInt()
        val main = if (night) 0xFFFFFFFF.toInt() else 0xFF0F1A2B.toInt()
        val stationColor = if (night) 0xFFDCE7F5.toInt() else 0xFF22314A.toInt()
        val sub = if (night) 0xFF9FB0C6.toInt() else 0xFF5B6B82.toInt()
        val hint = if (night) 0xFF7C8DA6.toInt() else 0xFF7A8AA0.toInt()
        val accent = if (night) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()
        val chipText = if (night) 0xFFFBBF24.toInt() else 0xFFB45309.toInt()
        val divider = if (night) 0xFF1E2A3F.toInt() else 0xFFDCE7F2.toInt()

        rv.setInt(R.id.widget_root, "setBackgroundResource", if (night) R.drawable.widget_bg_dark else R.drawable.widget_bg_light)
        rv.setTextColor(R.id.widget_brand, brand)
        rv.setTextColor(R.id.widget_updated, sub)
        rv.setTextColor(R.id.widget_route, main)
        rv.setTextColor(R.id.widget_station, stationColor)
        rv.setTextColor(R.id.widget_next, sub)
        rv.setTextColor(R.id.widget_hint, hint)
        rv.setTextColor(R.id.widget_eta, accent)
        rv.setInt(R.id.widget_refresh, "setBackgroundResource", if (night) R.drawable.widget_btn_dark else R.drawable.widget_btn_light)
        rv.setTextColor(R.id.widget_refresh, if (night) 0xFFFFFFFF.toInt() else 0xFF0A5BC4.toInt())
        rv.setInt(R.id.widget_type, "setBackgroundResource", if (night) R.drawable.widget_chip_dark else R.drawable.widget_chip_light)
        rv.setTextColor(R.id.widget_type, chipText)
        rv.setInt(R.id.widget_divider, "setBackgroundColor", divider)

        rv.setTextViewText(R.id.widget_route, d.routeDetail)
        if (d.routeType != null) {
            rv.setViewVisibility(R.id.widget_type, View.VISIBLE)
            rv.setTextViewText(R.id.widget_type, d.routeType)
        } else {
            rv.setViewVisibility(R.id.widget_type, View.GONE)
        }
        rv.setTextViewText(R.id.widget_station, d.stationLine)

        rv.setTextViewText(R.id.widget_eta, d.etaDetail)
        rv.setTextViewTextSize(R.id.widget_eta, TypedValue.COMPLEX_UNIT_SP, d.etaDetailSizeSp)
        rv.setFloat(R.id.widget_eta, "setAlpha", d.etaAlpha)
        rv.setTextViewText(R.id.widget_updated, d.updatedDetail)
        rv.setFloat(R.id.widget_refresh, "setAlpha", if (d.refreshing) 0.5f else 1f)

        if (d.seatDetail != null || d.seatNeutral) {
            rv.setViewVisibility(R.id.widget_seat, View.VISIBLE)
            rv.setTextViewText(R.id.widget_seat, d.seatDetail ?: WidgetText.SEAT_UNKNOWN_DETAIL)
            rv.setFloat(R.id.widget_seat, "setAlpha", d.seatAlpha)
            applySeatStyle(rv, R.id.widget_seat, d.seatUrgency, d.seatNeutral, night, sub)
        } else {
            rv.setViewVisibility(R.id.widget_seat, View.GONE)
        }

        rv.setTextViewText(R.id.widget_next, d.nextLine)
        rv.setTextViewText(R.id.widget_hint, d.liveHint)
        rv.setViewVisibility(R.id.widget_hint, if (d.liveHint.isEmpty()) View.GONE else View.VISIBLE)

        bindClicks(ctx, rv, R.id.widget_refresh, ArrivalWidgetProvider::class.java, 1)
        return rv
    }

    // ───────────────────────────── 핵심 위젯 (2×1 / 3×1) ─────────────────────────────

    fun buildCompactViews(ctx: Context, p: Prefs): RemoteViews =
        buildCompactViews(ctx, WidgetText.resolve(p.widgetSnapshot(), System.currentTimeMillis()), isNight(ctx))

    private fun buildCompactViews(ctx: Context, d: WidgetDisplay, night: Boolean): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_buseta_compact)

        val main = if (night) 0xFFFFFFFF.toInt() else 0xFF0F1A2B.toInt()
        val meta = if (night) 0xFF7C8DA6.toInt() else 0xFF7A8AA0.toInt()
        val sub = if (night) 0xFF9FB0C6.toInt() else 0xFF5B6B82.toInt()
        val accent = if (night) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()

        rv.setInt(
            R.id.widget_root, "setBackgroundResource",
            if (night) R.drawable.widget_compact_bg_dark else R.drawable.widget_compact_bg_light
        )
        rv.setTextColor(R.id.compact_route, main)
        rv.setTextColor(R.id.compact_meta, meta)
        rv.setTextColor(R.id.compact_eta, accent)
        rv.setInt(R.id.compact_refresh, "setBackgroundResource", if (night) R.drawable.widget_btn_dark else R.drawable.widget_btn_light)
        rv.setTextColor(R.id.compact_refresh, if (night) 0xFFFFFFFF.toInt() else 0xFF0A5BC4.toInt())

        rv.setTextViewText(R.id.compact_route, d.routeCompact)
        rv.setTextViewText(R.id.compact_meta, d.metaCompact)
        rv.setTextViewText(R.id.compact_eta, d.etaCompact)
        rv.setTextViewTextSize(R.id.compact_eta, TypedValue.COMPLEX_UNIT_SP, d.etaCompactSizeSp)
        rv.setFloat(R.id.compact_eta, "setAlpha", d.etaAlpha)
        rv.setFloat(R.id.compact_refresh, "setAlpha", if (d.refreshing) 0.5f else 1f)

        if (d.seatCompact != null) {
            rv.setViewVisibility(R.id.compact_seat, View.VISIBLE)
            rv.setTextViewText(R.id.compact_seat, d.seatCompact)
            rv.setFloat(R.id.compact_seat, "setAlpha", d.seatAlpha)
            applySeatStyle(rv, R.id.compact_seat, d.seatUrgency, false, night, sub)
        } else {
            rv.setViewVisibility(R.id.compact_seat, View.GONE)
        }

        bindClicks(ctx, rv, R.id.compact_refresh, CompactWidgetProvider::class.java, 2)
        return rv
    }

    /** 카드 탭 → 모니터링 탭으로 앱 열기, ↻ 탭 → 그 위젯의 새로고침 broadcast */
    private fun bindClicks(ctx: Context, rv: RemoteViews, refreshId: Int, providerClass: Class<*>, requestCode: Int) {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(MainActivity.EXTRA_FROM_WIDGET, true)
            },
            flags
        )
        rv.setOnClickPendingIntent(R.id.widget_root, openIntent)
        val refreshIntent = PendingIntent.getBroadcast(
            ctx, requestCode,
            Intent(ctx, providerClass).apply { action = ArrivalWidgetProvider.ACTION_REFRESH },
            flags
        )
        rv.setOnClickPendingIntent(refreshId, refreshIntent)
    }
}
