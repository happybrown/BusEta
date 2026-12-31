package com.happybrown.busarrival

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTextTest {

    private fun setting(
        id: String = "s1",
        routeNm: String = "7007-1"
    ) = BusSetting(
        id = id, routeId = "R1", routeNm = routeNm, directionLabel = "한국거래소 방면",
        stationId = "ST1", stationName = "판교역.낙생육교·현대백화점", stationLat = 37.42, stationLng = 127.00,
        days = "2,3,4,5,6", startMin = 420, endMin = 540, alertMins = setOf(20, 15),
        enabled = true, pinned = false, routeTypeCd = "14"
    )

    private fun arrival(
        eta: Int = 5,
        seat: Int = 23,
        next2: Int = 18,
        nextSeat2: Int = 15,
        flag: String = "RUN",
        runBusFlag: String = "1",
        locNo: Int = 3,
        stationNm: String = "과천시청"
    ) = Arrival(
        routeId = "R1", routeNm = "7007-1", routeDestName = "강남역",
        predictTime1 = eta, predictTime2 = next2, plateNo1 = "경기74바1234", plateNo2 = "",
        locationNo1 = locNo, locationNo2 = 8, stationNm1 = stationNm, stationNm2 = "다음역",
        vehId1 = "V1", vehId2 = "V2", remainSeat1 = seat, remainSeat2 = nextSeat2,
        endBus1 = false, endBus2 = false, firstTime = "05:00", lastTime = "23:50",
        flag = flag, runBusFlag = runBusFlag, routeTypeCd = "14"
    )

    // ── 도착 문구: 핵심(짧게) / 상세(문장) ──

    @Test
    fun compactEtaCoversNormalStatuses() {
        assertEquals("5분", WidgetText.compactEta(5, -1, "RUN", false, false))
        assertEquals("15분", WidgetText.compactEta(15, -1, "RUN", false, false))
        assertEquals("곧 도착", WidgetText.compactEta(0, -1, "RUN", false, false))
        assertEquals("방금 통과", WidgetText.compactEta(-1, -1, "PASS", false, false))
        assertEquals("출발 대기", WidgetText.compactEta(-1, -1, "STOP", false, false))
        assertEquals("준비 중", WidgetText.compactEta(-1, -1, "WAIT", false, false))
        assertEquals("잠시 후", WidgetText.compactEta(-1, -1, "PENDING", false, false))
        // 갱신 중이라도 보여 줄 값이 있으면 값을 그대로 둔다
        assertEquals("5분", WidgetText.compactEta(5, -1, "RUN", false, true))
        // 값 없이 갱신 중이면 …
        assertEquals("…", WidgetText.compactEta(-1, -1, "RUN", false, true))
        assertEquals("—", WidgetText.compactEta(-1, -1, "RUN", false, false))
    }

    @Test
    fun detailEtaCoversNormalStatuses() {
        assertEquals("5분 후", WidgetText.detailEta(5, -1, "RUN", false, false))
        assertEquals("곧 도착", WidgetText.detailEta(0, -1, "RUN", false, false))
        // PASS 는 지난 마지막 정상값(3분 후)이 있어도 지금 상태(방금 지나갔어요)를 큰 글씨로 보여 준다
        assertEquals("방금 지나갔어요", WidgetText.detailEta(-1, 3, "PASS", false, false))
        assertEquals("출발 대기", WidgetText.detailEta(-1, -1, "STOP", false, false))
        assertEquals("준비 중", WidgetText.detailEta(-1, -1, "WAIT", false, false))
        assertEquals("잠시 후 갱신", WidgetText.detailEta(-1, -1, "PENDING", false, false))
        assertEquals("…", WidgetText.detailEta(-1, -1, "", false, true))
        assertEquals("—", WidgetText.detailEta(-1, -1, "", false, false))
    }

    @Test
    fun errorFallsBackToLastGoodEta() {
        // 오류가 나면 마지막 정상값을 흐리게 보여 준다
        assertEquals("5분", WidgetText.compactEta(-1, 5, "RUN", true, false))
        assertEquals("5분 후", WidgetText.detailEta(-1, 5, "RUN", true, false))
        assertEquals(0.55f, WidgetText.etaAlpha(-1, 5, "RUN", true, false))
        // 마지막 정상값도 없으면 —
        assertEquals("—", WidgetText.compactEta(-1, -1, "RUN", true, false))
        assertEquals("—", WidgetText.detailEta(-1, -1, "RUN", true, false))
        assertEquals(1f, WidgetText.etaAlpha(-1, -1, "RUN", true, false))
    }

    @Test
    fun etaAlphaDimsOnlyWhenRefreshingOrErrorWithValue() {
        assertEquals(1f, WidgetText.etaAlpha(5, -1, "RUN", false, false))
        assertEquals(0.55f, WidgetText.etaAlpha(5, -1, "RUN", false, true))
        // PASS 상태 문구는 흐리지 않는다
        assertEquals(1f, WidgetText.etaAlpha(-1, 3, "PASS", false, false))
        // PASS 인데 갱신 중이면 흐리게
        assertEquals(0.55f, WidgetText.etaAlpha(-1, 3, "PASS", false, true))
    }

    @Test
    fun etaSizeShrinksForLongPhrase() {
        assertEquals(21f, WidgetText.detailEtaSizeSp("5분 후"))
        assertEquals(21f, WidgetText.detailEtaSizeSp("곧 도착"))
        assertEquals(21f, WidgetText.detailEtaSizeSp("10분 후"))
        // "방금 지나갔어요" 는 21sp 로는 오른쪽 칸을 너무 먹어 줄인다
        assertEquals(14.5f, WidgetText.detailEtaSizeSp("방금 지나갔어요"))
        assertEquals(14.5f, WidgetText.detailEtaSizeSp("잠시 후 갱신"))

        assertEquals(18f, WidgetText.compactEtaSizeSp("5분"))
        assertEquals(18f, WidgetText.compactEtaSizeSp("15분"))
        assertEquals(15f, WidgetText.compactEtaSizeSp("곧 도착"))
        assertEquals(12.5f, WidgetText.compactEtaSizeSp("방금 통과"))
        assertEquals(12.5f, WidgetText.compactEtaSizeSp("출발 대기"))
    }

    // ── 빈좌석 문구 ──

    @Test
    fun compactSeatIsShortLabel() {
        assertEquals("23석", WidgetText.compactSeat(23))
        assertEquals("3석", WidgetText.compactSeat(3))
        assertEquals("만석", WidgetText.compactSeat(0))
        assertNull(WidgetText.compactSeat(-1))
    }

    @Test
    fun detailSeatHasUrgencyWording() {
        assertEquals("23석 여유", WidgetText.detailSeat(23))
        assertEquals("3석 남음", WidgetText.detailSeat(3))
        assertEquals("만석", WidgetText.detailSeat(0))
        assertNull(WidgetText.detailSeat(-1))
    }

    @Test
    fun seatOnlyShownWhenEtaIsShownAsTime() {
        // 정상 RUN: 좌석 보여 줌
        assertTrue(WidgetText.seatVisible(5, -1, "RUN", false))
        assertEquals(23, WidgetText.seatValue(5, 23, -1, -1, "RUN", false))
        // PASS·출발 대기: 지난 차 좌석을 붙이지 않는다
        assertFalse(WidgetText.seatVisible(-1, 3, "PASS", false))
        assertEquals(-1, WidgetText.seatValue(-1, 2, 3, 2, "PASS", false))
        assertFalse(WidgetText.seatVisible(-1, 3, "STOP", false))
        // 오류로 마지막 정상값을 보여 줄 때는 그때의 좌석을 함께
        assertTrue(WidgetText.seatVisible(-1, 5, "RUN", true))
        assertEquals(8, WidgetText.seatValue(-1, -1, 5, 8, "RUN", true))
        // 오류 + 마지막 정상값 없음: 숨김
        assertFalse(WidgetText.seatVisible(-1, -1, "RUN", true))
    }

    // ── 시각·다음 차·위치 힌트 ──

    @Test
    fun updatedDetailAndCompactMeta() {
        val t = 1_000_000L
        val clock = WidgetText.clock(t)
        assertEquals("$clock 기준", WidgetText.updatedDetail(t, false))
        assertEquals("갱신 중…", WidgetText.updatedDetail(t, true))
        assertEquals("", WidgetText.updatedDetail(0L, false))

        assertEquals(clock, WidgetText.compactMeta(t, false, false))
        assertEquals("갱신 중", WidgetText.compactMeta(t, false, true))
        assertEquals("갱신 실패", WidgetText.compactMeta(t, true, false))
        assertEquals("", WidgetText.compactMeta(0L, false, false))
    }

    @Test
    fun nextBusLabelShowsSeatWhenKnown() {
        assertEquals("다음 차 18분 · 15석", WidgetText.nextBusLabel(18, 15))
        assertEquals("다음 차 18분 · 만석", WidgetText.nextBusLabel(18, 0))
        assertEquals("다음 차 18분", WidgetText.nextBusLabel(18, -1))
        assertEquals("다음 차 정보 대기 중", WidgetText.nextBusLabel(-1, -1))
        assertEquals("다음 차 곧 도착 · 4석", WidgetText.nextBusLabel(0, 4))
        assertEquals("다음 차 곧 도착", WidgetText.nextBusLabel(0, -1))
    }

    @Test
    fun locationHintPrefersRemainingStops() {
        assertEquals("3정류장 전", WidgetText.locationHint(3, "과천시청"))
        assertEquals("지금 과천시청", WidgetText.locationHint(0, "과천시청"))
        assertEquals("", WidgetText.locationHint(0, ""))
    }

    // ── 스냅샷 → 표시 값 ──

    @Test
    fun resolveEmptySnapshotShowsPlaceholders() {
        val d = WidgetText.resolve(null, 1000L)
        assertTrue(d.empty)
        assertEquals("버스에타", d.routeCompact)
        assertEquals("버스에타", d.routeDetail)
        assertNull(d.routeType)
        assertEquals("—", d.etaCompact)
        assertEquals("—", d.etaDetail)
        assertNull(d.seatCompact)
        assertNull(d.seatDetail)
        assertFalse(d.seatNeutral)
        assertEquals("탭하면 앱이 열려요", d.nextLine)
        assertEquals("", d.liveHint)
        assertEquals("", d.updatedDetail)
        assertEquals("", d.metaCompact)
    }

    @Test
    fun resolveNormalRunFillsBothWidgets() {
        val now = 10_000_000L
        val snap = WidgetSnapshot.fromFetch(null, setting(), arrival(), now)
        val d = WidgetText.resolve(snap, now + 30_000L)

        assertFalse(d.empty)
        assertEquals("7007-1", d.routeCompact)
        assertEquals("7007-1번", d.routeDetail)
        assertEquals("광역", d.routeType)
        assertEquals("📍 판교역.낙생육교·현대백화점 · 한국거래소 방면", d.stationLine)
        assertEquals("5분", d.etaCompact)
        assertEquals("5분 후", d.etaDetail)
        assertEquals(18f, d.etaCompactSizeSp)
        assertEquals(21f, d.etaDetailSizeSp)
        assertEquals(1f, d.etaAlpha)
        assertEquals("23석", d.seatCompact)
        assertEquals("23석 여유", d.seatDetail)
        assertFalse(d.seatNeutral)
        assertEquals(SeatUrgency.AVAILABLE, d.seatUrgency)
        assertEquals("다음 차 18분 · 15석", d.nextLine)
        assertEquals("3정류장 전", d.liveHint)
        assertEquals("${WidgetText.clock(now)} 기준", d.updatedDetail)
        assertEquals(WidgetText.clock(now), d.metaCompact)
        assertFalse(d.refreshing)
    }

    @Test
    fun resolvePassShowsStatusAndWaitsForNextBus() {
        val now = 10_000_000L
        val ok = WidgetSnapshot.fromFetch(null, setting(), arrival(eta = 3, seat = 2), now - 60_000L)
        val pass = WidgetSnapshot.fromFetch(ok, setting(), arrival(eta = -1, seat = -1, flag = "PASS", next2 = -1, nextSeat2 = -1), now)
        val d = WidgetText.resolve(pass, now)

        assertEquals("방금 통과", d.etaCompact)
        assertEquals("방금 지나갔어요", d.etaDetail)
        assertEquals(14.5f, d.etaDetailSizeSp)
        assertEquals(12.5f, d.etaCompactSizeSp)
        // 지난 차 좌석을 PASS 화면에 붙이지 않는다
        assertNull(d.seatCompact)
        assertNull(d.seatDetail)
        assertFalse(d.seatNeutral)
        assertEquals("다음 차 정보 대기 중", d.nextLine)
        assertEquals("", d.liveHint)
        assertEquals("${WidgetText.clock(now)} 기준", d.updatedDetail)
    }

    @Test
    fun resolveLowAndFullSeats() {
        val now = 1000L
        val low = WidgetText.resolve(WidgetSnapshot.fromFetch(null, setting(), arrival(seat = 3), now), now)
        assertEquals("3석", low.seatCompact)
        assertEquals("3석 남음", low.seatDetail)
        assertEquals(SeatUrgency.LOW, low.seatUrgency)

        val full = WidgetText.resolve(WidgetSnapshot.fromFetch(null, setting(), arrival(seat = 0), now), now)
        assertEquals("만석", full.seatCompact)
        assertEquals("만석", full.seatDetail)
        assertEquals(SeatUrgency.FULL, full.seatUrgency)
    }

    @Test
    fun resolveUnknownSeatIsNeutralOnDetailAndHiddenOnCompact() {
        val now = 1000L
        val snap = WidgetSnapshot.fromFetch(null, setting(), arrival(seat = -1), now)
        val d = WidgetText.resolve(snap, now)
        assertNull(d.seatCompact)
        assertNull(d.seatDetail)
        assertTrue(d.seatNeutral)
        assertEquals(SeatUrgency.UNKNOWN, d.seatUrgency)
    }

    @Test
    fun resolveErrorShowsLastGoodDimmedAndErrorLine() {
        val t0 = 10_000_000L
        val ok = WidgetSnapshot.fromFetch(null, setting(), arrival(eta = 5, seat = 8), t0)
        val failed = WidgetSnapshot.fromFetch(ok, setting(), null, t0 + 180_000L, "도착 정보를 불러오지 못했어요")
        val d = WidgetText.resolve(failed, t0 + 180_000L)

        assertEquals("5분", d.etaCompact)
        assertEquals("5분 후", d.etaDetail)
        assertEquals(0.55f, d.etaAlpha)
        assertEquals(0.55f, d.seatAlpha)
        assertEquals("8석", d.seatCompact)
        assertEquals("8석 여유", d.seatDetail)
        assertEquals("도착 정보를 불러오지 못했어요", d.nextLine)
        // 마지막 성공(10:00:00)에서 3분 뒤 실패 → 오른쪽 힌트에 경과 시간
        assertEquals("3분 전", d.liveHint)
        assertEquals("갱신 실패", d.metaCompact)
    }

    @Test
    fun resolveRefreshingKeepsValuesDimmed() {
        val now = 10_000_000L
        val ok = WidgetSnapshot.fromFetch(null, setting(), arrival(eta = 4, seat = 9), now)
        val refreshing = WidgetSnapshot.startRefreshing(ok, now + 1000L)!!
        val d = WidgetText.resolve(refreshing, now + 1000L)
        assertEquals("4분", d.etaCompact)
        assertEquals("4분 후", d.etaDetail)
        assertEquals(0.55f, d.etaAlpha)
        assertEquals("9석", d.seatCompact)
        assertEquals("갱신 중…", d.updatedDetail)
        assertEquals("갱신 중", d.metaCompact)
        assertTrue(d.refreshing)
    }

    // ── 스냅샷 저장: 다음 차 좌석까지 이어지고 JSON 왕복에 남는다 ──

    @Test
    fun snapshotStoresNextBusSeatAndRoundTripsJson() {
        val now = 1000L
        val snap = WidgetSnapshot.fromFetch(null, setting(), arrival(next2 = 18, nextSeat2 = 15), now)
        assertEquals(15, snap.nextSeat2)
        assertEquals(15, snap.lastGoodNextSeat2)

        val restored = WidgetSnapshot.fromJson(JSONObject(snap.toJson().toString()))!!
        assertEquals(15, restored.nextSeat2)
        assertEquals(15, restored.lastGoodNextSeat2)
        assertEquals(snap, restored)

        // PASS 뒤에도 마지막 정상값(다음 차 좌석 포함)은 유지된다
        val pass = WidgetSnapshot.fromFetch(snap, setting(), arrival(eta = -1, seat = -1, flag = "PASS", next2 = -1, nextSeat2 = -1), now + 10)
        assertEquals(18, pass.lastGoodNextMin2)
        assertEquals(15, pass.lastGoodNextSeat2)
        assertEquals(-1, pass.nextMin2)
        assertEquals(-1, pass.nextSeat2)
    }

    @Test
    fun oldSnapshotJsonWithoutNextSeatDefaultsToUnknown() {
        val old = JSONObject("{\"settingId\":\"s1\",\"routeNm\":\"7007-1\",\"etaMin\":5,\"status\":\"RUN\"}")
        val snap = WidgetSnapshot.fromJson(old)!!
        assertEquals(-1, snap.nextSeat2)
        assertEquals(-1, snap.lastGoodNextSeat2)
    }
}
