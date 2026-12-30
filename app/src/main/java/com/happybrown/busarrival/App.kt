package com.happybrown.busarrival

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.NotificationCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.TimeUnit

class BusEtaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val p = Prefs(this)
        applyThemeMode(p.themeMode)
        Notify.ensureChannels(this)
        AlertWorker.ensurePeriodic(this)
    }

    companion object {
        fun applyThemeMode(mode: Int) {
            AppCompatDelegate.setDefaultNightMode(
                when (mode) {
                    1 -> AppCompatDelegate.MODE_NIGHT_NO
                    2 -> AppCompatDelegate.MODE_NIGHT_YES
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
            )
        }
    }
}

/** 설정 저장. 노선과 정류장은 앱에서 고르기 전까지 비워 둔다. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("bus_settings", Context.MODE_PRIVATE)

    /** 알림 전체 켜기/끄기 */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(v) { sp.edit().putBoolean("enabled", v).apply() }

    /** 정류장에서 반경(radiusM) 넘게 벗어나면 그날 알림을 끈다 */
    var locationOff: Boolean
        get() = sp.getBoolean("locationOff", true)
        set(v) { sp.edit().putBoolean("locationOff", v).apply() }

    /** 자동 끄기 반경(m). 0 이면 사용 안 함 */
    var radiusM: Int
        get() = GlobalSettings.clampRadius(sp.getInt("radiusM", 2000))
        set(v) { sp.edit().putInt("radiusM", GlobalSettings.clampRadius(v)).apply() }

    /** 지금 적용할 자동 끄기 반경(m). 사용 안 함이면 0 */
    val autoDisableRadiusM: Int
        get() = if (locationOff) radiusM.coerceAtLeast(300) else 0

    fun setAutoDisableRadius(meters: Int) {
        val c = GlobalSettings.clampRadius(meters)
        sp.edit().putInt("radiusM", if (c == 0) 2000 else c).putBoolean("locationOff", c > 0).apply()
    }

    /** 0 시스템 / 1 라이트 / 2 다크 */
    var themeMode: Int
        get() = sp.getInt("themeMode", 0).coerceIn(0, 2)
        set(v) { sp.edit().putInt("themeMode", v.coerceIn(0, 2)).apply() }

    /** 자동 새로고침 간격(초): 15 / 30 / 60 */
    var refreshSec: Int
        get() = GlobalSettings.clampRefresh(sp.getInt("refreshSec", 30))
        set(v) { sp.edit().putInt("refreshSec", GlobalSettings.clampRefresh(v)).apply() }

    var soundOn: Boolean
        get() = sp.getBoolean("soundOn", true)
        set(v) { sp.edit().putBoolean("soundOn", v).apply() }

    var vibrateOn: Boolean
        get() = sp.getBoolean("vibrateOn", true)
        set(v) { sp.edit().putBoolean("vibrateOn", v).apply() }

    /** 공휴일(신정·설날·추석 등)엔 알림을 쉰다 */
    var skipHolidays: Boolean
        get() = sp.getBoolean("skipHolidays", true)
        set(v) { sp.edit().putBoolean("skipHolidays", v).apply() }

    /** 앱을 열었을 때 마지막으로 확인한 위치 (백그라운드에서도 쓰려고 저장해 둔다) */
    var lastLat: Double
        get() = sp.getFloat("lastLat", 0f).toDouble()
        set(v) { sp.edit().putFloat("lastLat", v.toFloat()).apply() }

    var lastLng: Double
        get() = sp.getFloat("lastLng", 0f).toDouble()
        set(v) { sp.edit().putFloat("lastLng", v.toFloat()).apply() }

    var lastLocTime: Long
        get() = sp.getLong("lastLocTime", 0L)
        set(v) { sp.edit().putLong("lastLocTime", v).apply() }

    fun globalSettings(): GlobalSettings = GlobalSettings(
        themeMode = themeMode,
        refreshSec = refreshSec,
        locationOff = locationOff,
        radiusM = if (locationOff) radiusM else 0,
        soundOn = soundOn,
        vibrateOn = vibrateOn,
        skipHolidays = skipHolidays
    )

    fun applyGlobalSettings(g: GlobalSettings) {
        themeMode = g.themeMode
        refreshSec = g.refreshSec
        setAutoDisableRadius(if (g.locationOff) g.radiusM.coerceAtLeast(1000) else 0)
        soundOn = g.soundOn
        vibrateOn = g.vibrateOn
        skipHolidays = g.skipHolidays
    }

    /** 여러 개 설정 목록 (JSON 배열). 예전 v0.4.0 에서 올라오면 그대로 이어 읽는다. */
    fun loadSettings(): MutableList<BusSetting> {
        val raw = sp.getString("settings_v2", null)
        if (raw != null) {
            val out = ArrayList<BusSetting>()
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    try { out.add(BusSetting.fromJson(o)) } catch (e: Exception) { /* 망가진 항목은 건너뛴다 */ }
                }
            } catch (e: Exception) {
                // 망가진 목록은 빈 목록으로
            }
            return out
        }
        // 예전 한 개 설정에서 옮겨 온다
        val out = ArrayList<BusSetting>()
        val legacy = legacySetting()
        if (legacy != null) {
            out.add(legacy)
            saveSettings(out)
        }
        return out
    }

    fun saveSettings(list: List<BusSetting>) {
        val arr = JSONArray()
        for (s in list) arr.put(s.toJson())
        sp.edit().putString("settings_v2", arr.toString()).apply()
    }

    private fun legacySetting(): BusSetting? {
        val sid = sp.getString("stationId", "") ?: ""
        val rid = sp.getString("routeId", "") ?: ""
        if (sid.isEmpty() || rid.isEmpty()) return null
        return BusSetting(
            id = BusSetting.newId(),
            routeId = rid,
            routeNm = sp.getString("routeNm", "") ?: "",
            directionLabel = sp.getString("directionLabel", "") ?: "",
            stationId = sid,
            stationName = sp.getString("stationName", "") ?: "",
            stationLat = 0.0,
            stationLng = 0.0,
            days = sp.getString("days", "2,3,4,5,6") ?: "2,3,4,5,6",
            startMin = sp.getInt("startMin", 7 * 60),
            endMin = sp.getInt("endMin", 9 * 60),
            alertMins = (sp.getString("alertMins", "20,15") ?: "20,15")
                .split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }.toSet(),
            enabled = true
        )
    }

    /** 설정 하나의 오늘 상태: date·veh·alerted(보낸 기준)·skipDate(오늘만 건너뜀)·done(오늘 끔) */
    fun stateOf(id: String): JSONObject {
        val all = try { JSONObject(sp.getString("setting_state", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        val o = all.optJSONObject(id)
        return if (o == null) JSONObject() else JSONObject(o.toString())
    }

    fun putState(id: String, o: JSONObject) {
        val all = try { JSONObject(sp.getString("setting_state", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        all.put(id, o)
        sp.edit().putString("setting_state", all.toString()).apply()
    }

    /** 지금 1회 알림 목록 */
    fun oneOffs(): List<OneOff> {
        val raw = sp.getString("oneoff_v1", null) ?: return emptyList()
        val out = ArrayList<OneOff>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                try { out.add(OneOff.fromJson(o)) } catch (e: Exception) { }
            }
        } catch (e: Exception) { }
        return out
    }

    fun putOneOffs(list: List<OneOff>) {
        val arr = JSONArray()
        for (o in list) arr.put(o.toJson())
        sp.edit().putString("oneoff_v1", arr.toString()).apply()
    }

    fun addOneOff(o: OneOff) {
        val now = System.currentTimeMillis()
        val kept = oneOffs().filter { OneOffLogic.isActive(it, now) }
        putOneOffs(OneOffLogic.merge(kept, o))
    }

    /** 위젯이 마지막으로 받은 도착 정보 */
    fun widgetSnapshot(): WidgetSnapshot? {
        val raw = sp.getString("widget_v1", null) ?: return null
        return try { WidgetSnapshot.fromJson(JSONObject(raw)) } catch (e: Exception) { null }
    }

    fun setWidgetSnapshot(s: WidgetSnapshot?) {
        if (s == null) sp.edit().remove("widget_v1").apply()
        else sp.edit().putString("widget_v1", s.toJson().toString()).apply()
    }
}

/** 도착 알림 띄우기 (알림 채널·소리·진동 설정 반영) */
object Notify {
    private const val CHANNEL = "bus_alerts"
    private const val CHANNEL_NOVIBE = "bus_alerts_novibe"
    private const val AMBER = 0xFFF59E0B.toInt()

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            val ch = NotificationChannel(CHANNEL, "버스 도착 알림", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "출퇴근 시간대 버스가 도착하기 전에 알려주는 알림"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 220, 140, 220)
                enableLights(true)
                lightColor = AMBER
            }
            nm.createNotificationChannel(ch)
        }
        if (nm.getNotificationChannel(CHANNEL_NOVIBE) == null) {
            val ch = NotificationChannel(CHANNEL_NOVIBE, "버스 도착 알림 (진동 없음)", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "소리만 울리는 버스 도착 알림"
                enableVibration(false)
                enableLights(true)
                lightColor = AMBER
            }
            nm.createNotificationChannel(ch)
        }
    }

    fun alert(
        ctx: Context,
        p: Prefs,
        s: BusSetting,
        a: Arrival,
        threshold: Int = 0,
        oneOff: Boolean = false
    ) {
        ensureChannels(ctx)
        val etaShort = when {
            a.predictTime1 < 0 -> null
            a.predictTime1 <= 0 -> "곧 도착"
            else -> "${a.predictTime1}분 후"
        }
        val seatTitle = SeatLogic.notificationLabel(a.remainSeat1)
        val head = listOfNotNull(etaShort, seatTitle).joinToString(" · ")
            .ifEmpty { EtaLogic.summary(a.predictTime1) }
        val title = if (oneOff) "🔔 1회 알림 · ${s.routeNm}번 · $head" else "${s.routeNm}번 버스 · $head"
        val text = buildString {
            if (threshold > 0) append("${threshold}분 전 알림").append(if (oneOff) " (1회)" else "").append(" · ")
            SeatLogic.detailLabel(a.remainSeat1)?.let { append(it).append(" · ") }
            append(s.stationName)
            if (s.directionLabel.isNotEmpty()) append(" · ").append(s.directionLabel)
            EtaLogic.stopsLabel(a.locationNo1)?.let { append(" · ").append(it) }
            if (a.stationNm1.isNotEmpty()) append(" · 지금 ").append(a.stationNm1)
            if (a.endBus1) append(" · 막차")
            if (a.predictTime2 > 0) {
                append(" · 다음 버스 ").append(a.predictTime2).append("분")
                SeatLogic.notificationLabel(a.remainSeat2)?.let { append("(").append(it).append(")") }
            }
        }
        val idBase = s.id.hashCode()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        val contentIntent = PendingIntent.getActivity(
            ctx, idBase + 3,
            Intent(ctx, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("settingId", s.id)
            },
            flags
        )
        val todayOffIntent = PendingIntent.getBroadcast(
            ctx, idBase + 1,
            Intent(ctx, AlertActionReceiver::class.java).apply {
                action = AlertActionReceiver.ACTION_TODAY_OFF
                putExtra(AlertActionReceiver.EXTRA_SETTING_ID, s.id)
            },
            flags
        )
        val refreshIntent = PendingIntent.getBroadcast(
            ctx, idBase + 2,
            Intent(ctx, AlertActionReceiver::class.java).apply {
                action = AlertActionReceiver.ACTION_REFRESH
                putExtra(AlertActionReceiver.EXTRA_SETTING_ID, s.id)
            },
            flags
        )

        val channel = if (p.soundOn && !p.vibrateOn) CHANNEL_NOVIBE else CHANNEL
        val b = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_bus)
            .setColor(AMBER)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .setContentIntent(contentIntent)
            .addAction(0, "오늘 알림 끄기", todayOffIntent)
            .addAction(0, "새로고침", refreshIntent)
        if (!p.soundOn) b.setSilent(true)

        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(s.id.hashCode(), b.build())
        } catch (e: SecurityException) {
            // 알림 권한이 없으면 조용히 넘어간다
        }
    }
}

