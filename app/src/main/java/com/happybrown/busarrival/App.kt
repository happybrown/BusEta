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
import androidx.work.workDataOf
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
        // 앱이 window-start 로 깨어난 직후라면 그 작업을 취소하지 않도록 이미 있으면 그대로 둔다
        AlertWorker.armNextWindow(this, keepExisting = true)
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

    /** 정류장에서 반경(radiusM) 넘게 벗어나면 그 주기 알림을 쉰다 (안으로 들어오면 바로 다시 알린다) */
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

    /** 진동을 더 길고 강하게 울리기 (기본 false) */
    var strongVibe: Boolean
        get() = sp.getBoolean("strongVibe", false)
        set(v) { sp.edit().putBoolean("strongVibe", v).apply() }

    /** 음성 안내: 도착 알림과 함께 미리 녹음한 음성 클립을 재생 (기본 false — 기존 사용자가 놀라지 않게) */
    var ttsOn: Boolean
        get() = sp.getBoolean("ttsOn", false)
        set(v) { sp.edit().putBoolean("ttsOn", v).apply() }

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

    /** 앱에서 마지막으로 도착판에 보여 준(선택한) 설정 id. 위젯이 같은 정류장을 유지하는 데 쓴다. */
    var lastHeroSettingId: String
        get() = sp.getString("lastHeroSettingId", "") ?: ""
        set(v) { sp.edit().putString("lastHeroSettingId", v).apply() }

    /** AlertWorker 가 마지막으로 돈 시각(ms). 설정 탭의 '마지막 자동 확인' 표시에 쓴다 */
    var lastWorkerAt: Long
        get() = sp.getLong("lastWorkerAt", 0L)
        set(v) { sp.edit().putLong("lastWorkerAt", v).apply() }

    /**
     * v0.9.0 ~ v0.10.0: 지금 열린 시간대의 Google Play 서비스 지오펜스 등록이 살아 있는지.
     * v0.10.0 부터 AlertWorker 는 이 값과 관계없이 백그라운드 위치(LocationManager)를 조회하지 않는다(0회).
     * 지오펜스 등록 대상이 없거나(시간대 밖·오늘 쉼·이탈·권한 없음·전역 알림 OFF) 등록에 실패하면 false.
     */
    var geofenceActive: Boolean
        get() = sp.getBoolean("geofenceActive", false)
        set(v) { sp.edit().putBoolean("geofenceActive", v).apply() }

    /** 오늘 이탈 상태의 기준 날짜(YYYY-MM-DD). 날짜가 바뀌면 이탈 상태는 자동으로 만료된다. */
    private var exitedDate: String
        get() = sp.getString("exitedDate", "") ?: ""
        set(v) { sp.edit().putString("exitedDate", v).apply() }

    /** 오늘 정류장 반경 밖으로 나가 알림을 쉬는 설정 id 집합 */
    private var exitedIds: Set<String>
        get() = sp.getStringSet("exitedIds", emptySet())?.toSet() ?: emptySet()
        set(v) { sp.edit().putStringSet("exitedIds", v.toSet()).apply() }

    /** 저장해 둔 이탈 상태(날짜 + id 집합) */
    fun exitedState(): GeofenceLogic.ExitedState = GeofenceLogic.ExitedState(exitedDate, exitedIds)

    /** 지오펜스 이벤트 하나를 오늘 이탈 상태에 반영한다 (읽기-수정-쓰기를 잠금 안에서 한 번에) */
    fun applyGeofenceEvent(
        settingId: String,
        transition: GeofenceLogic.Transition,
        today: String
    ): GeofenceLogic.ExitedState {
        synchronized(storeLock) {
            val next = GeofenceLogic.applyEvent(exitedState(), today, settingId, transition)
            sp.edit()
                .putString("exitedDate", next.date)
                .putStringSet("exitedIds", next.ids.toSet())
                .apply()
            return next
        }
    }

    fun globalSettings(): GlobalSettings = GlobalSettings(
        themeMode = themeMode,
        refreshSec = refreshSec,
        locationOff = locationOff,
        radiusM = if (locationOff) radiusM else 0,
        soundOn = soundOn,
        vibrateOn = vibrateOn,
        skipHolidays = skipHolidays,
        strongVibe = strongVibe,
        ttsOn = ttsOn
    )

    fun applyGlobalSettings(g: GlobalSettings) {
        themeMode = g.themeMode
        refreshSec = g.refreshSec
        setAutoDisableRadius(if (g.locationOff) g.radiusM.coerceAtLeast(1000) else 0)
        soundOn = g.soundOn
        vibrateOn = g.vibrateOn
        strongVibe = g.strongVibe
        ttsOn = g.ttsOn
        skipHolidays = g.skipHolidays
    }

    private fun parseSettings(raw: String): MutableList<BusSetting>? {
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<BusSetting>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                try { out.add(BusSetting.fromJson(o)) } catch (e: Exception) { /* 망가진 항목은 건너뛴다 */ }
            }
            out
        } catch (e: Exception) {
            null
        }
    }

    /** 여러 개 설정 목록 (JSON 배열). 예전 v0.4.0 에서 올라오면 그대로 이어 읽는다. */
    fun loadSettings(): MutableList<BusSetting> {
        synchronized(storeLock) {
            val raw = sp.getString(KEY_SETTINGS, null)
            if (raw != null) {
                val parsed = parseSettings(raw)
                if (parsed != null) return parsed
                // JSON 이 망가졌으면 조용히 빈 목록으로 지우지 않고 직전 백업에서 복구한다
                val bak = sp.getString(KEY_SETTINGS_BAK, null)
                val restored = if (bak != null) parseSettings(bak) else null
                if (restored != null) {
                    sp.edit().putString(KEY_SETTINGS, bak).apply()
                    return restored
                }
                return ArrayList()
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
    }

    fun saveSettings(list: List<BusSetting>) {
        synchronized(storeLock) {
            val arr = JSONArray()
            for (s in list) arr.put(s.toJson())
            val newRaw = arr.toString()
            val old = sp.getString(KEY_SETTINGS, null)
            val edit = sp.edit()
            if (old != null && old != newRaw && parseSettings(old) != null) {
                edit.putString(KEY_SETTINGS_BAK, old)
            }
            edit.putString(KEY_SETTINGS, newRaw).apply()
        }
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

    // ── 오늘 상태: 설정마다 별도 키(state_<id>)에 저장해 UI 스레드와 AlertWorker 사이의 갱신 유실을 줄인다 ──
    private fun stateKey(id: String): String = KEY_STATE_PREFIX + id

    /** 설정 하나의 오늘 상태: date·veh·alerted(보낸 기준)·skipDate(오늘만 건너뜀)·done(오늘 끔) */
    fun stateOf(id: String): JSONObject {
        synchronized(storeLock) {
            val raw = sp.getString(stateKey(id), null)
            if (raw != null) {
                return try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
            }
            // 이전 버전(setting_state JSON 하나)에서 옮겨 읽는다
            val all = try { JSONObject(sp.getString("setting_state", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
            val o = all.optJSONObject(id)
            return if (o == null) JSONObject() else JSONObject(o.toString())
        }
    }

    fun putState(id: String, o: JSONObject) {
        synchronized(storeLock) {
            sp.edit().putString(stateKey(id), o.toString()).apply()
        }
    }

    fun removeState(id: String) {
        synchronized(storeLock) {
            sp.edit().remove(stateKey(id)).apply()
        }
    }

    /** 지금 1회 알림 목록 */
    fun oneOffs(): List<OneOff> {
        synchronized(storeLock) {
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
    }

    fun putOneOffs(list: List<OneOff>) {
        synchronized(storeLock) {
            val arr = JSONArray()
            for (o in list) arr.put(o.toJson())
            sp.edit().putString("oneoff_v1", arr.toString()).apply()
        }
    }

    /** 읽기-수정-쓰기를 잠금 안에서 한 번에 처리한다 */
    fun updateOneOffs(transform: (List<OneOff>) -> List<OneOff>) {
        synchronized(storeLock) {
            putOneOffs(transform(oneOffs()))
        }
    }

    fun addOneOff(o: OneOff) {
        val now = System.currentTimeMillis()
        synchronized(storeLock) {
            val kept = oneOffs().filter { OneOffLogic.isActive(it, now) }
            putOneOffs(OneOffLogic.merge(kept, o))
        }
    }

    /** 위젯이 마지막으로 받은 도착 정보 */
    fun widgetSnapshot(): WidgetSnapshot? {
        synchronized(storeLock) {
            val raw = sp.getString("widget_v1", null) ?: return null
            return try { WidgetSnapshot.fromJson(JSONObject(raw)) } catch (e: Exception) { null }
        }
    }

    fun setWidgetSnapshot(s: WidgetSnapshot?) {
        synchronized(storeLock) {
            if (s == null) sp.edit().remove("widget_v1").apply()
            else sp.edit().putString("widget_v1", s.toJson().toString()).apply()
        }
    }

    companion object {
        // Prefs 인스턴스는 화면·워커·리시버에서 각각 만들어진다. 같은 프로세스 안에서 읽기-수정-쓰기를
        // 한 곳에서 직렬화하려고 동반 객체의 잠금을 쓴다.
        private val storeLock = Any()
        private const val KEY_SETTINGS = "settings_v2"
        private const val KEY_SETTINGS_BAK = "settings_v2_bak"
        private const val KEY_STATE_PREFIX = "state_"
    }
}

/** 도착 알림 띄우기 (알림 채널·소리·진동·음성 안내 설정 반영) */
object Notify {
    private const val AMBER = 0xFFF59E0B.toInt()

    /**
     * 소리·진동·강한 진동 조합마다 알림 채널을 하나씩 만든다.
     * 채널은 한 번 만든 뒤에는 소리·진동·패턴을 바꿀 수 없어서, 조합별로 따로 두어야
     * "진동만" 에서 소리가 나거나 "소리만" 에서 진동이 울리지 않는다.
     */
    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createChannel(nm, AlertChannelPolicy.CH_SOUND_VIBE, "버스 도착 알림 (소리 + 진동)",
            "도착 시간이 다가오면 소리와 진동으로 알려줘요", NotificationManager.IMPORTANCE_HIGH,
            sound = true, vibrate = true, strong = false)
        createChannel(nm, AlertChannelPolicy.CH_VIBE_ONLY, "버스 도착 알림 (진동만)",
            "소리 없이 진동으로만 알려줘요", NotificationManager.IMPORTANCE_HIGH,
            sound = false, vibrate = true, strong = false)
        createChannel(nm, AlertChannelPolicy.CH_SOUND_ONLY, "버스 도착 알림 (소리만)",
            "진동 없이 소리로만 알려줘요", NotificationManager.IMPORTANCE_HIGH,
            sound = true, vibrate = false, strong = false)
        createChannel(nm, AlertChannelPolicy.CH_SILENT, "버스 도착 알림 (무음)",
            "소리와 진동 없이 알림 표시만 해요", NotificationManager.IMPORTANCE_LOW,
            sound = false, vibrate = false, strong = false)
        createChannel(nm, AlertChannelPolicy.CH_SOUND_VIBE_STRONG, "버스 도착 알림 (소리 + 강한 진동)",
            "길고 강한 진동과 소리로 알려줘요", NotificationManager.IMPORTANCE_HIGH,
            sound = true, vibrate = true, strong = true)
        createChannel(nm, AlertChannelPolicy.CH_VIBE_ONLY_STRONG, "버스 도착 알림 (강한 진동만)",
            "소리 없이 길고 강한 진동으로 알려줘요", NotificationManager.IMPORTANCE_HIGH,
            sound = false, vibrate = true, strong = true)
        // v0.7.0 이전에 쓰던 채널은 이제 쓰지 않는다. 시스템 알림 설정에 옛 채널이 남지 않게 정리한다.
        for (legacy in AlertChannelPolicy.LEGACY_CHANNELS) {
            try {
                nm.deleteNotificationChannel(legacy)
            } catch (e: Exception) {
                // 이미 없거나 지울 수 없으면 그대로 둔다
            }
        }
    }

    private fun createChannel(
        nm: NotificationManager,
        id: String,
        name: String,
        description: String,
        importance: Int,
        sound: Boolean,
        vibrate: Boolean,
        strong: Boolean
    ) {
        if (nm.getNotificationChannel(id) != null) return
        val ch = NotificationChannel(id, name, importance).apply {
            this.description = description
            if (sound) {
                // 기본 알림음. 소리 크기·무음은 시스템 알림 볼륨을 따른다
                setSound(android.provider.Settings.System.DEFAULT_NOTIFICATION_URI, null)
            } else {
                setSound(null, null)
            }
            enableVibration(vibrate)
            if (vibrate) vibrationPattern = AlertChannelPolicy.vibrationPattern(strong)
            enableLights(true)
            lightColor = AMBER
        }
        nm.createNotificationChannel(ch)
    }

    /**
     * 도착 알림 하나를 올린다.
     * - isRefresh = false (기준 도달·1회 알림): 같은 ID 의 옛 알림을 먼저 지우고 새로 올린다.
     *   같은 ID 로 그대로 덮어쓰면 One UI / Android 12+ 가 새 알림으로 울려 주지 않는다.
     *   소리·진동은 설정에 맞는 채널이, 음성 안내는 ttsOn 일 때 VoiceAnnouncer 가 맡는다.
     * - isRefresh = true (알림 안 '새로고침' 버튼): 있던 자리에서 내용만 바꾸고 다시 울리지 않는다.
     */
    fun alert(
        ctx: Context,
        p: Prefs,
        s: BusSetting,
        a: Arrival,
        threshold: Int = 0,
        oneOff: Boolean = false,
        isRefresh: Boolean = false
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
            if (a.predictTime2 >= 0) {
                append(" · 다음 버스 ").append(if (a.predictTime2 == 0) "곧 도착" else "${a.predictTime2}분")
                SeatLogic.notificationLabel(a.remainSeat2)?.let { append("(").append(it).append(")") }
            }
        }
        val idBase = s.id.hashCode()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val cal = Calendar.getInstance()
        val nowMinute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val vehId = a.vehId1
        val plateNo = a.plateNo1
        // 차량 식별자(vehId → plateNo → 예정 도착 시각) — '다음 버스' 버튼이 지금 1순위 차량만 건너뛰는 데 쓴다
        val etaClock = AlertActionLogic.etaClockMinute(nowMinute, a.predictTime1)

        val contentIntent = PendingIntent.getActivity(
            ctx, idBase + 3,
            Intent(ctx, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("settingId", s.id)
            },
            flags
        )
        fun actionIntent(action: String, requestOffset: Int): PendingIntent = PendingIntent.getBroadcast(
            ctx, idBase + requestOffset,
            Intent(ctx, AlertActionReceiver::class.java).apply {
                this.action = action
                putExtra(AlertActionReceiver.EXTRA_SETTING_ID, s.id)
                putExtra(AlertActionReceiver.EXTRA_VEH_ID, vehId)
                putExtra(AlertActionReceiver.EXTRA_PLATE_NO, plateNo)
                putExtra(AlertActionReceiver.EXTRA_ETA_CLOCK, etaClock)
            },
            flags
        )
        val boardedIntent = actionIntent(AlertActionReceiver.ACTION_BOARDED, 4)
        val nextBusIntent = actionIntent(AlertActionReceiver.ACTION_NEXT_BUS, 5)
        val todayOffIntent = actionIntent(AlertActionReceiver.ACTION_TODAY_OFF, 1)

        val channel = AlertChannelPolicy.channelId(p.soundOn, p.vibrateOn, p.strongVibe)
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
            .setOnlyAlertOnce(isRefresh)
            .setContentIntent(contentIntent)
            .addAction(0, "탔어요", boardedIntent)
            .addAction(0, "다음 버스", nextBusIntent)
            .addAction(0, "오늘 끄기", todayOffIntent)
        // 무음 채널에서만 알림 자체를 무음으로 표시한다.
        // (예전처럼 소리만 끌 때 setSilent(true) 를 쓰면 진동까지 죽어서 진동만 모드가 동작하지 않았다)
        if (channel == AlertChannelPolicy.CH_SILENT) b.setSilent(true)

        val id = AlertChannelPolicy.notificationId(s.id)
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!isRefresh) {
                // 기준마다 새 heads-up·소리·진동이 울리도록 같은 ID 의 옛 알림을 먼저 지운다
                nm.cancel(id)
            }
            nm.notify(id, b.build())
        } catch (e: SecurityException) {
            // 알림 권한이 없으면 조용히 넘어간다
        }

        // 음성 안내 클립은 실제 기준 알림·1회 알림에서만 재생한다 (새로고침 버튼은 조용히)
        if (p.ttsOn && !isRefresh) {
            VoiceAnnouncer.play(
                ctx,
                VoiceClipLogic.selectClipName(a.predictTime1, threshold, a.remainSeat1)
            )
        }
    }
}

/**
 * 도착 알림 안의 3버튼 (v0.10.0, exported="false"): 탔어요 / 다음 버스 / 오늘 끄기.
 * - 탔어요: 오늘 exitedIds 에 더하고 · 알림 취소 · GeofenceManager.sync(그 정류장 지오펜스 즉시 해제)
 * - 다음 버스: 지금 1순위 차량만 오늘 건너뛰기 목록에 저장 · 알림 취소 · 바로 다음 차량 판단
 * - 오늘 끄기: 오늘 쉼(done=today) 표시 · 알림 취소 · GeofenceManager.sync(즉시 해제)
 */
class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.action ?: return
        val settingId = intent.getStringExtra(EXTRA_SETTING_ID) ?: return
        val today = ScheduleLogic.dateKey(Calendar.getInstance())
        val p = Prefs(ctx)
        when (action) {
            ACTION_BOARDED -> {
                // 오늘 이탈(exitedIds)에 더한다 — 지오펜스 EXIT 와 같은 상태라 오늘 이 설정은 다시 알리지 않는다
                p.applyGeofenceEvent(settingId, GeofenceLogic.Transition.EXIT, today)
                cancelNotification(ctx, settingId)
                try { GeofenceManager.sync(ctx.applicationContext) } catch (e: Exception) { }
            }
            ACTION_NEXT_BUS -> {
                val key = AlertActionLogic.vehicleKey(
                    intent.getStringExtra(EXTRA_VEH_ID) ?: "",
                    intent.getStringExtra(EXTRA_PLATE_NO) ?: "",
                    intent.getIntExtra(EXTRA_ETA_CLOCK, -1)
                )
                if (key.isNotEmpty()) {
                    val st = p.stateOf(settingId)
                    p.putState(settingId, AlertActionLogic.skipVehicle(st, today, key))
                }
                cancelNotification(ctx, settingId)
                // 지금 1순위를 건너뛴 뒤 2순위(다음 차량)가 기준 안에 있으면 곧바로 다시 울리도록 바로 한 번 확인
                AlertWorker.runNow(ctx)
            }
            ACTION_TODAY_OFF -> {
                val st = p.stateOf(settingId)
                p.putState(settingId, AlertActionLogic.todayOff(st, today))
                cancelNotification(ctx, settingId)
                AlertWorker.armNextWindow(ctx)
                try { GeofenceManager.sync(ctx.applicationContext) } catch (e: Exception) { }
            }
        }
    }

    private fun cancelNotification(ctx: Context, settingId: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(AlertChannelPolicy.notificationId(settingId))
        } catch (e: Exception) {
            // 알림 서비스가 없으면 상태 기록만 남긴다
        }
    }

    companion object {
        const val ACTION_BOARDED = "com.brown.buseta.action.BOARDED"
        const val ACTION_NEXT_BUS = "com.brown.buseta.action.NEXT_BUS"
        const val ACTION_TODAY_OFF = "com.brown.buseta.action.TODAY_OFF"
        const val EXTRA_SETTING_ID = "settingId"
        const val EXTRA_VEH_ID = "vehId"
        const val EXTRA_PLATE_NO = "plateNo"
        const val EXTRA_ETA_CLOCK = "etaClockMin"
    }
}

