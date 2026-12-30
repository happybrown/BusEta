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
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

/** 설정 저장. 노선과 정류장은 앱에서 고르기 전까지 비워 둔다. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("bus_settings", Context.MODE_PRIVATE)

    /** 알림 전체 켜기/끄기 */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(v) { sp.edit().putBoolean("enabled", v).apply() }

    /** 정류장에서 2km 넘게 벗어나면 그날 알림을 끈다 */
    var locationOff: Boolean
        get() = sp.getBoolean("locationOff", true)
        set(v) { sp.edit().putBoolean("locationOff", v).apply() }

    /** 공휴일(신정·설날·추석 등)에는 알림을 보내지 않는다 */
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

    /** 여러 개 설정 목록 (JSON 배열) */
    fun loadSettings(): MutableList<BusSetting> {
        val raw = sp.getString("settings_v2", null)
        if (raw != null) {
            val out = ArrayList<BusSetting>()
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) out.add(BusSetting.fromJson(arr.getJSONObject(i)))
            } catch (e: Exception) {
                // 망가진 항목은 건너뛴다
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

    /** 설정 하나의 오늘 상태: date·veh·alerted(보낸 기준)·done(오늘 끔) */
    fun stateOf(id: String): JSONObject {
        val all = try { JSONObject(sp.getString("setting_state", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        return all.optJSONObject(id) ?: JSONObject()
    }

    fun putState(id: String, o: JSONObject) {
        val all = try { JSONObject(sp.getString("setting_state", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        all.put(id, o)
        sp.edit().putString("setting_state", all.toString()).apply()
    }
}

fun inWindow(s: BusSetting, cal: Calendar, skipHolidays: Boolean = false): Boolean {
    val dow = cal.get(Calendar.DAY_OF_WEEK)
    if (!s.days.split(",").contains(dow.toString())) return false
    if (skipHolidays) {
        val key = SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(cal.time)
        if (Holidays.isHoliday(key)) return false
    }
    val m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    return m in s.startMin until s.endMin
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

    fun alert(ctx: Context, s: BusSetting, a: Arrival, threshold: Int = 0) {
        ensureChannel(ctx)
        val eta = if (a.predictTime1 <= 0) "곧 도착" else "${a.predictTime1}분 후 도착"
        val title = "${s.routeNm}번 버스 $eta"
        val text = buildString {
            if (threshold > 0) append("${threshold}분 전 알림 · ")
            append(s.stationName)
            if (s.directionLabel.isNotEmpty()) append(" · ").append(s.directionLabel)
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
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(s.id.hashCode(), n)
    }

    /** 고른 기준(예: 20·15·10분)을 새로 넘었으면 알림을 띄운다 */
    fun maybeAlert(ctx: Context, p: Prefs, s: BusSetting, a: Arrival, now: Calendar): Boolean {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(now.time)
        val st = p.stateOf(s.id)
        if (st.optString("date") != date || st.optString("veh") != a.vehId1) {
            st.put("date", date)
            st.put("veh", a.vehId1)
            st.put("alerted", "")
        }
        if (st.optString("done") == date) {
            p.putState(s.id, st)
            return false
        }
        val t = a.predictTime1
        if (t < 0) {
            p.putState(s.id, st)
            return false
        }
        val mins = s.alertMins
        if (mins.isEmpty()) {
            p.putState(s.id, st)
            return false
        }
        val alerted = st.optString("alerted", "").split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
        val crossed = mins.filter { it >= t }
        val fresh = crossed.filter { it !in alerted }
        if (fresh.isEmpty()) {
            p.putState(s.id, st)
            return false
        }
        // 여러 기준을 한 번에 넘었으면 가장 임박한 기준으로 한 번만 알린다
        val chosen = fresh.min()
        st.put("alerted", (alerted + crossed).joinToString(","))
        p.putState(s.id, st)
        alert(ctx, s, a, chosen)
        return true
    }
}

/** 출퇴근 시간대에만 도착 정보를 확인하는 백그라운드 작업 (설정 여러 개를 차례로 본다) */
class AlertWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val p = Prefs(applicationContext)
        if (!p.enabled) return Result.success()
        val now = Calendar.getInstance()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(now.time)
        val settings = p.loadSettings()
        val loc = if (p.locationOff) Loc.last(applicationContext, p) else null
        val cache = HashMap<String, List<Arrival>?>()

        var anyActive = false
        var fast = false

        for (s in settings) {
            if (!s.enabled) continue
            if (!inWindow(s, now, p.skipHolidays)) continue
            anyActive = true

            val list = cache.getOrPut(s.stationId) {
                try { Gbis.arrivals(s.stationId) } catch (e: Exception) { null }
            }
            if (list == null) {
                fast = true
                continue
            }
            val arrival = list.firstOrNull { it.routeId == s.routeId } ?: continue

            // 정류장에서 2km 넘게 벗어났으면 그날은 이 설정의 알림을 끈다
            if (p.locationOff && loc != null && s.stationLat != 0.0 && s.stationLng != 0.0) {
                val st = p.stateOf(s.id)
                if (st.optString("done") == today) continue
                val dist = Loc.distanceMeters(loc.first, loc.second, s.stationLat, s.stationLng)
                if (dist > 2000.0) {
                    st.put("done", today)
                    p.putState(s.id, st)
                    continue
                }
            }

            Notify.maybeAlert(applicationContext, p, s, arrival, now)

            val near = (s.alertMins.maxOrNull() ?: 20) + 5
            if (arrival.predictTime1 in 1..near) fast = true
        }

        // 시간대 안에 설정이 있으면 가까우면 1분 뒤, 아니면 3분 뒤에 다시 본다
        if (anyActive) {
            WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                "fast",
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<AlertWorker>()
                    .setInitialDelay(if (fast) 1L else 3L, TimeUnit.MINUTES)
                    .build()
            )
        }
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
