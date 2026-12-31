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

    /** 예상 도착 시각 문구. 도착 예정값이 없으면(음수) null — "지금 도착 예정" 모순을 막는다. */
    fun etaClockText(predictTime1: Int, nowMinuteOfDay: Int): String? = when {
        predictTime1 < 0 -> null
        predictTime1 > 0 -> "예상 도착 ${etaClock(nowMinuteOfDay, predictTime1)}"
        else -> "지금 도착 예정"
    }

    /** 마지막 성공 시각으로부터 얼마나 지났는지: "방금" / "3분 전" / "2시간 전" */
    fun ageLabel(sinceMs: Long, nowMs: Long): String {
        if (sinceMs <= 0L) return ""
        val min = ((nowMs - sinceMs).coerceAtLeast(0L) / 60000L).toInt()
        return when {
            min < 1 -> "방금"
            min < 60 -> "${min}분 전"
            else -> "${min / 60}시간 전"
        }
    }

    // ── 경기버스정보 flag / runBusFlag / 빈 predictTime1 해석 ──

    val STATUS_PASS = BusStatus(BusStatusKind.PASS, "방금 지나감", "방금 지나갔어요", "다음 차 정보를 기다리는 중이에요")
    val STATUS_STOP = BusStatus(BusStatusKind.STOP, "출발 대기", "출발 대기", "정류장에서 출발을 기다리고 있어요")
    val STATUS_WAIT = BusStatus(BusStatusKind.WAIT, "준비 중", "준비 중", "운행 정보 준비 중이에요")
    val STATUS_PENDING = BusStatus(BusStatusKind.PENDING, "잠시 후 갱신", "잠시 후 갱신", "실시간 도착 정보를 기다리고 있어요")
    private val STATUS_RUN = BusStatus(BusStatusKind.RUN, "", "", "")

    /**
     * GBIS는 노선을 목록에 넣으면서 도착 예정값을 빈 값으로 내려주고 flag 로 상태를 알려 준다.
     *
     * 도착 예정값(predictTime1 >= 0)이 있으면 flag 와 관계없이 항상 RUN(접근 중)이다.
     * 실측(searchBusStationJson, 2026-12-31): flag="PASS" 여도 predictTime1=6·locationNo1=6 처럼
     * 접근 중인 버스의 예측값이 함께 내려온다. flag 는 예측값이 없을(predictTime1 < 0) 때만 본다.
     * PASS → 방금 지나감, STOP → 출발 대기, WAIT → 준비 중, RUN/기타 + 예측 없음 → 잠시 후 갱신.
     */
    fun statusFor(flag: String, runBusFlag: String = "", predictTime1: Int = -1): BusStatus {
        if (predictTime1 >= 0) return STATUS_RUN
        val f = flag.trim().uppercase(Locale.ROOT)
        when (f) {
            "PASS" -> return STATUS_PASS
            "STOP" -> return STATUS_STOP
            "WAIT" -> return STATUS_WAIT
        }
        val r = runBusFlag.trim().uppercase(Locale.ROOT)
        if (f.isEmpty() && (r == "0" || r == "N" || r == "FALSE")) return STATUS_WAIT
        return STATUS_PENDING
    }

    /** 스냅샷에 저장한 상태 키(RUN/PASS/STOP/WAIT/PENDING)를 다시 상태로 */
    fun statusForKey(key: String): BusStatus = when (key.trim().uppercase(Locale.ROOT)) {
        "PASS" -> STATUS_PASS
        "STOP" -> STATUS_STOP
        "WAIT" -> STATUS_WAIT
        "PENDING" -> STATUS_PENDING
        else -> STATUS_RUN
    }

    fun statusKey(s: BusStatus): String = s.kind.name
}

/** 도착 정보의 상태 종류. RUN 일 때만 도착 예정값(etaMin)이 유효하다. */
enum class BusStatusKind { RUN, PASS, STOP, WAIT, PENDING }

