package com.happybrown.busarrival

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID

/**
 * 화면·알림·위젯이 함께 쓰는 순수 판단 로직.
 * 안드로이드 클래스에 기대지 않아 JVM 단위 테스트로 그대로 검증한다.
 */

// ───────────────────────────── 도착 정보 표현 ─────────────────────────────

enum class Urgency { SOON, NEAR, RELAXED, UNKNOWN }

object EtaLogic {
    /** 0분 이하 = 곧 도착, 5분 이내, 그보다 여유 */
    fun urgency(predictMin: Int): Urgency = when {
        predictMin < 0 -> Urgency.UNKNOWN
        predictMin <= 0 -> Urgency.SOON
        predictMin <= 5 -> Urgency.NEAR
        else -> Urgency.RELAXED
    }

    fun urgencyLabel(predictMin: Int): String = when (urgency(predictMin)) {
        Urgency.SOON -> "곧 도착"
        Urgency.NEAR -> "5분 이내"
        Urgency.RELAXED -> "여유"
        Urgency.UNKNOWN -> "정보 없음"
    }

    /** 도착판 큰 숫자: "곧" 또는 "3" */
    fun bigText(predictMin: Int): String = when {
        predictMin < 0 -> "—"
        predictMin <= 0 -> "곧"
        else -> predictMin.toString()
    }

    /** 도착판 큰 숫자 옆 단위: "도착" 또는 "분 후" */
    fun unitText(predictMin: Int): String = when {
        predictMin < 0 -> ""
        predictMin <= 0 -> "도착"
        else -> "분 후"
    }

    /** 한 줄 요약: "곧 도착" / "3분 후 도착" */
    fun summary(predictMin: Int): String = when {
        predictMin < 0 -> "도착 정보 없음"
        predictMin <= 0 -> "곧 도착"
        else -> "${predictMin}분 후 도착"
    }

    /** 지금 시각(분 단위) + 남은 분 → "08:42" */
    fun etaClock(nowMinuteOfDay: Int, predictMin: Int): String {
        val total = ((nowMinuteOfDay + predictMin) % 1440 + 1440) % 1440
        return String.format(Locale.KOREA, "%02d:%02d", total / 60, total % 60)
    }

    /** 지금 도착하면 이미 넘은 알림 기준 중 가장 임박한 값 */
    fun nextThresholdHit(alertMins: Set<Int>, predictMin: Int): Int? {
        if (predictMin < 0 || alertMins.isEmpty()) return null
        return alertMins.filter { it >= predictMin }.minOrNull()
    }

    /** 빈자리 표시 문구. -1 이하면 정보 없음 */
    fun seatLabel(remainSeat: Int): String? = if (remainSeat >= 0) "빈자리 ${remainSeat}석" else null

    fun stopsLabel(locationNo: Int): String? = if (locationNo > 0) "${locationNo}정류장 전" else null
}

// ───────────────────────────── 빈좌석 긴급도 ─────────────────────────────

/**
 * 탈 버스의 남은 좌석 상태. 경기버스정보가 값을 주지 않거나 -1 이면 UNKNOWN.
 * 0석은 아예 못 타므로 가장 강한 경고, 1~5석은 서둘러야 하는 상태, 6석 이상은 여유.
 */
enum class SeatUrgency { FULL, LOW, AVAILABLE, UNKNOWN }

object SeatLogic {
    /** 이 값 이하로 남으면 '거의 찼음' */
    const val LOW_MAX = 5

    fun urgency(remainSeat: Int): SeatUrgency = when {
        remainSeat < 0 -> SeatUrgency.UNKNOWN
        remainSeat == 0 -> SeatUrgency.FULL
        remainSeat <= LOW_MAX -> SeatUrgency.LOW
        else -> SeatUrgency.AVAILABLE
    }

    /** 도착 카드·위젯의 큰 좌석 배지 문구. 정보가 없으면 null */
    fun badgeLabel(remainSeat: Int): String? = when (urgency(remainSeat)) {
        SeatUrgency.FULL -> "만석 · 0석"
        SeatUrgency.LOW -> "${remainSeat}석 남음"
        SeatUrgency.AVAILABLE -> "여유 ${remainSeat}석"
        SeatUrgency.UNKNOWN -> null
    }

