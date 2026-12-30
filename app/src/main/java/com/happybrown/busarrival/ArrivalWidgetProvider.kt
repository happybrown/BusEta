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
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** 홈 화면 위젯: 지금 시간대에 맞는(없으면 고정·가까운·첫) 정류장의 다음 버스 도착 시간. 선택 로직은 StopSelector 하나를 앱과 함께 쓴다. */
class ArrivalWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.updateAllWidgets(context)
        WidgetUpdater.enqueueRefresh(context, showRefreshing = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            WidgetUpdater.onRefreshTap(context)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.happybrown.busarrival.action.WIDGET_REFRESH"
    }
}

/** 위젯 새로고침 버튼: WorkManager OneTime 작업으로 HTTP 를 마저 끝낸다 */
class WidgetRefreshWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        try {
            WidgetUpdater.refreshNow(applicationContext)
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

    // 화면 갱신(binder 호출)을 메인 스레드 밖에서 처리하기 위한 실행기
    private val exec = Executors.newSingleThreadExecutor()

    @Volatile
    private var lastTapAt = 0L

    private fun widgetIds(ctx: Context): IntArray = try {
        val mgr = AppWidgetManager.getInstance(ctx)
        mgr.getAppWidgetIds(ComponentName(ctx, ArrivalWidgetProvider::class.java))
    } catch (e: Exception) {
        IntArray(0)
    }

    fun hasWidgets(ctx: Context): Boolean = widgetIds(ctx).isNotEmpty()

    fun updateAllWidgets(ctx: Context) {
        try {
            val ids = widgetIds(ctx)
            if (ids.isEmpty()) return
            val mgr = AppWidgetManager.getInstance(ctx)
            val p = Prefs(ctx)
            val views = buildViews(ctx, p)
            for (id in ids) mgr.updateAppWidget(id, views)
        } catch (e: Exception) {
            // 위젯 갱신 실패는 앱 동작에 영향을 주지 않는다
        }
    }

    /** 메인 스레드에서 위젯 binder 호출을 하지 않도록 백그라운드에서 그린다 */
    fun updateAllWidgetsAsync(ctx: Context) {
        val app = ctx.applicationContext
        try {
            exec.execute { updateAllWidgets(app) }
        } catch (e: Exception) {
            // 실행기가 종료된 경우 등은 무시
        }
    }