data class BusStatus(
    val kind: BusStatusKind,
    val badge: String,
    val headline: String,
    val hint: String
) {
    val isRun: Boolean get() = kind == BusStatusKind.RUN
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

    /** 노선도·지도 마커에 붙이는 짧은 좌석 문구: "23석" / "2석" / "만석". 정보가 없으면 null */
    fun shortLabel(remainSeat: Int): String? = when (urgency(remainSeat)) {
        SeatUrgency.FULL -> "만석"
        SeatUrgency.LOW, SeatUrgency.AVAILABLE -> "${remainSeat}석"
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

// ───────────────────────────── 실시간 노선도·지도 (EPSG:3857 → WGS84) ─────────────────────────────

/**
 * 경기버스정보 실시간 위치 좌표는 EPSG:3857(미터)로 내려온다(예: x=14155973, y=4537755).
 * 지도(Leaflet/OpenStreetMap)에 찍으려면 WGS84(위도·경도)로 바꿔야 한다. 순수 계산이라 단위 테스트로 검증한다.
 */
object Mercator {
    private const val EARTH_HALF = 20037508.34

    /**
     * EPSG:3857(x=경도 미터, y=위도 미터) → (위도, 경도).
     * - 이미 WGS84 범위이면(|x|<=180, |y|<=90) 그대로 통과
     * - 0·NaN·무한대·범위 밖 결과는 null
     */
    fun toLatLng(x: Double, y: Double): Pair<Double, Double>? {
        if (!x.isFinite() || !y.isFinite()) return null
        if (x == 0.0 || y == 0.0) return null
        if (kotlin.math.abs(x) <= 180.0 && kotlin.math.abs(y) <= 90.0) return y to x
        val lng = (x / EARTH_HALF) * 180.0
        val lat = (Math.atan(Math.exp((y / EARTH_HALF) * Math.PI)) * 360.0 / Math.PI) - 90.0
        if (!lat.isFinite() || !lng.isFinite()) return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        return lat to lng
    }
}

/**
 * 노선도·지도 화면이 함께 쓰는 순수 판단: 방향 자동 선택, 방향별 버스 거르기, 버스가 어느 정류장에 다가가는지.
 */
object LiveRouteLogic {
    enum class Direction(val label: String, val code: String) {
        UP("상행", "U"), DOWN("하행", "D")
    }

    fun stopsFor(data: LiveRouteData, dir: Direction): List<RouteStopPoint> =
        when (dir) { Direction.UP -> data.upStops; Direction.DOWN -> data.downStops }

    /**
     * targetStationId 가 들어 있는 방향을 고른다.
     * 상행 목록에 있으면 상행, 하행 목록에만 있으면 하행. 어디에도 없으면 정류장이 있는 쪽(기본 상행).
     */
    fun autoDirection(data: LiveRouteData, targetStationId: String): Direction {
        if (targetStationId.isNotEmpty()) {
            if (data.upStops.any { it.stationId == targetStationId }) return Direction.UP
            if (data.downStops.any { it.stationId == targetStationId }) return Direction.DOWN
        }
        return if (data.upStops.isNotEmpty() || data.downStops.isEmpty()) Direction.UP else Direction.DOWN
    }

    /** 이 방향으로 달리는 버스만. dir 값이 비어 있으면 정류장 목록으로 추정한다 */
    fun busesFor(data: LiveRouteData, dir: Direction): List<LiveBus> {
        val stopIds = stopsFor(data, dir).map { it.stationId }.toSet()
        return data.buses.filter { b ->
            when {
                b.dir.equals(dir.code, ignoreCase = true) -> true
                b.dir.isEmpty() -> b.toStationId in stopIds || b.fromStationId in stopIds
                else -> false
            }
        }
    }

    /**
     * 버스가 지금 있는(막 출발한) 정류장의 목록 인덱스.
     * 1) fromStationId 와 같은 정류장 → 2) toStationId 와 같은 정류장 → 3) 좌표상 가장 가까운 정류장 → 없으면 -1
     *
     * 실측(searchRouteJson, 2026-12-31): GBIS 버스는 fromStationId 정류장에 바짝 붙어 있고(8~24m)
     * toStationId 는 다음 정류장(150m~3.6km)이다. toStationId 를 먼저 쓰면 버스가 한 정류장 앞서 표시된다.
     */
    fun anchorStopIndex(stops: List<RouteStopPoint>, bus: LiveBus): Int {
        if (stops.isEmpty()) return -1
        if (bus.fromStationId.isNotEmpty()) {
            val i = stops.indexOfFirst { it.stationId == bus.fromStationId }
            if (i >= 0) return i
        }
        if (bus.toStationId.isNotEmpty()) {
            val i = stops.indexOfFirst { it.stationId == bus.toStationId }
            if (i >= 0) return i
        }
        if (bus.lat != 0.0 || bus.lng != 0.0) {
            var best = -1
            var bestD = Double.MAX_VALUE
            for ((i, s) in stops.withIndex()) {
                if (s.lat == 0.0 && s.lng == 0.0) continue
                val d = Loc.distanceMeters(bus.lat, bus.lng, s.lat, s.lng)
                if (d < bestD) { bestD = d; best = i }
            }
            if (best >= 0) return best
        }
        return -1
    }

    /** 정류장 인덱스 → 그 정류장에 다가가는 버스들. 자리를 못 찾은 버스는 key -1 에 모은다 */
    fun busesByStopIndex(stops: List<RouteStopPoint>, buses: List<LiveBus>): Map<Int, List<LiveBus>> {
        val out = LinkedHashMap<Int, MutableList<LiveBus>>()
        for (b in buses) {
            val idx = anchorStopIndex(stops, b)
            out.getOrPut(idx) { ArrayList() }.add(b)
        }
        return out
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
        if (startMin == endMin) return false
        val days = daySet(daysCsv)
        return if (startMin < endMin) {
            dayOfWeek in days && minuteOfDay in startMin until endMin
        } else {
            // 자정을 넘기는 시간대: 시작 구간은 오늘 요일, 끝 구간(자정 이후)은 전날 요일 기준
            val startDayOk = dayOfWeek in days && minuteOfDay >= startMin
            val prevDay = if (dayOfWeek == Calendar.SUNDAY) Calendar.SATURDAY else dayOfWeek - 1
            val endDayOk = prevDay in days && minuteOfDay < endMin
            startDayOk || endDayOk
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

    /**
     * 다음에 알림 시간대가 시작되는 시점.
     * 지금부터 가장 가까운 '켜진 설정의 시작 시각' 하나를 고른다 (최대 7일 안).
     */
    data class NextWindow(
        /** 지금부터 몇 분 뒤에 시작되는지 (항상 1 이상) */
        val minutesFromNow: Int,
        /** 시작 시각(0..1439) */
        val startMin: Int,
        /** 오늘 · 내일 · 모레 · 화요일 … */
        val dayLabel: String,
        val routeNm: String
    )

    /**
     * 다음 알림 시간대 시작 시점. 켜진 설정 중 요일·시간대가 유효한 것만 보고,
     * 공휴일 건너뛰기가 켜져 있으면 공휴일은 건너뛴다. 없으면 null.
     */
    fun nextWindowStart(
        settings: List<BusSetting>, now: Calendar, skipHolidays: Boolean,
        restingIds: Set<String> = emptySet()
    ): NextWindow? {
        val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        var best: NextWindow? = null
        for (s in settings) {
            if (!s.enabled) continue
            val days = daySet(s.days)
            if (days.isEmpty() || s.startMin == s.endMin) continue
            val cal = now.clone() as Calendar
            for (offset in 0..7) {
                if (offset > 0) cal.add(Calendar.DAY_OF_YEAR, 1)
                val dow = cal.get(Calendar.DAY_OF_WEEK)
                if (dow !in days) continue
                if (skipHolidays && Holidays.isHoliday(dateKey(cal))) continue
                // 오늘만 건너뛰기·오늘 끔 상태인 설정은 오늘은 깨울 필요가 없다
                if (offset == 0 && s.id in restingIds) continue
                val delta = offset * 1440 + s.startMin - nowMin
                if (delta <= 0) continue
                if (best == null || delta < best.minutesFromNow) {
                    best = NextWindow(delta, s.startMin, dayLabel(offset, dow), s.routeNm)
                }
                break
            }
        }
        return best
    }

    fun dayLabel(dayOffset: Int, dayOfWeek: Int): String = when (dayOffset) {
        0 -> "오늘"
        1 -> "내일"
        2 -> "모레"
        else -> (DAY_ORDER.firstOrNull { it.first == dayOfWeek }?.second ?: "") + "요일"
    }

    /** "다음 알림 내일 07:00 · 7007번" */
    fun nextWindowText(n: NextWindow): String {
        val route = if (n.routeNm.isNotEmpty()) " · ${n.routeNm}번" else ""
        return "다음 알림 ${n.dayLabel} ${formatHHmm(n.startMin)}$route"
    }

    /**
     * 다음 시간대 시작 정각(+1초)까지 남은 밀리초.
     * 분 단위 차이만 쓰면 초를 무시해 몇 초 이르거나 늦게 깨므로 현재 시각의 초·밀리초까지 반영한다.
     */
    fun windowDelayMs(next: NextWindow, now: Calendar): Long {
        val nowMs = now.timeInMillis
        val minuteStartMs = nowMs - (now.get(Calendar.SECOND) * 1000L + now.get(Calendar.MILLISECOND))
        val targetMs = minuteStartMs + next.minutesFromNow * 60_000L + 1_000L
        return (targetMs - nowMs).coerceAtLeast(0L)
    }

    fun dateKey(cal: Calendar): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).apply { timeZone = cal.timeZone }.format(cal.time)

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

/**
 * 위젯이 마지막으로 받은 도착 정보.
 * - etaMin/remainSeat1/... : 이번 응답이 RUN 일 때의 현재 값
 * - status : RUN/PASS/STOP/WAIT/PENDING (EtaLogic.statusFor 결과)
 * - updatedAt : 마지막으로 응답을 정상 수신한 시각 (실패 시도 시각으로 덮지 않는다)
 * - lastAttemptAt : 마지막으로 요청을 시도한 시각
 * - lastGood* : 마지막으로 실제 도착 예정값이 유효했던 값과 시각 (통신 실패·PASS 에도 유지)
 */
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
    val nextSeat2: Int = -1,
    val status: String = "",
    val updatedAt: Long = 0L,
    val lastAttemptAt: Long = 0L,
    val error: String = "",
    val refreshing: Boolean = false,
    val lastGoodEtaMin: Int = -1,
    val lastGoodRemainSeat1: Int = -1,
    val lastGoodLocationNo1: Int = 0,
    val lastGoodStationNm1: String = "",
    val lastGoodNextMin2: Int = -1,
    val lastGoodNextSeat2: Int = -1,
    val lastGoodAt: Long = 0L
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
        put("nextSeat2", nextSeat2)
        put("status", status)
        put("updatedAt", updatedAt)
        put("lastAttemptAt", lastAttemptAt)
        put("error", error)
        put("refreshing", refreshing)
        put("lastGoodEtaMin", lastGoodEtaMin)
        put("lastGoodRemainSeat1", lastGoodRemainSeat1)
        put("lastGoodLocationNo1", lastGoodLocationNo1)
        put("lastGoodStationNm1", lastGoodStationNm1)
        put("lastGoodNextMin2", lastGoodNextMin2)
        put("lastGoodNextSeat2", lastGoodNextSeat2)
        put("lastGoodAt", lastGoodAt)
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
                nextSeat2 = o.optInt("nextSeat2", -1),
                status = o.optString("status"),
                updatedAt = o.optLong("updatedAt", 0L),
                lastAttemptAt = o.optLong("lastAttemptAt", 0L),
                error = o.optString("error"),
                refreshing = o.optBoolean("refreshing", false),
                lastGoodEtaMin = o.optInt("lastGoodEtaMin", -1),
                lastGoodRemainSeat1 = o.optInt("lastGoodRemainSeat1", -1),
                lastGoodLocationNo1 = o.optInt("lastGoodLocationNo1", 0),
                lastGoodStationNm1 = o.optString("lastGoodStationNm1"),
                lastGoodNextMin2 = o.optInt("lastGoodNextMin2", -1),
                lastGoodNextSeat2 = o.optInt("lastGoodNextSeat2", -1),
                lastGoodAt = o.optLong("lastGoodAt", 0L)
            )
        }

        /** 이전 스냅샷 없이 한 번 받은 결과로 만든다 (테스트·단발 호출용) */
        fun fromArrival(s: BusSetting, a: Arrival?, now: Long, error: String = ""): WidgetSnapshot =
            fromFetch(null, s, a, now, error)

        /**
         * 도착 정보 갱신 결과를 이전 스냅샷에 이어 붙인다.
         * - RUN 이고 예측값이 있으면 현재 값과 lastGood 을 갱신하고 updatedAt=now
         * - PASS/STOP/WAIT/PENDING 이면 현재 etaMin 은 -1 이지만 lastGood 과 updatedAt=now(정상 응답)은 유지
         * - a == null (통신 실패·목록에 없음) 이면 lastGood 과 updatedAt(마지막 성공 시각)을 그대로 둔다
         */
        fun fromFetch(prev: WidgetSnapshot?, s: BusSetting, a: Arrival?, now: Long, error: String = ""): WidgetSnapshot {
            val same = prev != null && prev.settingId == s.id
            if (a == null) {
                return WidgetSnapshot(
                    settingId = s.id, routeNm = s.routeNm, routeTypeCd = s.routeTypeCd,
                    stationName = s.stationName, directionLabel = s.directionLabel,
                    etaMin = -1,
                    status = if (same) prev!!.status else "",
                    updatedAt = if (same) prev!!.updatedAt else 0L,
                    lastAttemptAt = now,
                    error = error.ifEmpty { "지금은 이 노선 도착 정보가 없어요" },
                    refreshing = false,
                    lastGoodEtaMin = if (same) prev!!.lastGoodEtaMin else -1,
                    lastGoodRemainSeat1 = if (same) prev!!.lastGoodRemainSeat1 else -1,
                    lastGoodLocationNo1 = if (same) prev!!.lastGoodLocationNo1 else 0,
                    lastGoodStationNm1 = if (same) prev!!.lastGoodStationNm1 else "",
                    lastGoodNextMin2 = if (same) prev!!.lastGoodNextMin2 else -1,
                    lastGoodNextSeat2 = if (same) prev!!.lastGoodNextSeat2 else -1,
                    lastGoodAt = if (same) prev!!.lastGoodAt else 0L
                )
            }
            val st = EtaLogic.statusFor(a.flag, a.runBusFlag, a.predictTime1)
            val routeType = a.routeTypeCd.ifEmpty { s.routeTypeCd }
            if (st.isRun) {
                return WidgetSnapshot(
                    settingId = s.id, routeNm = s.routeNm, routeTypeCd = routeType,
                    stationName = s.stationName, directionLabel = s.directionLabel,
                    etaMin = a.predictTime1, locationNo1 = a.locationNo1, stationNm1 = a.stationNm1,
                    remainSeat1 = a.remainSeat1, nextMin2 = a.predictTime2,
                    nextSeat2 = a.remainSeat2,
                    status = EtaLogic.statusKey(st),
                    updatedAt = now, lastAttemptAt = now, error = "", refreshing = false,
                    lastGoodEtaMin = a.predictTime1, lastGoodRemainSeat1 = a.remainSeat1,
                    lastGoodLocationNo1 = a.locationNo1, lastGoodStationNm1 = a.stationNm1,
                    lastGoodNextMin2 = a.predictTime2, lastGoodNextSeat2 = a.remainSeat2, lastGoodAt = now
                )
            }
            return WidgetSnapshot(
                settingId = s.id, routeNm = s.routeNm, routeTypeCd = routeType,
                stationName = s.stationName, directionLabel = s.directionLabel,
                etaMin = -1, remainSeat1 = a.remainSeat1,
                status = EtaLogic.statusKey(st),
                updatedAt = now, lastAttemptAt = now, error = "", refreshing = false,
                lastGoodEtaMin = if (same) prev!!.lastGoodEtaMin else -1,
                lastGoodRemainSeat1 = if (same) prev!!.lastGoodRemainSeat1 else -1,
                lastGoodLocationNo1 = if (same) prev!!.lastGoodLocationNo1 else 0,
                lastGoodStationNm1 = if (same) prev!!.lastGoodStationNm1 else "",
                lastGoodNextMin2 = if (same) prev!!.lastGoodNextMin2 else -1,
                lastGoodNextSeat2 = if (same) prev!!.lastGoodNextSeat2 else -1,
                lastGoodAt = if (same) prev!!.lastGoodAt else 0L
            )
        }

        /** 탭 즉시 표시할 '갱신 중' 상태. 이전 값은 그대로 두고 refreshing 만 켠다. */
        fun startRefreshing(prev: WidgetSnapshot?, now: Long): WidgetSnapshot? =
            prev?.copy(refreshing = true, lastAttemptAt = now)

        /** 통신 실패·반경 밖 등 오류를 기록하되 마지막 정상값과 성공 시각은 유지한다 */
        fun fromError(prev: WidgetSnapshot?, s: BusSetting, now: Long, error: String): WidgetSnapshot =
            fromFetch(prev, s, null, now, error)
    }
}