    /** 알림 제목에 붙는 짧은 문구: "만석(0석)" / "3석 남음" / "여유 14석" */
    fun notificationLabel(remainSeat: Int): String? = when (urgency(remainSeat)) {
        SeatUrgency.FULL -> "만석(0석)"
        SeatUrgency.LOW -> "${remainSeat}석 남음"
        SeatUrgency.AVAILABLE -> "여유 ${remainSeat}석"
        SeatUrgency.UNKNOWN -> null
    }

    /** 알림 본문에 들어가는 좌석 안내 */
    fun detailLabel(remainSeat: Int): String? = when (urgency(remainSeat)) {
        SeatUrgency.FULL -> "만석 · 0석 · 탑승 불가 주의"
        SeatUrgency.LOW -> "${remainSeat}석 남음 · 서둘러요"
        SeatUrgency.AVAILABLE -> "여유 ${remainSeat}석"
        SeatUrgency.UNKNOWN -> null
    }

    /** 만석·거의 참일 때 카드 아래에 덧붙이는 한 줄 안내 */
    fun hint(remainSeat: Int): String? = when (urgency(remainSeat)) {
        SeatUrgency.FULL -> "만석이에요 · 다음 버스를 확인하세요"
        SeatUrgency.LOW -> "빈자리 ${remainSeat}석 · 서둘러 탑승하세요"
        SeatUrgency.AVAILABLE -> null
        SeatUrgency.UNKNOWN -> null
    }
}

// ───────────────────────────── 노선 유형 배지 ─────────────────────────────

enum class RouteCategory(val label: String) { WIDE("광역"), DIRECT("직행"), CITY("시내"), VILLAGE("마을") }

object RouteTypes {
    /**
     * 경기버스정보 routeTypeCd 기준.
     * 11 직행좌석형시내, 12 좌석형시내, 13 일반형시내, 14 광역급행형시내, 15 따복형시내,
     * 16 경기순환, 17 준공영제직행좌석, 21 직행좌석형농어촌, 22 좌석형농어촌, 23 일반형농어촌,
     * 30 마을버스, 41~43 시외버스, 51~53 공항버스
     */
    fun category(routeTypeCd: String): RouteCategory? = when (routeTypeCd.trim()) {
        "14", "16", "51", "52", "53" -> RouteCategory.WIDE
        "11", "12", "17", "21", "22", "41", "42", "43" -> RouteCategory.DIRECT
        "13", "15", "23" -> RouteCategory.CITY
        "30" -> RouteCategory.VILLAGE
        else -> null
    }

    fun label(routeTypeCd: String): String? = category(routeTypeCd)?.label
}

// ───────────────────────────── 노선색 버스 워터마크 ─────────────────────────────

/** 카드 뒤에 깔 실루엣 종류: 광역·직행은 고속형 코치, 시내·마을·기타는 시내버스 */
enum class BusWatermark { COACH, CITY }

data class RouteWatermark(val color: Int, val silhouette: BusWatermark)

object RouteVisuals {
    val RED_WIDE = 0xFFDC2626.toInt()
    val RED_DIRECT = 0xFFEF4444.toInt()
    val TEAL_CITY = 0xFF0EA5A4.toInt()
    val AMBER_VILLAGE = 0xFFF59E0B.toInt()
    val BLUE_NEUTRAL = 0xFF0A7AFF.toInt()

    /** 실제 routeTypeCd 로 노선색·버스 실루엣을 고른다. 모르는 유형은 바다빛 파랑 시내버스 */
    fun watermark(routeTypeCd: String): RouteWatermark = when (RouteTypes.category(routeTypeCd)) {
        RouteCategory.WIDE -> RouteWatermark(RED_WIDE, BusWatermark.COACH)
        RouteCategory.DIRECT -> RouteWatermark(RED_DIRECT, BusWatermark.COACH)
        RouteCategory.CITY -> RouteWatermark(TEAL_CITY, BusWatermark.CITY)
        RouteCategory.VILLAGE -> RouteWatermark(AMBER_VILLAGE, BusWatermark.CITY)
        null -> RouteWatermark(BLUE_NEUTRAL, BusWatermark.CITY)
    }
}