/** 출퇴근 시간대와 1회 알림을 확인하는 백그라운드 작업 (설정 여러 개를 차례로 본다) */
class AlertWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val p = Prefs(applicationContext)
        // 시간대 시작 예약으로 깨운 실행인지 (그 실행만 자기 뒤에 다음 예약을 이어 붙인다)
        val fromWindow = inputData.getBoolean(KEY_WINDOW_START, false)
        // 알림이 꺼져 있어도 이 작업은 위젯을 갱신하므로 '마지막 자동 확인'은 항상 남긴다
        p.lastWorkerAt = System.currentTimeMillis()
        if (!p.enabled) {
            // v0.10.0: 전역 알림이 꺼져 있으면 시간대 밖과 같다 — GBIS 호출·위치 조회 없이 마지막 위젯 스냅샷만 유지하고
            // 지오펜스도 모두 내린다
            WidgetUpdater.updateFromWorker(applicationContext, p, emptyMap(), null)
            try { GeofenceManager.sync(applicationContext) } catch (e: Exception) { }
            armNextWindow(applicationContext, fromWorker = fromWindow)
            return Result.success()
        }
        val now = Calendar.getInstance()
        val nowMs = now.timeInMillis
        val today = ScheduleLogic.dateKey(now)
        val minuteOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val dow = now.get(Calendar.DAY_OF_WEEK)
        val holidayRest = p.skipHolidays && Holidays.isHoliday(today)
        val settings = p.loadSettings()
        // v0.10.0: 백그라운드 위치 조회(LocationManager.getLastKnownLocation)를 완전히 없앴다.
        // 어떤 권한 상태에서도 AlertWorker 는 위치를 묻지 않고 오늘 이탈 상태(exitedIds)만 본다.
        // 위치는 앱을 직접 열었을 때의 포그라운드 captureLocation() 으로만 갱신된다.
        val exitedToday = GeofenceLogic.exitedToday(p.exitedState(), today)
        val cache = HashMap<String, List<Arrival>?>()

        var anyActive = false
        var fast = false

        val allOneOffs = p.oneOffs()
        // 켜져 있는 설정에 걸린 1회 알림만 살린다. 설정이 지워졌거나 꺼진 1회 알림은 여기서 정리해
        // 만료(45분)까지 1분 간격 재예약을 붙들고 있지 않게 한다.
        val enabledIds = settings.filter { it.enabled }.map { it.id }.toSet()
        val activeOneOffs = allOneOffs
            .filter { OneOffLogic.isActive(it, nowMs) && it.settingId in enabledIds }
            .toMutableList()
        var oneOffDirty = activeOneOffs.size != allOneOffs.size
        val firedOneOffIds = HashSet<String>()

        for (s in settings) {
            if (!s.enabled) continue
            val st = p.stateOf(s.id)
            val myOneOffs = activeOneOffs.filter { it.settingId == s.id }
            val inWin = !holidayRest && ScheduleLogic.isInWindow(s.days, s.startMin, s.endMin, dow, minuteOfDay)
            val restingToday = ScheduleLogic.isRestingToday(st, today)
            if (!inWin && myOneOffs.isEmpty()) continue
            if (inWin && myOneOffs.isEmpty() && restingToday) continue
            anyActive = true

            val list = cache.getOrPut(s.stationId) {
                try { Gbis.arrivals(s.stationId) } catch (e: Exception) { null }
            }
            if (list == null) {
                fast = true
                continue
            }
            val rawArrival = list.firstOrNull { it.routeId == s.routeId }
            // '다음 버스'로 오늘 건너뛴 차량이 1순위면 2순위(다음 차량)로 바꿔 판단하고,
            // 다른 차량이 1순위로 오면 그대로 다시 알린다.
            val arrival = rawArrival?.let {
                AlertActionLogic.effectiveArrival(p.stateOf(s.id), today, it, minuteOfDay)
            }

            // ── 지금 1회 알림 ──
            if (myOneOffs.isNotEmpty()) {
                if (arrival != null) {
                    val hit = myOneOffs
                        .filter { OneOffLogic.shouldFire(it, arrival.predictTime1, nowMs) }
                        .minByOrNull { it.thresholdMin }
                    if (hit != null) {
                        Notify.alert(applicationContext, p, s, arrival, hit.thresholdMin, oneOff = true)
                        activeOneOffs.remove(hit)
                        firedOneOffIds.add(hit.id)
                        oneOffDirty = true
                    }
                }
                if (activeOneOffs.any { it.settingId == s.id }) fast = true
            }

            if (!inWin || arrival == null) continue
            if (restingToday) continue

            // 오늘 이탈(exitedIds: 지오펜스 EXIT 또는 알림 [탔어요])이면 이 설정은 오늘 알리지 않는다.
            // 위치 조회는 하지 않는다 — 권한이 "앱 사용 중"이거나 Play 서비스가 없어도 0회다.
            if (LocationGate.needsRadiusCheck(p.locationOff, holidayRest, restingToday, s, dow, minuteOfDay)) {
                if (GeofenceLogic.isBlockedByRadius(exitedToday, s.id)) continue
            }

            val outcome = AlertLogic.evaluate(
                p.stateOf(s.id), today, s.enabled, arrival.vehId1, s.alertMins, arrival.predictTime1
            )
            // 날짜가 바뀐 '다음 버스' 건너뛰기 기록은 여기서 정리한다
            p.putState(s.id, AlertActionLogic.clearExpiredSkip(outcome.state, today))
            if (outcome.fireThreshold != null) {
                Notify.alert(applicationContext, p, s, arrival, outcome.fireThreshold)
            }

            val near = (s.alertMins.maxOrNull() ?: 20) + 5
            if (arrival.predictTime1 in 1..near) fast = true
        }

        if (oneOffDirty) {
            p.updateOneOffs { list ->
                list.filter { it.id !in firedOneOffIds && OneOffLogic.isActive(it, nowMs) }
            }
        }
        val pendingOneOff = activeOneOffs.isNotEmpty()

        // 시간대 안에 설정이 있거나 1회 알림이 남아 있으면 가까우면 1분 뒤, 아니면 3분 뒤에 다시 본다
        if (anyActive || pendingOneOff) {
            // REPLACE 를 쓰면 지금 실행 중인 이 작업 자체가 취소·인터럽트되어 뒤따르는 위젯 갱신이
            // 끊길 수 있다. APPEND_OR_REPLACE 로 이번 작업이 끝난 뒤 이어 돌게 한다.
            WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                "fast",
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<AlertWorker>()
                    .setInitialDelay(if (fast || pendingOneOff) 1L else 3L, TimeUnit.MINUTES)
                    .build()
            )
        }

        // 홈 화면 위젯이 있으면 최신 도착 정보로 갱신한다.
        // 이번 주기에 이미 받은 정류장 목록(cache)을 재사용해 같은 정류장을 두 번 요청하지 않는다.
        // v0.10.0: 백그라운드 위치 조회가 없으므로 위젯에도 위치는 넘기지 않는다(저장 위치만 사용).
        WidgetUpdater.updateFromWorker(applicationContext, p, cache, null)
        // 시간대 시작 예약(window-start)으로 깨어났을 때 포함해 매 주기 지금 열린 시간대 기준으로
        // 지오펜스를 다시 맞춘다: 열린 시간대 정류장만 등록하고, 시간대가 끝났으면 모두 내린다.
        try { GeofenceManager.sync(applicationContext) } catch (e: Exception) { }
        armNextWindow(applicationContext, fromWorker = fromWindow)
        return Result.success()
    }

    companion object {
        /** 다음 알림 시간대 시작에 맞춰 한 번 깨우는 작업 이름 */
        private const val WINDOW_WORK = "window-start"

        /** 이 작업을 시간대 시작 예약이 깨웠는지 알려 주는 입력 값 */
        private const val KEY_WINDOW_START = "windowStart"

        fun ensurePeriodic(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "periodic",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES).build()
            )
        }

        /**
         * 다음 알림 시간대가 시작되는 시각에 한 번 맞춰 깨운다.
         * 15분 주기 작업만 믿으면 시간대가 막 시작된 뒤 최대 15분을 기다려야 해서,
         * 출근 직전처럼 짧은 기준(5·10분 전) 알림을 놓칠 수 있다.
         * 알림을 끄고 설정이 없으면 예약을 거둔다.
         */
        fun armNextWindow(ctx: Context, fromWorker: Boolean = false, keepExisting: Boolean = false) {
            val app = ctx.applicationContext
            try {
                val p = Prefs(app)
                val wm = WorkManager.getInstance(app)
                val now = Calendar.getInstance()
                val settings = p.loadSettings()
                val resting = StopSelector.restingIds(settings, ScheduleLogic.dateKey(now)) { p.stateOf(it) }
                val next = if (p.enabled) {
                    ScheduleLogic.nextWindowStart(settings, now, p.skipHolidays, resting)
                } else null
                if (next == null) {
                    if (!fromWorker) wm.cancelUniqueWork(WINDOW_WORK)
                    return
                }
                val delayMs = ScheduleLogic.windowDelayMs(next, now)
                // 시간대 예약으로 깨운 실행은 자기를 취소하지 않도록 자기 뒤에 이어 붙이고,
                // 앱 시작은 이미 잡힌 예약을 그대로 두고, 설정이 바뀐 경로만 새로 덮어쓴다
                val policy = when {
                    fromWorker -> ExistingWorkPolicy.APPEND_OR_REPLACE
                    keepExisting -> ExistingWorkPolicy.KEEP
                    else -> ExistingWorkPolicy.REPLACE
                }
                wm.enqueueUniqueWork(
                    WINDOW_WORK,
                    policy,
                    OneTimeWorkRequestBuilder<AlertWorker>()
                        .setInputData(workDataOf(KEY_WINDOW_START to true))
                        .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                        .build()
                )
            } catch (e: Exception) {
                // WorkManager 를 못 쓰면 15분 주기 작업이 계속 맡는다
            }
        }

        /** 앱에서 1회 알림을 걸었을 때 바로 한 번 확인 */
        fun runNow(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "fast",
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<AlertWorker>().build()
            )
        }
    }
}