// ───────────────────────────── 요청 순번(최신 응답만 반영) ─────────────────────────────

/** 새로고침 요청마다 번호를 매겨 가장 최근 요청의 응답만 화면에 반영한다 */
class RequestGuard {
    private var seq: Long = 0L

    fun next(): Long {
        seq += 1
        return seq
    }

    /** 진행 중인 요청을 무효화한다 (정류장 변경 등) */
    fun invalidate() {
        seq += 1
    }

    fun isLatest(token: Long): Boolean = token == seq
}

// ───────────────────────────── 시간대 자동 전환 정류장 선택 ─────────────────────────────

/**
 * 지금 시각 기준의 날짜·요일·분·공휴일 휴식 상태.
 * [StopSelector.nowContext] 로 Calendar 에서 바로 만들고, 단위 테스트에서는 직접 만들어 쓴다.
 */
data class TimeContext(
    /** "yyyy-MM-dd" 오늘 날짜 */
    val today: String,
    /** Calendar.DAY_OF_WEEK (1=일 ... 7=토) */
    val dayOfWeek: Int,
    /** 0..1439, 자정부터 지난 분 */
    val minuteOfDay: Int,
    /** 공휴일이라 알림·시간대를 쉬는 날인지 (skipHolidays && Holidays.isHoliday) */
    val holidayRest: Boolean = false
)