// ───────────────────────────── 요일·운행 시간대 ─────────────────────────────

object ScheduleLogic {
    /** Calendar.DAY_OF_WEEK 순서(2=월 ... 1=일)와 한글 이름 */
    val DAY_ORDER: List<Pair<Int, String>> = listOf(
        2 to "월", 3 to "화", 4 to "수", 5 to "목", 6 to "금", 7 to "토", 1 to "일"
    )

    fun daySet(daysCsv: String): Set<Int> =
        daysCsv.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..7 }.toSet()

    /**
     * 요일·시작~끝(분) 시간대 안인지.
     * 끝이 시작보다 작거나 같으면 자정을 넘기는 시간대(예: 23:00~01:00)로 본다.
     * 시작과 끝이 같으면 빈 시간대로 본다.
     */
    fun isInWindow(daysCsv: String, startMin: Int, endMin: Int, dayOfWeek: Int, minuteOfDay: Int): Boolean {
        if (dayOfWeek !in daySet(daysCsv)) return false
        if (startMin == endMin) return false
        return if (startMin < endMin) {
            minuteOfDay in startMin until endMin
        } else {
            minuteOfDay >= startMin || minuteOfDay < endMin
        }
    }

    fun formatHHmm(min: Int): String {
        val m = ((min % 1440) + 1440) % 1440
        return String.format(Locale.KOREA, "%02d:%02d", m / 60, m % 60)
    }

    /** "2,3,4,5,6" → "평일", "1,7" → "주말", 7일 모두 → "매일", 그 외 "월수금요일" */
    fun daySummary(daysCsv: String): String {
        val set = daySet(daysCsv)
        if (set.isEmpty()) return "없음"
        if (set.size == 7) return "매일"
        if (set == setOf(2, 3, 4, 5, 6)) return "평일"
        if (set == setOf(1, 7)) return "주말"
        return DAY_ORDER.filter { it.first in set }.joinToString("") { it.second } + "요일"
    }

    fun dateKey(cal: Calendar): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(cal.time)

    // 오늘 상태(state JSON) 도우미: date·veh·alerted(보낸 기준)·skipDate(오늘만 건너뜀)·done(오늘 끔)
    fun isSkippedToday(state: JSONObject, today: String): Boolean = state.optString("skipDate", "") == today
    fun isDoneToday(state: JSONObject, today: String): Boolean = state.optString("done", "") == today
    fun isRestingToday(state: JSONObject, today: String): Boolean = isSkippedToday(state, today) || isDoneToday(state, today)

    fun setSkipToday(state: JSONObject, today: String, skip: Boolean): JSONObject {
        if (skip) state.put("skipDate", today) else state.remove("skipDate")
        return state
    }

    fun markDoneToday(state: JSONObject, today: String): JSONObject {
        state.put("done", today)
        return state
    }

    /** 오늘 건너뜀·오늘 끔을 모두 풀어 다시 켠다 */
    fun clearToday(state: JSONObject, today: String): JSONObject {
        state.remove("skipDate")
        if (state.optString("done", "") == today) state.remove("done")
        return state
    }
}

// ───────────────────────────── 도착 알림 판단 ─────────────────────────────

object AlertLogic {
    data class Outcome(val fireThreshold: Int?, val state: JSONObject)

    fun parseAlerted(csv: String): Set<Int> =
        csv.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }.toSet()

    fun formatAlerted(set: Set<Int>): String = set.sorted().joinToString(",")

    /**
     * 한 설정의 지금 도착 정보로 알림을 보낼지 판단하고 새 오늘 상태를 돌려준다.
     * - 차량이 바뀌거나 날짜가 바뀌면 보낸 기준을 초기화한다.
     * - 오늘만 건너뜀(skipDate) 또는 오늘 끔(done)이면 보내지 않는다.
     * - 아직 보내지 않은 기준 중 지금 도착 시간이 넘긴 것들이 있으면 가장 임박한(작은) 기준 하나만 보낸다.
     */
    fun evaluate(
        state: JSONObject,
        today: String,
        enabled: Boolean,
        vehId: String,
        alertMins: Set<Int>,
        etaMin: Int
    ): Outcome {
        val st = JSONObject(state.toString())
        if (!enabled) return Outcome(null, st)

        if (st.optString("date", "") != today || st.optString("veh", "") != vehId) {
            st.put("date", today)
            st.put("veh", vehId)
            st.put("alerted", "")
        }
        if (ScheduleLogic.isRestingToday(st, today)) return Outcome(null, st)
        if (etaMin < 0 || alertMins.isEmpty()) return Outcome(null, st)

        val alerted = parseAlerted(st.optString("alerted", ""))
        val crossed = alertMins.filter { it >= etaMin }.toSet()
        val fresh = crossed - alerted
        if (fresh.isEmpty()) return Outcome(null, st)

        st.put("alerted", formatAlerted(alerted + crossed))
        return Outcome(fresh.min(), st)
    }
}

