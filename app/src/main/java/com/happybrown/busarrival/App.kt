package com.happybrown.busarrival

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.app.NotificationCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

/** 설정 저장. 노선과 정류장은 앱에서 고르기 전까지 비워 둔다. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("bus_settings", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(v) { sp.edit().putBoolean("enabled", v).apply() }

    var routeId: String
        get() = sp.getString("routeId", "") ?: ""
        set(v) { sp.edit().putString("routeId", v).apply() }

    var routeNm: String
        get() = sp.getString("routeNm", "") ?: ""
        set(v) { sp.edit().putString("routeNm", v).apply() }

    var stationId: String
        get() = sp.getString("stationId", "") ?: ""
        set(v) { sp.edit().putString("stationId", v).apply() }

    var stationName: String
        get() = sp.getString("stationName", "") ?: ""
        set(v) { sp.edit().putString("stationName", v).apply() }

    var directionLabel: String
        get() = sp.getString("directionLabel", "") ?: ""
        set(v) { sp.edit().putString("directionLabel", v).apply() }

    /** 분 단위 (06:00 = 360) */
    var startMin: Int
        get() = sp.getInt("startMin", 7 * 60)
        set(v) { sp.edit().putInt("startMin", v).apply() }

    var endMin: Int
        get() = sp.getInt("endMin", 9 * 60)
        set(v) { sp.edit().putInt("endMin", v).apply() }

    /** 요일: Calendar.DAY_OF_WEEK 값(1=일 … 7=토)을 쉼표로. 기본 월~금 */
    var days: String
        get() = sp.getString("days", "2,3,4,5,6") ?: "2,3,4,5,6"
        set(v) { sp.edit().putString("days", v).apply() }

    /** 알림 기준(분). 30·20·15·10·5분 중 여러 개 고를 수 있다. 기본 20·15분. */
    var alertMins: Set<Int>
        get() = (sp.getString("alertMins", "20,15") ?: "20,15")
            .split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }.toSet()
        set(v) { sp.edit().putString("alertMins", v.sortedDescending().joinToString(",")).apply() }

    fun inWindow(cal: Calendar): Boolean {
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        if (!days.split(",").contains(dow.toString())) return false
        val m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return m in startMin until endMin
    }

    // 같은 날 같은 버스에 같은 알림을 두 번 보내지 않기 위한 기록
    var alertDate: String
        get() = sp.getString("alertDate", "") ?: ""
        set(v) { sp.edit().putString("alertDate", v).apply() }

    var alertVeh: String
        get() = sp.getString("alertVeh", "") ?: ""
        set(v) { sp.edit().putString("alertVeh", v).apply() }

    /** 이 버스·이 날에 이미 보낸 알림 기준(분) */
    var alertedMins: Set<Int>
        get() = (sp.getString("alertedMins", "") ?: "")
            .split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
        set(v) { sp.edit().putString("alertedMins", v.joinToString(",")).apply() }
}

/** 알림 띄우기 */
object Notify {
    private const val CHANNEL = "bus_alerts"

    private fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "버스 도착 알림", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    fun alert(ctx: Context, p: Prefs, a: Arrival, threshold: Int = 0) {
        ensureChannel(ctx)
        val eta = if (a.predictTime1 <= 0) "곧 도착" else "${a.predictTime1}분 후 도착"
        val title = "${p.routeNm}번 버스 $eta"
        val text = buildString {
            if (threshold > 0) append("${threshold}분 전 알림 · ")
            append(p.stationName)
            if (p.directionLabel.isNotEmpty()) append(" · ").append(p.directionLabel)
            if (a.stationNm1.isNotEmpty()) append(" · 지금 ").append(a.stationNm1)
            if (a.locationNo1 > 0) append(" (").append(a.locationNo1).append("정류장 전)")
            if (a.plateNo1.isNotEmpty()) append(" · ").append(a.plateNo1)
            if (a.predictTime2 > 0) append(" · 다음 버스 ").append(a.predictTime2).append("분")
        }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(1, n)
    }

    /** 고른 기준(예: 20·15·10분)을 새로 넘었으면 알림을 띄운다 */
    fun maybeAlert(ctx: Context, p: Prefs, a: Arrival, now: Calendar): Boolean {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(now.time)
        if (p.alertDate != date || p.alertVeh != a.vehId1) {
            p.alertDate = date
            p.alertVeh = a.vehId1
            p.alertedMins = emptySet()
        }
        val t = a.predictTime1
        if (t < 0) return false
        val mins = p.alertMins
        if (mins.isEmpty()) return false
        val alerted = p.alertedMins
        val crossed = mins.filter { it >= t }
        val fresh = crossed.filter { it !in alerted }
        if (fresh.isEmpty()) return false
        // 여러 기준을 한 번에 넘었으면 가장 임박한 기준으로 한 번만 알린다
        val chosen = fresh.min()
        p.alertedMins = alerted + crossed
        alert(ctx, p, a, chosen)
        return true
    }
}

/** 출퇴근 시간대에만 도착 정보를 확인하는 백그라운드 작업 */
class AlertWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val p = Prefs(applicationContext)
        if (!p.enabled || p.routeId.isEmpty() || p.stationId.isEmpty()) return Result.success()

        val now = Calendar.getInstance()
        if (!p.inWindow(now)) return Result.success()

        val arrival = try {
            Gbis.arrivals(p.stationId).firstOrNull { it.routeId == p.routeId }
        } catch (e: Exception) {
            return Result.retry()
        } ?: return Result.success()

        Notify.maybeAlert(applicationContext, p, arrival, now)

        // 버스가 가까우면 1분 뒤, 아니면 3분 뒤에 다시 본다 (출퇴근 시간대 동안만 이어짐)
        val near = (p.alertMins.maxOrNull() ?: 20) + 5
        val delayMin = if (arrival.predictTime1 in 1..near) 1L else 3L
        WorkManager.getInstance(applicationContext).enqueueUniqueWork(
            "fast",
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<AlertWorker>()
                .setInitialDelay(delayMin, TimeUnit.MINUTES)
                .build()
        )
        return Result.success()
    }

    companion object {
        fun ensurePeriodic(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "periodic",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES).build()
            )
        }
    }
}