/**
 * 앱(모니터링 히어로)과 홈 화면 위젯이 함께 쓰는 정류장 선택 로직.
 *
 * 우선순위
 *  0. 알림을 눌러 들어온 override (앱 전용·임시)
 *  1. 지금 시간대에 활성인 정류장 — 여럿이면 위치상 가장 가까운 곳 → 고정(★) → 목록 순서
 *  2. 고정(★) — 켜진 설정 중 첫 번째
 *  3. 현재 위치에서 가장 가까운 켜진 설정 (좌표가 있는 설정만, 거의 같은 거리면 lastHeroId)
 *  4. 첫 켜진 설정 (위치를 모르거나 좌표가 없을 때만 lastHeroId 참고)
 *
 * 활성 시간대 판정은 AlertWorker 와 똑같은 ScheduleLogic.isInWindow(자정 넘김 포함)·isRestingToday·
 * Holidays.isHoliday 를 그대로 재사용한다.
 */
object StopSelector {

    fun nowContext(cal: Calendar, skipHolidays: Boolean): TimeContext {
        val today = ScheduleLogic.dateKey(cal)
        return TimeContext(
            today = today,
            dayOfWeek = cal.get(Calendar.DAY_OF_WEEK),
            minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE),
            holidayRest = skipHolidays && Holidays.isHoliday(today)
        )
    }

    /** 오늘 쉬는(오늘만 건너뜀 skipDate · 오늘 끔 done) 설정 id 집합 */
    fun restingIds(settings: List<BusSetting>, today: String, stateOf: (String) -> JSONObject): Set<String> =
        settings.filter { ScheduleLogic.isRestingToday(stateOf(it.id), today) }.map { it.id }.toSet()

    /** 이 설정이 지금 시간대에 활성인지: 켜져 있고 · 오늘 쉬지 않았고 · 공휴일 휴식이 아니고 · 요일·시간대 안 */
    fun isActiveNow(s: BusSetting, ctx: TimeContext, restingIds: Set<String>): Boolean {
        if (!s.enabled) return false
        if (ctx.holidayRest) return false
        if (s.id in restingIds) return false
        return ScheduleLogic.isInWindow(s.days, s.startMin, s.endMin, ctx.dayOfWeek, ctx.minuteOfDay)
    }

    fun pick(
        settings: List<BusSetting>,
        loc: Pair<Double, Double>?,
        ctx: TimeContext,
        restingIds: Set<String> = emptySet(),
        lastHeroId: String? = null,
        overrideId: String? = null
    ): BusSetting? {
        if (settings.isEmpty()) return null

        // 0. 알림을 눌러 들어온 정류장은 잠시 그 설정을 보여 준다 (앱 전용, 화면을 벗어나면 해제)
        if (!overrideId.isNullOrEmpty()) {
            (settings.firstOrNull { it.enabled && it.id == overrideId }
                ?: settings.firstOrNull { it.id == overrideId })?.let { return it }
        }

        val enabledPool = settings.filter { it.enabled }
        // 켜진 설정이 하나도 없으면 첫 설정으로 폴백 (기존 동작 유지)
        if (enabledPool.isEmpty()) return settings.first()

        // 1. 지금 시간대에 활성인 정류장 — 지난 시간대의 lastHeroId·고정(★)보다 우선한다
        val active = enabledPool.filter { isActiveNow(it, ctx, restingIds) }
        if (active.isNotEmpty()) {
            nearestTo(active, loc)?.let { return it }
            active.firstOrNull { it.pinned }?.let { return it }
            return active.first()
        }

        // 2. 고정(★)
        enabledPool.firstOrNull { it.pinned }?.let { return it }

        // 3. 현재 위치에서 가장 가까운 켜진 설정. 어제 보던 lastHeroId 가 여기를 막지 않는다
        nearestTo(enabledPool, loc, lastHeroId)?.let { return it }

        // 4. 첫 켜진 설정 — 위치를 모를 때(또는 좌표가 없을 때)만 lastHeroId 를 참고한다
        if (!lastHeroId.isNullOrEmpty()) {
            enabledPool.firstOrNull { it.id == lastHeroId }?.let { return it }
        }
        return enabledPool.first()
    }

    /**
     * 날짜·시간대·공휴일·오늘 건너뛰기 변화로 지금 보여 줄 정류장이 바뀌어야 하는지.
     * 앱의 분 티커가 이 값이 true 일 때 히어로를 다시 고른다. 알림 override 중에는 바꾸지 않는다.
     */
    fun shouldSwitchHero(
        currentHeroId: String?,
        overrideActive: Boolean,
        settings: List<BusSetting>,
        loc: Pair<Double, Double>?,
        ctx: TimeContext,
        restingIds: Set<String> = emptySet(),
        lastHeroId: String? = null
    ): Boolean {
        if (overrideActive) return false
        return pick(settings, loc, ctx, restingIds, lastHeroId)?.id != currentHeroId
    }

    /**
     * loc 가 있고 좌표가 유효한 설정이 있으면 가장 가까운 설정을 고른다.
     * 거리가 같으면(1m 이내) lastHeroId 를, 그것도 없으면 목록 순서를 따른다.
     * loc 가 없거나 좌표가 있는 설정이 없으면 null.
     */
    private fun nearestTo(
        pool: List<BusSetting>,
        loc: Pair<Double, Double>?,
        lastHeroId: String? = null
    ): BusSetting? {
        if (loc == null) return null
        val withDist = pool.filter { it.stationLat != 0.0 && it.stationLng != 0.0 }
            .map { it to Loc.distanceMeters(loc.first, loc.second, it.stationLat, it.stationLng) }
        if (withDist.isEmpty()) return null
        val min = withDist.minOf { it.second }
        val tied = withDist.filter { it.second - min <= 1.0 }.map { it.first }
        if (!lastHeroId.isNullOrEmpty()) tied.firstOrNull { it.id == lastHeroId }?.let { return it }
        return tied.first()
    }
}