// ───────────────────────────── 지금 1회 알림 ─────────────────────────────

/** 시간대와 상관없이 한 번만 보내는 즉시 알림 */
data class OneOff(
    val id: String,
    val settingId: String,
    val thresholdMin: Int,
    val createdAt: Long,
    val expiresAt: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("settingId", settingId)
        put("thresholdMin", thresholdMin)
        put("createdAt", createdAt)
        put("expiresAt", expiresAt)
    }

    companion object {
        fun fromJson(o: JSONObject): OneOff = OneOff(
            id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
            settingId = o.optString("settingId"),
            thresholdMin = o.optInt("thresholdMin", 5),
            createdAt = o.optLong("createdAt", 0L),
            expiresAt = o.optLong("expiresAt", 0L)
        )
    }
}

object OneOffLogic {
    const val TTL_MS = 45 * 60 * 1000L
    val CHOICES: List<Int> = listOf(10, 5, 3, 1)

    fun create(settingId: String, thresholdMin: Int, now: Long): OneOff =
        OneOff(UUID.randomUUID().toString(), settingId, thresholdMin, now, now + TTL_MS)

    fun isActive(o: OneOff, now: Long): Boolean = now <= o.expiresAt

    /** 만료 전이고 버스가 기준 분 안으로 들어왔으면 지금 한 번 보낸다 */
    fun shouldFire(o: OneOff, etaMin: Int, now: Long): Boolean =
        isActive(o, now) && etaMin >= 0 && etaMin <= o.thresholdMin

    /** 같은 설정에 새 1회 알림을 걸면 이전 것을 갈아 끼운다 */
    fun merge(existing: List<OneOff>, o: OneOff): List<OneOff> =
        existing.filter { it.settingId != o.settingId } + o

    fun forSetting(list: List<OneOff>, settingId: String, now: Long): List<OneOff> =
        list.filter { it.settingId == settingId && isActive(it, now) }
}

// ───────────────────────────── 홈 화면 위젯 스냅샷 ─────────────────────────────

data class WidgetSnapshot(
    val settingId: String = "",
    val routeNm: String = "",
    val routeTypeCd: String = "",
    val stationName: String = "",
    val directionLabel: String = "",
    val etaMin: Int = -1,
    val locationNo1: Int = 0,
    val stationNm1: String = "",
    val remainSeat1: Int = -1,
    val nextMin2: Int = -1,
    val updatedAt: Long = 0L,
    val error: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("settingId", settingId)
        put("routeNm", routeNm)
        put("routeTypeCd", routeTypeCd)
        put("stationName", stationName)
        put("directionLabel", directionLabel)
        put("etaMin", etaMin)
        put("locationNo1", locationNo1)
        put("stationNm1", stationNm1)
        put("remainSeat1", remainSeat1)
        put("nextMin2", nextMin2)
        put("updatedAt", updatedAt)
        put("error", error)
    }

    companion object {
        fun fromJson(o: JSONObject?): WidgetSnapshot? {
            if (o == null) return null
            return WidgetSnapshot(
                settingId = o.optString("settingId"),
                routeNm = o.optString("routeNm"),
                routeTypeCd = o.optString("routeTypeCd"),
                stationName = o.optString("stationName"),
                directionLabel = o.optString("directionLabel"),
                etaMin = o.optInt("etaMin", -1),
                locationNo1 = o.optInt("locationNo1", 0),
                stationNm1 = o.optString("stationNm1"),
                remainSeat1 = o.optInt("remainSeat1", -1),
                nextMin2 = o.optInt("nextMin2", -1),
                updatedAt = o.optLong("updatedAt", 0L),
                error = o.optString("error")
            )
        }

        fun fromArrival(s: BusSetting, a: Arrival?, now: Long, error: String = ""): WidgetSnapshot =
            if (a == null) {
                WidgetSnapshot(
                    settingId = s.id, routeNm = s.routeNm, routeTypeCd = s.routeTypeCd,
                    stationName = s.stationName, directionLabel = s.directionLabel,
                    etaMin = -1, updatedAt = now, error = error.ifEmpty { "지금은 도착 정보가 없어요" }
                )
            } else {
                WidgetSnapshot(
                    settingId = s.id, routeNm = s.routeNm,
                    routeTypeCd = a.routeTypeCd.ifEmpty { s.routeTypeCd },
                    stationName = s.stationName, directionLabel = s.directionLabel,
                    etaMin = a.predictTime1, locationNo1 = a.locationNo1, stationNm1 = a.stationNm1,
                    remainSeat1 = a.remainSeat1, nextMin2 = a.predictTime2, updatedAt = now, error = ""
                )
            }
    }
}