/** 알림 안의 동작 버튼: 오늘 알림 끄기 / 지금 새로고침 */
class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.action ?: return
        val settingId = intent.getStringExtra(EXTRA_SETTING_ID) ?: return
        when (action) {
            ACTION_TODAY_OFF -> {
                val p = Prefs(ctx)
                val st = p.stateOf(settingId)
                ScheduleLogic.markDoneToday(st, ScheduleLogic.dateKey(Calendar.getInstance()))
                p.putState(settingId, st)
                (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(settingId.hashCode())
            }
            ACTION_REFRESH -> {
                val pending = goAsync()
                Thread {
                    try {
                        val p = Prefs(ctx)
                        val s = p.loadSettings().firstOrNull { it.id == settingId }
                        if (s != null) {
                            val a = Gbis.arrivals(s.stationId).firstOrNull { it.routeId == s.routeId }
                            if (a != null) {
                                Notify.alert(ctx, p, s, a)
                                p.setWidgetSnapshot(WidgetSnapshot.fromArrival(s, a, System.currentTimeMillis()))
                                WidgetUpdater.updateAllWidgets(ctx)
                            }
                        }
                    } catch (e: Exception) {
                        // 새로고침 실패는 알림을 그대로 둔다
                    } finally {
                        pending.finish()
                    }
                }.start()
            }
        }
    }

    companion object {
        const val ACTION_TODAY_OFF = "com.happybrown.busarrival.action.TODAY_OFF"
        const val ACTION_REFRESH = "com.happybrown.busarrival.action.REFRESH_NOW"
        const val EXTRA_SETTING_ID = "settingId"
    }
}