// ───────────────────────────── 백그라운드 위치 조회 최소화 ─────────────────────────────

/**
 * 백그라운드 작업(AlertWorker)이 위치(LocationManager)를 꼭 필요할 때만 조회하도록 돕는 순수 판단.
 * 안드로이드 클래스에 기대지 않아 JVM 단위 테스트로 그대로 검증한다.
 */
object LocationGate {
    /**
     * 이 설정에 대해 지금 '정류장 반경 밖' 판정이 필요한지.
     * 위치 기반 차단이 켜져 있고 · 설정이 켜져 있고 · 공휴일 휴식이 아니고 ·
     * 오늘 쉬지 않았고 · 정류장 좌표가 유효하고 · 지금이 알림 시간대 안일 때만 true.
     * 하나라도 아니면 이번 주기에 위치를 물어보지 않는다.
     */
    fun needsRadiusCheck(
        locationOff: Boolean,
        holidayRest: Boolean,
        restingToday: Boolean,
        s: BusSetting,
        dayOfWeek: Int,
        minuteOfDay: Int
    ): Boolean {
        if (!locationOff || !s.enabled || holidayRest || restingToday) return false
        if (s.stationLat == 0.0 || s.stationLng == 0.0) return false
        return ScheduleLogic.isInWindow(s.days, s.startMin, s.endMin, dayOfWeek, minuteOfDay)
    }