// ───────────────────────────── 백업 JSON ─────────────────────────────

object BackupCodec {
    const val APP_NAME = "버스에타"
    const val VERSION = 1

    fun encode(settings: List<BusSetting>, g: GlobalSettings, exportedAt: Long): String {
        val root = JSONObject()
        root.put("app", APP_NAME)
        root.put("version", VERSION)
        root.put("exportedAt", exportedAt)
        root.put("global", g.toJson())
        val arr = JSONArray()
        for (s in settings) arr.put(s.toJson())
        root.put("settings", arr)
        return root.toString(2)
    }

    data class Decoded(val settings: List<BusSetting>, val global: GlobalSettings?)

    /** 망가진 파일이면 IllegalArgumentException */
    fun decode(text: String): Decoded {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("빈 파일이에요")
        val root = try {
            JSONObject(trimmed)
        } catch (e: Exception) {
            throw IllegalArgumentException("백업 JSON 형식이 아니에요")
        }
        if (root.optString("app") != APP_NAME) throw IllegalArgumentException("버스에타 백업 파일이 아니에요")
        val ver = root.optInt("version", 0)
        if (ver < 1 || ver > VERSION) throw IllegalArgumentException("지원하지 않는 백업 버전이에요")
        val arr = root.optJSONArray("settings") ?: throw IllegalArgumentException("설정 목록이 없어요")
        val out = ArrayList<BusSetting>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val s = try { BusSetting.fromJson(o) } catch (e: Exception) { continue }
            if (s.routeId.isEmpty() || s.stationId.isEmpty()) continue
            out.add(s)
        }
        val g = root.optJSONObject("global")?.let { GlobalSettings.fromJson(it) }
        return Decoded(out, g)
    }
}

// ───────────────────────────── 경기버스정보 응답 파싱 ─────────────────────────────

/**
 * 경기버스정보 공개 주소(schBusAPI.action)의 JSON 응답을 순수 함수로 해석한다.
 * 실제로 쓰는 명령은 모두 JSON 응답이며(searchAllJson·searchRouteJson·searchBusStationJson),
 * XML 명령은 제공되지 않아 HTML/XML 오류 페이지가 오면 GbisParseException 으로 거절한다.
 */
object GbisParser {
    class GbisParseException(message: String) : Exception(message)

    private fun str(o: JSONObject, key: String): String {
        if (o.isNull(key)) return ""
        val v = o.optString(key, "").trim()
        return if (v == "null") "" else v
    }

    private fun int(o: JSONObject, key: String, def: Int): Int =
        str(o, key).toIntOrNull() ?: def

    private fun double(o: JSONObject, key: String, def: Double): Double =
        str(o, key).toDoubleOrNull() ?: def

    private fun root(text: String): JSONObject {
        val t = text.trim()
        if (!t.startsWith("{")) throw GbisParseException("경기버스정보 응답이 JSON 이 아니에요")
        return try {
            JSONObject(t)
        } catch (e: Exception) {
            throw GbisParseException("경기버스정보 응답을 읽지 못했어요")
        }
    }