/** 출퇴근 시간대와 1회 알림을 확인하는 백그라운드 작업 (설정 여러 개를 차례로 본다) */
class AlertWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val p = Prefs(applicationContext)
        if (!p.enabled) {
            WidgetUpdater.refreshIfPresent(applicationContext, p)
            return Result.success()
        }
        val now = Calendar.getInstance()
        val nowMs = now.timeInMillis
        val today = ScheduleLogic.dateKey(now)
        val minuteOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val dow = now.get(Calendar.DAY_OF_WEEK)
        val holidayRest = p.skipHolidays && Holidays.isHoliday(today)
        val settings = p.loadSettings()
        val loc = if (p.locationOff) Loc.last(applicationContext, p) else null
        val cache = HashMap<String, List<Arrival>?>()

        var anyActive = false
        var fast = false

        val allOneOffs = p.oneOffs()
        val activeOneOffs = allOneOffs.filter { OneOffLogic.isActive(it, nowMs) }.toMutableList()
        var oneOffDirty = activeOneOffs.size != allOneOffs.size

        for (s in settings) {
            if (!s.enabled) continue
            val st = p.stateOf(s.id)
            val myOneOffs = activeOneOffs.filter { it.settingId == s.id }
            val inWin = !holidayRest && ScheduleLogic.isInWindow(s.days, s.startMin, s.endMin, dow, minuteOfDay)
            if (!inWin && myOneOffs.isEmpty()) continue
            if (inWin && myOneOffs.isEmpty() && ScheduleLogic.isRestingToday(st, today)) continue
            anyActive = true

            val list = cache.getOrPut(s.stationId) {
                try { Gbis.arrivals(s.stationId) } catch (e: Exception) { null }
            }
            if (list == null) {
                fast = true
                continue
            }
            val arrival = list.firstOrNull { it.routeId == s.routeId }

            // ── 지금 1회 알림 ──
            if (myOneOffs.isNotEmpty()) {
                if (arrival != null) {
                    val hit = myOneOffs
                        .filter { OneOffLogic.shouldFire(it, arrival.predictTime1, nowMs) }
                        .minByOrNull { it.thresholdMin }
                    if (hit != null) {
                        Notify.alert(applicationContext, p, s, arrival, hit.thresholdMin, oneOff = true)
                        activeOneOffs.remove(hit)
                        oneOffDirty = true
                    }
                }
                if (activeOneOffs.any { it.settingId == s.id }) fast = true
            }

            if (!inWin || arrival == null) continue
            if (ScheduleLogic.isRestingToday(st, today)) continue

            // 정류장에서 반경 밖으로 벗어났으면 그날은 이 설정의 알림을 끈다
            if (p.locationOff && loc != null && s.stationLat != 0.0 && s.stationLng != 0.0) {
                val dist = Loc.distanceMeters(loc.first, loc.second, s.stationLat, s.stationLng)
                if (dist > p.radiusM) {
                    val st2 = p.stateOf(s.id)
                    ScheduleLogic.markDoneToday(st2, today)
                    p.putState(s.id, st2)
                    continue
                }
            }

            val outcome = AlertLogic.evaluate(
                p.stateOf(s.id), today, s.enabled, arrival.vehId1, s.alertMins, arrival.predictTime1
            )
            p.putState(s.id, outcome.state)
            if (outcome.fireThreshold != null) {
                Notify.alert(applicationContext, p, s, arrival, outcome.fireThreshold)
            }

            val near = (s.alertMins.maxOrNull() ?: 20) + 5
            if (arrival.predictTime1 in 1..near) fast = true
        }

        if (oneOffDirty) p.putOneOffs(activeOneOffs)
        val pendingOneOff = activeOneOffs.isNotEmpty()

        // 시간대 안에 설정이 있거나 1회 알림이 남아 있으면 가까우면 1분 뒤, 아니면 3분 뒤에 다시 본다
        if (anyActive || pendingOneOff) {
            WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                "fast",
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<AlertWorker>()
                    .setInitialDelay(if (fast || pendingOneOff) 1L else 3L, TimeUnit.MINUTES)
                    .build()
            )
        }

        // 홈 화면 위젯이 있으면 최신 도착 정보로 갱신
        WidgetUpdater.refreshIfPresent(applicationContext, p)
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

        /** 앱에서 1회 알림을 걸었을 때 바로 한 번 확인 */
        fun runNow(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "fast",
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<AlertWorker>().build()
            )
        }
    }
}