    /**
     * 지금 위치가 정류장 반경 밖이면 그 거리(m), 아니면 null.
     * 반경 자동 끄기가 꺼져 있거나(radiusM <= 0), 위치를 모르거나, 정류장 좌표가 없으면 판정하지 않는다.
     * 앱 화면과 위젯이 같은 기준을 쓰도록 여기에 둔다.
     */
    fun farDistance(s: BusSetting, loc: Pair<Double, Double>?, radiusM: Int): Double? {
        if (radiusM <= 0 || loc == null) return null
        if (s.stationLat == 0.0 || s.stationLng == 0.0) return null
        val d = Loc.distanceMeters(loc.first, loc.second, s.stationLat, s.stationLng)
        return if (d > radiusM) d else null
    }
}

/**
 * 필요할 때 한 번만 값을 구하는 지연 로더.
 * AlertWorker 가 한 주기 안에서 위치(LocationManager) 조회를 최대 한 번만 하도록 감싼다.
 */
class LazyLoc(private val fetch: () -> Pair<Double, Double>?) {
    private var loaded = false
    private var value: Pair<Double, Double>? = null

    /** 이미 불러왔을 때만 값. 아직 안 불러왔으면 조회를 유발하지 않고 null */
    val loadedValue: Pair<Double, Double>? get() = if (loaded) value else null