    /** searchAllJson 응답 → 노선 목록 */
    fun parseRoutes(text: String): List<RouteInfo> {
        val res = root(text).optJSONObject("result") ?: return emptyList()
        val list = res.optJSONObject("busRoute")?.optJSONArray("list") ?: return emptyList()
        val out = ArrayList<RouteInfo>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val id = str(o, "routeId")
            if (id.isEmpty()) continue
            out.add(
                RouteInfo(
                    routeId = id,
                    routeNm = str(o, "routeNm"),
                    region = str(o, "routeRegoin").ifEmpty { str(o, "regionName") },
                    routeTypeCd = str(o, "routeTp").ifEmpty { str(o, "routeTypeCd") }
                )
            )
        }
        return out
    }

    /** searchRouteJson 응답 → 방향(회차점 순번)과 정류장 목록 */
    fun parseRouteDetail(text: String): RouteDetail? {
        val res = root(text).optJSONObject("result") ?: return null
        val gg = res.optJSONObject("gg")?.optJSONObject("route")
        if (gg == null || gg.length() == 0) return null
        val arr = res.optJSONArray("estimateTime") ?: return null
        val stops = ArrayList<StopInfo>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sid = str(o, "stationId")
            if (sid.isEmpty()) continue
            stops.add(StopInfo(stationId = sid, name = str(o, "stationNm"), staOrder = int(o, "staOrder", 0)))
        }
        val turnSeq = int(gg, "turnSeq", 0)
        val startName = str(gg, "stStaNm").ifEmpty { stops.firstOrNull()?.name ?: "" }
        val farName = stops.firstOrNull { it.staOrder == turnSeq }?.name ?: (stops.lastOrNull()?.name ?: "")
        return RouteDetail(
            routeId = str(gg, "routeId"),
            routeNm = str(gg, "routeNm"),
            turnSeq = turnSeq,
            startName = startName,
            farName = farName,
            stops = stops,
            routeTypeCd = str(gg, "routeTypeCross").ifEmpty { str(gg, "routeTypeCd") }
        )
    }

    /** searchBusStationJson 응답 → 정류장에 오는 버스 도착 정보 */
    fun parseArrivals(text: String): List<Arrival> {
        val res = root(text).optJSONObject("result") ?: return emptyList()
        val arr = res.optJSONArray("busArrivalInfo") ?: return emptyList()
        val out = ArrayList<Arrival>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rid = str(o, "routeId")
            if (rid.isEmpty()) continue
            out.add(
                Arrival(
                    routeId = rid,
                    routeNm = str(o, "routeName"),
                    routeDestName = str(o, "routeDestName"),
                    predictTime1 = int(o, "predictTime1", -1),
                    predictTime2 = int(o, "predictTime2", -1),
                    plateNo1 = str(o, "plateNo1"),
                    plateNo2 = str(o, "plateNo2"),
                    locationNo1 = int(o, "locationNo1", 0),
                    locationNo2 = int(o, "locationNo2", 0),
                    stationNm1 = str(o, "stationNm1"),
                    stationNm2 = str(o, "stationNm2"),
                    vehId1 = str(o, "vehId1"),
                    vehId2 = str(o, "vehId2"),
                    remainSeat1 = int(o, "remainSeatCnt1", -1),
                    remainSeat2 = int(o, "remainSeatCnt2", -1),
                    endBus1 = str(o, "endBus1") == "1",
                    endBus2 = str(o, "endBus2") == "1",
                    firstTime = str(o, "firstTime"),
                    lastTime = str(o, "lastTime"),
                    flag = str(o, "flag"),
                    routeTypeCd = str(o, "routeTypeCd")
                )
            )
        }
        return out
    }

    /** 정류장 이름 등 부가 정보가 필요할 때 쓰는 응답 확인 */
    fun parseStationName(text: String): String? =
        root(text).optJSONObject("result")?.let { str(it, "stationNm").ifEmpty { null } }

    /** 노선 검색 결과에서 좌표 계산용 여부와 무관하게 첫 노선 하나 */
    fun firstRouteId(text: String): String? = parseRoutes(text).firstOrNull()?.routeId
}
