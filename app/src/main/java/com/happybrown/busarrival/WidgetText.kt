package com.happybrown.busarrival

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 홈 화면 위젯 두 종(핵심 2×1 · 상세 4×2)이 함께 쓰는 표시 값 계산.
 * 위젯 화면(RemoteViews)은 여기서 나온 값을 그대로 그리기만 한다.
 * 안드로이드 클래스에 기대지 않아 JVM 단위 테스트로 그대로 검증한다.
 */
object WidgetText {

    const val SEAT_UNKNOWN_DETAIL = "좌석 정보 없음"
    const val NEXT_WAITING = "다음 차 정보 대기 중"
    const val EMPTY_ROUTE = "버스에타"
    const val EMPTY_STATION = "정류장을 추가하고 도착 시간을 확인하세요"
    const val EMPTY_HINT = "탭하면 앱이 열려요"

    /** v0.11.0: 위젯·화면이 매번 새로 만들지 않게 스레드마다 포매터 하나를 재사용한다 */
    private val clockFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm", Locale.KOREA)
    }

    /** "10:24" — 기준 시각 표시 */
    fun clock(ms: Long): String = clockFormat.get()!!.format(Date(ms))

    /**
     * 상세 위젯 큰 ETA 글자 크기(sp).
     * "5분 후"·"곧 도착" 같은 짧은 값은 크게, "방금 지나갔어요"처럼 긴 상태 문구는 줄여 한 줄에 들어가게 한다.
     */
    fun detailEtaSizeSp(text: String): Float = when {
        text.length <= 5 -> 21f
        else -> 14.5f
    }

    /** 핵심 위젯 ETA 글자 크기(sp). 짧은 "5분"은 크게, "방금 통과"·"출발 대기"는 줄여 좌석 pill 과 한 줄에 들어가게 한다. */
    fun compactEtaSizeSp(text: String): Float = when {
        text.length <= 3 -> 18f
        text.length <= 4 -> 15f
        else -> 12.5f
    }

    /** 핵심 위젯 도착 문구: "5분" / "곧 도착" / "방금 통과" / "출발 대기" / "준비 중" / "잠시 후" / "…" / "—" */
    fun compactEta(
        etaMin: Int,
        lastGoodEtaMin: Int,
        statusKey: String,
        hasError: Boolean,
        refreshing: Boolean
    ): String {
        val st = EtaLogic.statusForKey(statusKey)
        if (!hasError && !st.isRun) {
            return when (st.kind) {
                BusStatusKind.PASS -> "방금 통과"
                BusStatusKind.STOP -> "출발 대기"
                BusStatusKind.WAIT -> "준비 중"
                BusStatusKind.PENDING -> "잠시 후"
                else -> "—"
            }
        }
        val show = if (etaMin >= 0) etaMin else lastGoodEtaMin
        if (show >= 0) return if (show <= 0) "곧 도착" else "${show}분"
        if (refreshing) return "…"
        return "—"
    }

    /** 상세 위젯 큰 도착 문구: "5분 후" / "곧 도착" / "방금 지나갔어요" / 상태 문구 / "…" / "—" */
    fun detailEta(
        etaMin: Int,
        lastGoodEtaMin: Int,
        statusKey: String,
        hasError: Boolean,
        refreshing: Boolean
    ): String {
        val st = EtaLogic.statusForKey(statusKey)
        if (!hasError && !st.isRun) return st.headline
        val show = if (etaMin >= 0) etaMin else lastGoodEtaMin
        if (show >= 0) return if (show <= 0) "곧 도착" else "${show}분 후"
        if (refreshing) return "…"
        return "—"
    }

    /** 도착 문구 투명도: 갱신 중이거나 오류 중 마지막 정상값을 흐리게 보여 줄 때 0.55 */
    fun etaAlpha(
        etaMin: Int,
        lastGoodEtaMin: Int,
        statusKey: String,
        hasError: Boolean,
        refreshing: Boolean
    ): Float {
        if (refreshing) return 0.55f
        val st = EtaLogic.statusForKey(statusKey)
        val showingValue = etaMin >= 0 || (!hasError && !st.isRun) || (hasError && lastGoodEtaMin >= 0)
        return if (hasError && showingValue) 0.55f else 1f
    }

    /**
     * 빈좌석 배지를 보여 줄 순간인지.
     * 실제 도착값을 시간으로 보여 줄 때(오류 시에는 마지막 정상값)만 좌석을 함께 보여 준다.
     * PASS·출발 대기 같은 상태 문구일 때는 지난 차의 좌석을 붙이지 않는다.
     */
    fun seatVisible(etaMin: Int, lastGoodEtaMin: Int, statusKey: String, hasError: Boolean): Boolean {
        val st = EtaLogic.statusForKey(statusKey)
        return if (hasError) etaMin >= 0 || lastGoodEtaMin >= 0 else st.isRun && etaMin >= 0
    }

    /** 표시할 빈좌석 값. 좌석을 보여 줄 순간이 아니면 -1 */
    fun seatValue(
        etaMin: Int,
        remainSeat1: Int,
        lastGoodEtaMin: Int,
        lastGoodRemainSeat1: Int,
        statusKey: String,
        hasError: Boolean
    ): Int {
        if (!seatVisible(etaMin, lastGoodEtaMin, statusKey, hasError)) return -1
        return if (etaMin >= 0) remainSeat1 else lastGoodRemainSeat1
    }

    /** 핵심 위젯 좌석 pill: "23석" / "3석" / "만석" — 정보가 없으면 null(숨김) */
    fun compactSeat(remainSeat: Int): String? = SeatLogic.shortLabel(remainSeat)

    /** 상세 위젯 좌석 배지: "23석 여유" / "3석 남음" / "만석" — 정보가 없으면 null */
    fun detailSeat(remainSeat: Int): String? = when (SeatLogic.urgency(remainSeat)) {
        SeatUrgency.FULL -> "만석"
        SeatUrgency.LOW -> "${remainSeat}석 남음"
        SeatUrgency.AVAILABLE -> "${remainSeat}석 여유"
        SeatUrgency.UNKNOWN -> null
    }

    /** 상세 위젯 헤더 시각: "10:24 기준" / "갱신 중…" / "" */
    fun updatedDetail(updatedAt: Long, refreshing: Boolean): String = when {
        refreshing -> "갱신 중…"
        updatedAt > 0L -> clock(updatedAt) + " 기준"
        else -> ""
    }

    /** 핵심 위젯 작은 상태 문구: "10:24" / "갱신 중" / "갱신 실패" / "" */
    fun compactMeta(updatedAt: Long, hasError: Boolean, refreshing: Boolean): String = when {
        refreshing -> "갱신 중"
        hasError -> "갱신 실패"
        updatedAt > 0L -> clock(updatedAt)
        else -> ""
    }

    /**
     * 상세 위젯 하단 다음 차 한 줄:
     * "다음 차 18분 · 15석" / "다음 차 18분" / "다음 차 곧 도착 · 4석" / "다음 차 정보 대기 중"
     * predictTime2 가 0 이면 다음 차가 지금 도착한다는 뜻이라 -1(정보 없음)과 구분한다.
     */
    fun nextBusLabel(nextMin2: Int, nextSeat2: Int): String {
        if (nextMin2 < 0) return NEXT_WAITING
        val head = if (nextMin2 == 0) "다음 차 곧 도착" else "다음 차 ${nextMin2}분"
        val seat = SeatLogic.shortLabel(nextSeat2)
        return if (seat != null) "$head · $seat" else head
    }

    /** 상세 위젯 하단 오른쪽 위치 힌트: "3정류장 전" / "지금 과천시청" / "" */
    fun locationHint(locationNo1: Int, stationNm1: String): String = when {
        locationNo1 > 0 -> "${locationNo1}정류장 전"
        stationNm1.isNotEmpty() -> "지금 $stationNm1"
        else -> ""
    }

    /** 스냅샷 하나로 두 위젯이 함께 쓰는 표시 값을 만든다 */
    fun resolve(snap: WidgetSnapshot?, now: Long): WidgetDisplay {
        if (snap == null) {
            return WidgetDisplay(
                empty = true,
                routeCompact = EMPTY_ROUTE,
                routeDetail = EMPTY_ROUTE,
                routeType = null,
                stationLine = EMPTY_STATION,
                etaCompact = "—",
                etaDetail = "—",
                etaCompactSizeSp = compactEtaSizeSp("—"),
                etaDetailSizeSp = detailEtaSizeSp("—"),
                etaAlpha = 1f,
                seatCompact = null,
                seatDetail = null,
                seatNeutral = false,
                seatUrgency = SeatUrgency.UNKNOWN,
                seatAlpha = 1f,
                updatedDetail = "",
                metaCompact = "",
                nextLine = EMPTY_HINT,
                liveHint = "",
                refreshing = false
            )
        }
        val hasError = snap.error.isNotEmpty()
        val alpha = etaAlpha(snap.etaMin, snap.lastGoodEtaMin, snap.status, hasError, snap.refreshing)
        val etaCompact = compactEta(snap.etaMin, snap.lastGoodEtaMin, snap.status, hasError, snap.refreshing)
        val etaDetail = detailEta(snap.etaMin, snap.lastGoodEtaMin, snap.status, hasError, snap.refreshing)
        val seatOn = seatVisible(snap.etaMin, snap.lastGoodEtaMin, snap.status, hasError)
        val seatVal = seatValue(
            snap.etaMin, snap.remainSeat1, snap.lastGoodEtaMin, snap.lastGoodRemainSeat1, snap.status, hasError
        )
        val route = snap.routeNm.ifEmpty { "노선" }
        val dir = if (snap.directionLabel.isNotEmpty()) " · ${snap.directionLabel}" else ""
        return WidgetDisplay(
            empty = false,
            routeCompact = route,
            routeDetail = "${route}번",
            routeType = RouteTypes.label(snap.routeTypeCd),
            stationLine = "📍 ${snap.stationName}$dir",
            etaCompact = etaCompact,
            etaDetail = etaDetail,
            etaCompactSizeSp = compactEtaSizeSp(etaCompact),
            etaDetailSizeSp = detailEtaSizeSp(etaDetail),
            etaAlpha = alpha,
            seatCompact = if (seatOn) compactSeat(seatVal) else null,
            seatDetail = if (seatOn) detailSeat(seatVal) else null,
            seatNeutral = seatOn && seatVal < 0,
            seatUrgency = SeatLogic.urgency(seatVal),
            seatAlpha = if (alpha < 1f) 0.55f else 1f,
            updatedDetail = updatedDetail(snap.updatedAt, snap.refreshing),
            metaCompact = compactMeta(snap.updatedAt, hasError, snap.refreshing),
            nextLine = if (hasError) snap.error else nextBusLabel(snap.nextMin2, snap.nextSeat2),
            liveHint = when {
                hasError -> EtaLogic.ageLabel(snap.lastGoodAt, now)
                snap.etaMin >= 0 -> locationHint(snap.locationNo1, snap.stationNm1)
                else -> ""
            },
            refreshing = snap.refreshing
        )
    }
}

/** 두 위젯이 RemoteViews 에 그대로 넘기는 표시 값 묶음 */
data class WidgetDisplay(
    val empty: Boolean,
    val routeCompact: String,
    val routeDetail: String,
    val routeType: String?,
    val stationLine: String,
    val etaCompact: String,
    val etaDetail: String,
    val etaCompactSizeSp: Float,
    val etaDetailSizeSp: Float,
    val etaAlpha: Float,
    /** null 이면 핵심 위젯 좌석 pill 숨김 */
    val seatCompact: String?,
    /** null 이면 상세 위젯 좌석 배지 숨김(seatNeutral 이면 "좌석 정보 없음") */
    val seatDetail: String?,
    val seatNeutral: Boolean,
    val seatUrgency: SeatUrgency,
    val seatAlpha: Float,
    val updatedDetail: String,
    val metaCompact: String,
    val nextLine: String,
    val liveHint: String,
    val refreshing: Boolean
)
