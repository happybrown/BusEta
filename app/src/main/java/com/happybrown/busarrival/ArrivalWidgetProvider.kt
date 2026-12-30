package com.happybrown.busarrival

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.view.View
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** 홈 화면 위젯: 고정한(없으면 가장 가까운) 정류장의 다음 버스 도착 시간 */
class ArrivalWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val p = Prefs(context)
        for (id in appWidgetIds) appWidgetManager.updateAppWidget(id, WidgetUpdater.buildViews(context, p))
        WidgetUpdater.refreshAsync(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) WidgetUpdater.refreshAsync(context)
    }

    companion object {
        const val ACTION_REFRESH = "com.happybrown.busarrival.action.WIDGET_REFRESH"
    }
}

object WidgetUpdater {
    private val exec = Executors.newSingleThreadExecutor()

    fun updateAllWidgets(ctx: Context) {
        try {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ArrivalWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val p = Prefs(ctx)
            for (id in ids) mgr.updateAppWidget(id, buildViews(ctx, p))
        } catch (e: Exception) {
            // 위젯 갱신 실패는 앱 동작에 영향을 주지 않는다
        }
    }

    fun refreshAsync(ctx: Context) {
        val app = ctx.applicationContext
        exec.execute {
            try { refreshNow(app) } catch (e: Exception) { }
        }
    }

    /** 백그라운드 작업 스레드에서 호출: 위젯이 있을 때만 새로 받는다 */
    fun refreshIfPresent(ctx: Context, p: Prefs) {
        try {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ArrivalWidgetProvider::class.java))
            if (ids.isEmpty()) return
            refreshNow(ctx)
        } catch (e: Exception) { }
    }

    private fun pickSetting(settings: List<BusSetting>, loc: Pair<Double, Double>?): BusSetting? {
        val pool = settings.filter { it.enabled }.ifEmpty { settings }
        if (pool.isEmpty()) return null
        pool.firstOrNull { it.pinned }?.let { return it }
        if (loc != null) {
            val nearest = pool.filter { it.stationLat != 0.0 && it.stationLng != 0.0 }
                .minByOrNull { Loc.distanceMeters(loc.first, loc.second, it.stationLat, it.stationLng) }
            if (nearest != null) return nearest
        }
        return pool.first()
    }

    @Synchronized
    private fun refreshNow(ctx: Context) {
        val p = Prefs(ctx)
        val settings = p.loadSettings()
        val s = pickSetting(settings, Loc.last(ctx, p))
        val now = System.currentTimeMillis()
        if (s == null) {
            p.setWidgetSnapshot(null)
            updateAllWidgets(ctx)
            return
        }
        val snap = try {
            val a = Gbis.arrivals(s.stationId).firstOrNull { it.routeId == s.routeId }
            if (a == null) WidgetSnapshot.fromArrival(s, null, now, "지금은 이 노선 도착 정보가 없어요")
            else WidgetSnapshot.fromArrival(s, a, now)
        } catch (e: Exception) {
            WidgetSnapshot.fromArrival(s, null, now, "도착 정보를 불러오지 못했어요")
        }
        p.setWidgetSnapshot(snap)
        updateAllWidgets(ctx)
    }

    /** 위젯 카드 뒤에 깔 노선색 반투명 버스 실루엣 */
    private fun widgetWatermarkRes(routeTypeCd: String): Int = when (RouteVisuals.watermark(routeTypeCd).silhouette) {
        BusWatermark.COACH -> R.drawable.widget_wm_red
        BusWatermark.CITY -> when (RouteTypes.category(routeTypeCd)) {
            RouteCategory.CITY -> R.drawable.widget_wm_teal
            RouteCategory.VILLAGE -> R.drawable.widget_wm_amber
            else -> R.drawable.widget_wm_blue
        }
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

        val snap = p.widgetSnapshot()
        if (snap == null) {
            rv.setTextViewText(R.id.widget_route, "버스에타")
            rv.setTextViewText(R.id.widget_eta, "—")
            rv.setTextViewText(R.id.widget_station, "정류장을 추가하고 도착 시간을 확인하세요")
            rv.setTextViewText(R.id.widget_meta, "탭하면 앱이 열려요")
            rv.setTextViewText(R.id.widget_updated, "")
            rv.setViewVisibility(R.id.widget_type, View.GONE)
            rv.setViewVisibility(R.id.widget_seat, View.GONE)
            rv.setViewVisibility(R.id.widget_watermark, View.GONE)
        } else {
            // 노선색 반투명 버스 실루엣을 카드 뒤에 깐다
            rv.setViewVisibility(R.id.widget_watermark, View.VISIBLE)
            rv.setImageViewResource(R.id.widget_watermark, widgetWatermarkRes(snap.routeTypeCd))

            rv.setTextViewText(R.id.widget_route, (if (snap.routeNm.isEmpty()) "노선" else snap.routeNm) + "번")
            val cat = RouteTypes.label(snap.routeTypeCd)
            if (cat != null) {
                rv.setViewVisibility(R.id.widget_type, View.VISIBLE)
                rv.setTextViewText(R.id.widget_type, cat)
            } else {
                rv.setViewVisibility(R.id.widget_type, View.GONE)
            }
            if (snap.etaMin >= 0) {
                rv.setTextViewText(R.id.widget_eta, if (snap.etaMin <= 0) "곧 도착" else "${snap.etaMin}분 후")
                val meta = listOfNotNull(
                    EtaLogic.stopsLabel(snap.locationNo1),
                    snap.stationNm1.takeIf { it.isNotEmpty() }?.let { "지금 $it" },
                    if (snap.nextMin2 > 0) "다음 ${snap.nextMin2}분" else null
                ).joinToString(" · ")
                rv.setTextViewText(R.id.widget_meta, meta.ifEmpty { "실시간 도착 정보" })

                // 빈좌석 수를 도착 시간 바로 아래의 색 배지로 크게 보여 준다
                val seatUrgency = SeatLogic.urgency(snap.remainSeat1)
                rv.setViewVisibility(R.id.widget_seat, View.VISIBLE)
                rv.setTextViewText(R.id.widget_seat, SeatLogic.badgeLabel(snap.remainSeat1) ?: "좌석 정보 없음")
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
                rv.setTextViewText(R.id.widget_eta, "—")
                rv.setTextViewText(R.id.widget_meta, snap.error.ifEmpty { "도착 정보를 불러오지 못했어요" })
                rv.setViewVisibility(R.id.widget_seat, View.GONE)
            }
            val dir = if (snap.directionLabel.isNotEmpty()) " · ${snap.directionLabel}" else ""
            rv.setTextViewText(R.id.widget_station, "📍 ${snap.stationName}$dir")
            rv.setTextViewText(
                R.id.widget_updated,
                if (snap.updatedAt > 0) SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(snap.updatedAt)) + " 기준" else ""
            )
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
