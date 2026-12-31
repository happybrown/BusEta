package com.happybrown.busarrival

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Google Play 서비스가 보내는 지오펜스 이벤트(정류장 반경 진입·이탈)를 받는다 (v0.9.0 ~ v0.10.0).
 * - EXIT: 오늘 이탈 상태(exitedIds)에 그 정류장을 더하고, 떠 있던 도착 알림을 닫고,
 *   그 정류장의 지오펜스를 즉시 내린다(남은 정류장만 다시 등록).
 * - ENTER: 이탈 상태에서 빼서 다음 주기부터 다시 알리게 한다.
 */
class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = try {
            GeofencingEvent.fromIntent(intent)
        } catch (e: Exception) {
            null
        } ?: return
        if (event.hasError()) return
        val transition = when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_EXIT -> GeofenceLogic.Transition.EXIT
            Geofence.GEOFENCE_TRANSITION_ENTER -> GeofenceLogic.Transition.ENTER
            else -> return
        }
        val settingIds = event.triggeringGeofences
            ?.mapNotNull { GeofenceLogic.settingIdFrom(it.requestId) }
            ?: return
        if (settingIds.isEmpty()) return

        val prefs = Prefs(context)
        val today = ScheduleLogic.dateKey(Calendar.getInstance())
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        var anyExit = false
        for (id in settingIds) {
            prefs.applyGeofenceEvent(id, transition, today)
            if (transition == GeofenceLogic.Transition.EXIT) {
                anyExit = true
                // 반경 밖으로 나갔으니 떠 있는 도착 알림은 더 의미가 없다 — 바로 닫는다
                try {
                    nm?.cancel(AlertChannelPolicy.notificationId(id))
                } catch (e: Exception) {
                    // 알림 서비스를 못 쓰면 이탈 상태 기록만 남긴다
                }
            }
        }
        if (anyExit) {
            // 반경 밖으로 나간 정류장은 지오펜스에서도 즉시 빼서 그 시간대 동안 다시 울리지 않게 한다
            val pending = goAsync()
            val finished = AtomicBoolean(false)
            val handler = Handler(Looper.getMainLooper())
            val timeout = Runnable { finishOnce(pending, finished) }
            handler.postDelayed(timeout, 8_000L)
            try {
                // EXIT 는 강제로 다시 맞춘다 (v0.11.0)
                GeofenceManager.sync(context.applicationContext, force = true) {
                    handler.removeCallbacks(timeout)
                    finishOnce(pending, finished)
                }
            } catch (e: Exception) {
                handler.removeCallbacks(timeout)
                finishOnce(pending, finished)
            }
        }
    }

    private fun finishOnce(pending: BroadcastReceiver.PendingResult, finished: AtomicBoolean) {
        if (finished.compareAndSet(false, true)) {
            try { pending.finish() } catch (e: Exception) { }
        }
    }

    companion object {
        const val ACTION_GEOFENCE = "com.brown.buseta.action.GEOFENCE"
    }
}