    fun get(): Pair<Double, Double>? {
        if (!loaded) {
            value = fetch()
            loaded = true
        }
        return value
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
        // 노선 유형(routeTypeCd)은 result.gg 에 바로 붙어 있다. gg.route 안의 routeTypeCross 는 다른 값이라 쓰지 않는다.
        val ggWrap = res.optJSONObject("gg") ?: return null
        val gg = ggWrap.optJSONObject("route")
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
            routeTypeCd = str(ggWrap, "routeTypeCd").ifEmpty { str(gg, "routeTypeCd") }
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
                    runBusFlag = str(o, "runBusFlag"),
                    routeTypeCd = str(o, "routeTypeCd")
                )
            )
        }
        return out
    }

    /** 정류장 이름 등 부가 정보가 필요할 때 쓰는 응답 확인 */
    fun parseStationName(text: String): String? =
        root(text).optJSONObject("result")?.let { str(it, "stationNm").ifEmpty { null } }

    // ── searchRouteJson 실시간 노선도·지도 ──

    private fun optDoubleAny(o: JSONObject, key: String): Double {
        if (o.isNull(key)) return Double.NaN
        return when (val v = o.opt(key)) {
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull() ?: Double.NaN
            else -> Double.NaN
        }
    }

    private fun firstArrayDouble(arr: JSONArray?): Double {
        if (arr == null || arr.length() == 0) return Double.NaN
        return when (val v = arr.opt(0)) {
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull() ?: Double.NaN
            else -> Double.NaN
        }
    }

    private fun firstArrayString(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        val s = arr.opt(0)?.toString()?.trim() ?: ""
        return if (s == "null") "" else s
    }

    private fun parseStopPoints(arr: JSONArray?): List<RouteStopPoint> {
        if (arr == null) return emptyList()
        val out = ArrayList<RouteStopPoint>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sid = str(o, "stationId")
            if (sid.isEmpty()) continue
            val ll = Mercator.toLatLng(optDoubleAny(o, "lon"), optDoubleAny(o, "lat"))
            val seq = str(o, "stationSeq").toIntOrNull() ?: (out.size * 2)
            out.add(
                RouteStopPoint(
                    stationId = sid,
                    name = str(o, "stationNm"),
                    stationNo = str(o, "stationNo"),
                    seq = seq,
                    lat = ll?.first ?: 0.0,
                    lng = ll?.second ?: 0.0
                )
            )
        }
        return out
    }

    private fun parseLiveBuses(arr: JSONArray?): List<LiveBus> {
        if (arr == null) return emptyList()
        val out = ArrayList<LiveBus>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val vehId = str(o, "vehId")
            val from = str(o, "fromStationId")
            val to = str(o, "toStationId")
            if (vehId.isEmpty() && from.isEmpty() && to.isEmpty()) continue
            val ll = Mercator.toLatLng(
                firstArrayDouble(o.optJSONArray("busXList")),
                firstArrayDouble(o.optJSONArray("busYList"))
            )
            val seat = str(o, "seat").toIntOrNull() ?: -1
            out.add(
                LiveBus(
                    vehId = vehId,
                    dir = firstArrayString(o.optJSONArray("busDirList")).uppercase(Locale.ROOT),
                    fromStationId = from,
                    toStationId = to,
                    lat = ll?.first ?: 0.0,
                    lng = ll?.second ?: 0.0,
                    remainSeat = if (seat < 0) -1 else seat,
                    density = str(o, "density"),
                    lowFloor = firstArrayString(o.optJSONArray("lowBusYn")).equals("Y", ignoreCase = true)
                )
            )
        }
        return out
    }

    /**
     * searchRouteJson 응답 → 실시간 노선도·지도 데이터.
     * - result.gg.up.list / down.list: 방향별 정류장(좌표는 EPSG:3857 → WGS84)
     * - result.realTime.list: 지금 달리는 버스(위치·방향·남은 좌석)
     * result 가 없거나 노선·정류장 정보가 모두 비어 있으면 null.
     */
    fun parseLiveRoute(text: String): LiveRouteData? {
        val res = root(text).optJSONObject("result") ?: return null
        val gg = res.optJSONObject("gg") ?: JSONObject()
        val route = gg.optJSONObject("route") ?: JSONObject()
        val up = parseStopPoints(gg.optJSONObject("up")?.optJSONArray("list"))
        val down = parseStopPoints(gg.optJSONObject("down")?.optJSONArray("list"))
        val buses = parseLiveBuses(res.optJSONObject("realTime")?.optJSONArray("list"))
        if (route.length() == 0 && up.isEmpty() && down.isEmpty()) return null
        val routeTypeCd = str(gg, "routeTypeCd").ifEmpty { str(route, "routeTypeCd") }
        return LiveRouteData(
            routeId = str(route, "routeId"),
            routeNm = str(route, "routeNm"),
            routeTypeCd = routeTypeCd,
            upStops = up,
            downStops = down,
            buses = buses
        )
    }

    /** 노선 검색 결과에서 좌표 계산용 여부와 무관하게 첫 노선 하나 */
    fun firstRouteId(text: String): String? = parseRoutes(text).firstOrNull()?.routeId
}