    /** 탭 즉시: 마지막 정상값은 그대로 두고 '↻ 갱신 중…' 상태로 먼저 그린다 */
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
        enqueueRefresh(app, showRefreshing = false)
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
    fun enqueueRefresh(ctx: Context, showRefreshing: Boolean = true) {
        val app = ctx.applicationContext
        if (!hasWidgets(app)) return
        if (showRefreshing) markRefreshing(app, System.currentTimeMillis())
        try {
            val req = OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build()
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

    @Synchronized
    fun refreshNow(ctx: Context) {
        val app = ctx.applicationContext
        val p = Prefs(app)
        val settings = p.loadSettings()
        // 위젯 갱신은 백그라운드에서 돌므로 LocationManager 를 부르지 않고 저장해 둔 위치만 쓴다
        val s = pickNow(p, settings, Loc.cached(p))
        val now = System.currentTimeMillis()
        val prev = p.widgetSnapshot()
        if (s == null) {
            p.setWidgetSnapshot(null)
            updateAllWidgets(app)
            return
        }
        val snap = fetchSnapshot(app, s, prev, now)
        p.setWidgetSnapshot(snap)
        updateAllWidgets(app)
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

    private fun fetchSnapshot(ctx: Context, s: BusSetting, prev: WidgetSnapshot?, now: Long): WidgetSnapshot =
        try {
            val a = Gbis.arrivals(s.stationId).firstOrNull { it.routeId == s.routeId }
            WidgetSnapshot.fromFetch(prev, s, a, now, if (a == null) "지금은 이 노선 도착 정보가 없어요" else "")
        } catch (e: Exception) {
            WidgetSnapshot.fromFetch(prev, s, null, now, "도착 정보를 불러오지 못했어요")
        }

    /**
     * AlertWorker 가 이번 주기에 이미 받아 둔 도착 목록(cache)을 재사용해 위젯 스냅샷을 만든다.
     * 같은 정류장을 두 번 요청하지 않는다 (W9). cache 에 없는 정류장만 새로 요청한다.
     */
    fun updateFromWorker(ctx: Context, p: Prefs, cache: Map<String, List<Arrival>?>, loc: Pair<Double, Double>?) {
        val app = ctx.applicationContext
        if (!hasWidgets(app)) return
        val settings = p.loadSettings()
        // AlertWorker 가 이미 조회한 위치가 있으면 그대로 쓰고, 없으면 저장해 둔 위치만 쓴다
        val s = pickNow(p, settings, loc ?: Loc.cached(p))
        val now = System.currentTimeMillis()
        val prev = p.widgetSnapshot()
        if (s == null) {
            p.setWidgetSnapshot(null)
            updateAllWidgets(app)
            return
        }
        val snap = if (cache.containsKey(s.stationId)) {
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

    fun buildViews(ctx: Context, p: Prefs): RemoteViews {
        val night = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val rv = RemoteViews(ctx.packageName, R.layout.widget_buseta)

        val brand = if (night) 0xFFFBBF24.toInt() else 0xFFB45309.toInt()
        val main = if (night) 0xFFF5F8FC.toInt() else 0xFF0F1A2B.toInt()
        val sub = if (night) 0xFF9FB0C6.toInt() else 0xFF5B6B82.toInt()
        val accent = if (night) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()
        val chipText = if (night) 0xFFFBBF24.toInt() else 0xFFB45309.toInt()

        rv.setInt(R.id.widget_root, "setBackgroundResource", if (night) R.drawable.widget_bg_dark else R.drawable.widget_bg_light)
        rv.setTextColor(R.id.widget_brand, brand)
        rv.setTextColor(R.id.widget_updated, sub)
        rv.setTextColor(R.id.widget_route, main)
        rv.setTextColor(R.id.widget_station, if (night) 0xFFDCE7F5.toInt() else 0xFF22314A.toInt())
        rv.setTextColor(R.id.widget_meta, sub)
        rv.setTextColor(R.id.widget_eta, accent)
        rv.setInt(R.id.widget_refresh, "setBackgroundResource", if (night) R.drawable.widget_btn_dark else R.drawable.widget_btn_light)
        rv.setTextColor(R.id.widget_refresh, if (night) 0xFFFFFFFF.toInt() else 0xFF0A5BC4.toInt())
        rv.setInt(R.id.widget_type, "setBackgroundResource", if (night) R.drawable.widget_chip_dark else R.drawable.widget_chip_light)
        rv.setTextColor(R.id.widget_type, chipText)

        val now = System.currentTimeMillis()
        val snap = p.widgetSnapshot()
        if (snap == null) {
            rv.setTextViewText(R.id.widget_route, "버스에타")
            rv.setTextViewTextSize(R.id.widget_eta, TypedValue.COMPLEX_UNIT_SP, 26f)
            rv.setFloat(R.id.widget_eta, "setAlpha", 1f)
            rv.setTextViewText(R.id.widget_eta, "—")
            rv.setTextViewText(R.id.widget_station, "정류장을 추가하고 도착 시간을 확인하세요")
            rv.setTextViewText(R.id.widget_meta, "탭하면 앱이 열려요")
            rv.setTextViewText(R.id.widget_updated, "")
            rv.setTextViewText(R.id.widget_refresh, "↻ 갱신")
            rv.setViewVisibility(R.id.widget_type, View.GONE)
            rv.setViewVisibility(R.id.widget_seat, View.GONE)
        } else {
            rv.setTextViewText(R.id.widget_route, (if (snap.routeNm.isEmpty()) "노선" else snap.routeNm) + "번")
            val cat = RouteTypes.label(snap.routeTypeCd)
            if (cat != null) {
                rv.setViewVisibility(R.id.widget_type, View.VISIBLE)
                rv.setTextViewText(R.id.widget_type, cat)
            } else {
                rv.setViewVisibility(R.id.widget_type, View.GONE)
            }

            val status = EtaLogic.statusForKey(snap.status)
            val hasLive = snap.etaMin >= 0
            val hasLastGood = !hasLive && snap.lastGoodEtaMin >= 0
            val showEta = when {
                hasLive -> snap.etaMin
                hasLastGood -> snap.lastGoodEtaMin
                else -> -1
            }
            val dimmed = snap.refreshing || snap.error.isNotEmpty() || !hasLive

            if (showEta >= 0) {
                // 도착 예정값 표시 (실패·PASS 뒤에는 마지막 정상값을 흐리게 + 나이/상태 문구)
                rv.setTextViewText(R.id.widget_eta, if (showEta <= 0) "곧 도착" else "${showEta}분 후")
                rv.setTextViewTextSize(R.id.widget_eta, TypedValue.COMPLEX_UNIT_SP, 26f)
                rv.setFloat(R.id.widget_eta, "setAlpha", if (dimmed) 0.55f else 1f)

                val meta = when {
                    snap.refreshing -> "갱신 중…"
                    snap.error.isNotEmpty() -> listOfNotNull(
                        EtaLogic.ageLabel(snap.lastGoodAt, now).ifEmpty { null },
                        if (snap.error.contains("반경 밖")) snap.error else "갱신 실패 · ↻ 재시도"
                    ).joinToString(" · ")
                    !hasLive -> listOfNotNull(
                        EtaLogic.ageLabel(snap.lastGoodAt, now).ifEmpty { null },
                        status.badge.ifEmpty { "확인 중" }
                    ).joinToString(" · ")
                    else -> listOfNotNull(
                        EtaLogic.stopsLabel(snap.locationNo1),
                        snap.stationNm1.takeIf { it.isNotEmpty() }?.let { "지금 $it" },
                        if (snap.nextMin2 > 0) "다음 ${snap.nextMin2}분" else null
                    ).joinToString(" · ").ifEmpty { "실시간 도착 정보" }
                }
                rv.setTextViewText(R.id.widget_meta, meta)

                val seatVal = if (hasLive) snap.remainSeat1 else snap.lastGoodRemainSeat1
                if (seatVal >= 0) {
                    val seatUrgency = SeatLogic.urgency(seatVal)
                    rv.setViewVisibility(R.id.widget_seat, View.VISIBLE)
                    rv.setTextViewText(R.id.widget_seat, SeatLogic.badgeLabel(seatVal) ?: "좌석 정보 없음")
                    rv.setFloat(R.id.widget_seat, "setAlpha", if (dimmed) 0.55f else 1f)
                    when (seatUrgency) {
                        SeatUrgency.FULL -> {
                            rv.setInt(R.id.widget_seat, "setBackgroundResource", R.drawable.widget_seat_full)
                            rv.setTextColor(R.id.widget_seat, 0xFFFFFFFF.toInt())
                        }
                        SeatUrgency.LOW -> {
                            rv.setInt(R.id.widget_seat, "setBackgroundResource", R.drawable.widget_seat_low)
                            rv.setTextColor(R.id.widget_seat, 0xFF201500.toInt())
                        }
                        SeatUrgency.AVAILABLE -> {
                            rv.setInt(R.id.widget_seat, "setBackgroundResource", R.drawable.widget_seat_ok)
                            rv.setTextColor(R.id.widget_seat, 0xFF04211F.toInt())
                        }
                        SeatUrgency.UNKNOWN -> {
                            rv.setInt(
                                R.id.widget_seat, "setBackgroundResource",
                                if (night) R.drawable.widget_chip_dark else R.drawable.widget_chip_light
                            )
                            rv.setTextColor(R.id.widget_seat, sub)
                        }
                    }
                } else {
                    rv.setViewVisibility(R.id.widget_seat, View.GONE)
                }
            } else if (snap.error.isEmpty() && !status.isRun) {
                // PASS / STOP / WAIT / PENDING : 지난 정상값이 없을 때도 상태를 정상 표시한다 (W3)
                rv.setTextViewText(R.id.widget_eta, status.headline)
                rv.setTextViewTextSize(R.id.widget_eta, TypedValue.COMPLEX_UNIT_SP, 17f)
                rv.setFloat(R.id.widget_eta, "setAlpha", if (snap.refreshing) 0.55f else 1f)
                rv.setTextViewText(R.id.widget_meta, status.hint)
                rv.setViewVisibility(R.id.widget_seat, View.GONE)
            } else if (snap.refreshing) {
                rv.setTextViewText(R.id.widget_eta, "…")
                rv.setTextViewTextSize(R.id.widget_eta, TypedValue.COMPLEX_UNIT_SP, 26f)
                rv.setFloat(R.id.widget_eta, "setAlpha", 0.55f)
                rv.setTextViewText(R.id.widget_meta, "갱신 중…")
                rv.setViewVisibility(R.id.widget_seat, View.GONE)
            } else {
                rv.setTextViewText(R.id.widget_eta, "—")
                rv.setTextViewTextSize(R.id.widget_eta, TypedValue.COMPLEX_UNIT_SP, 26f)
                rv.setFloat(R.id.widget_eta, "setAlpha", 1f)
                rv.setTextViewText(R.id.widget_meta, snap.error.ifEmpty { "도착 정보를 불러오지 못했어요" })
                rv.setViewVisibility(R.id.widget_seat, View.GONE)
            }

            val dir = if (snap.directionLabel.isNotEmpty()) " · ${snap.directionLabel}" else ""
            rv.setTextViewText(R.id.widget_station, "📍 ${snap.stationName}$dir")
            rv.setTextViewText(
                R.id.widget_updated,
                when {
                    snap.refreshing -> "↻ 갱신 중…"
                    snap.updatedAt > 0 -> SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(snap.updatedAt)) + " 기준"
                    else -> ""
                }
            )
            rv.setTextViewText(R.id.widget_refresh, if (snap.refreshing) "갱신 중" else "↻ 갱신")
        }

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            flags
        )
        rv.setOnClickPendingIntent(R.id.widget_root, openIntent)
        val refreshIntent = PendingIntent.getBroadcast(
            ctx, 1,
            Intent(ctx, ArrivalWidgetProvider::class.java).apply { action = ArrivalWidgetProvider.ACTION_REFRESH },
            flags
        )
        rv.setOnClickPendingIntent(R.id.widget_refresh, refreshIntent)
        return rv
    }
}
