package com.happybrown.busarrival

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GbisParserTest {

    // 실제 schBusAPI.action 응답에서 따온 형태
    private val routeSearchJson = """
        {"result":{"poi":{"count":0,"pageOfPOI":"1","list":[]},
        "busRoute":{"count":2,"busType":"","totalCount":"2","pageOfRoute":"1","list":[
          {"routeRegoin":"구리, 남양주, 서울","startLon":"14160438.6","routeTp":"11","siFlag":"2","routeTpCross":"3","startLat":"4543606.1","routeId":"222000076","endLon":"14140532.7","endLat":"4508730.1","routeNm":"7007","adminNm":"경기도 남양주시"},
          {"routeRegoin":"과천, 서울, 성남, 용인, 의왕","startLon":"14151564.3","routeTp":"11","siFlag":"2","routeTpCross":"3","startLat":"4484110.7","routeId":"228000393","endLon":"14129451.4","endLat":"4512348.4","routeNm":"7007-1","adminNm":"경기도 용인시"}
        ]},"busStation":{"count":10,"list":[]}}}
    """.trimIndent()

    private val routeDetailJson = """
        {"result":{"realTime":{"count":0},"estimateTime":[
          {"stationNm":"단국대.치과병원","ptts":"28","length":"0","stationId":"228001736","routeId":"228000393","staOrder":"1"},
          {"stationNm":"단국대정문","ptts":"106","length":"140","stationId":"228001978","routeId":"228000393","staOrder":"2"},
          {"stationNm":"한국거래소","ptts":"90","length":"200","stationId":"228001000","routeId":"228000393","staOrder":"3"}
        ],"separation":[{"routeId":"228000393","sepYN":"N"}],
        "gg":{"routeTypeCd":"11","route":{"region":"과천,서울,성남,용인,의왕","routeId":"228000393","turnSeq":"2","stStaNm":"단국대.치과병원","routeNm":"7007-1","routeTypeCross":"3","lastStaNm":"단국대.치과병원"}}},
        "success":true}
    """.trimIndent()

    private val arrivalsJson = """
        {"result":{"busArrivalInfo":[
          {"remainSeatCnt1":"","delayYn1":"","endBus1":"","garageTurnFlag":"N","endBus2":"","remainSeatCnt2":"","runBusFlag":"1",
           "stationId":"228001736","routeDestId":"104000137","routeId":"206000007","drvEnd":"N","plateType1":null,"routeTypeCd":"11",
           "routeDestName":"건대입구역1번출구","turnSeq":"37","plateNo2":"","plateNo1":"","stationNm1":"","stationNm2":"",
           "lastTime":"23:20","locationNo2":"","locationNo1":"","routeTypeCross":"3","vehId2":"","firstTime":"05:00",
           "predictTime2":"","vehId1":"","flag":"PASS","crowded1":"","predictTime1":"","density1":"","staOrder":"1","routeName":"102"},
          {"remainSeatCnt1":"12","endBus1":"1","endBus2":"0","stationId":"228001736","routeId":"228000393","routeTypeCd":"14",
           "routeDestName":"강남역","plateNo1":"경기74바1234","plateNo2":"경기74바5678","stationNm1":"단국대정문","stationNm2":"한국거래소",
           "lastTime":"23:50","locationNo1":"3","locationNo2":"8","vehId1":"V100","vehId2":"V200","firstTime":"05:00",
           "predictTime2":"23","flag":"RUN","crowded1":"2","predictTime1":"7","remainSeatCnt2":"-1","routeName":"7007-1"}
        ],"count":2,"stationNm":"단국대.치과병원","stationId":"228001736","busStationInfo":[]},"success":true}
    """.trimIndent()

    @Test
    fun parsesRouteSearch() {
        val routes = GbisParser.parseRoutes(routeSearchJson)
        assertEquals(2, routes.size)
        assertEquals("7007-1", routes[1].routeNm)
        assertEquals("228000393", routes[1].routeId)
        assertEquals("과천, 서울, 성남, 용인, 의왕", routes[1].region)
        assertEquals("11", routes[1].routeTypeCd)
    }

    @Test
    fun parsesRouteDetailWithTurnStops() {
        val d = GbisParser.parseRouteDetail(routeDetailJson)
        assertNotNull(d)
        d!!
        assertEquals("7007-1", d.routeNm)
        assertEquals(2, d.turnSeq)
        assertEquals("단국대.치과병원", d.startName)
        assertEquals("단국대정문", d.farName)
        assertEquals(3, d.stops.size)
        assertEquals("228001736", d.stops[0].stationId)
        assertEquals(3, d.stops[2].staOrder)
        // routeTypeCross("3") 가 아니라 result.gg.routeTypeCd("11") 를 노선 유형으로 읽는다
        assertEquals("11", d.routeTypeCd)
    }

    @Test
    fun parsesArrivalsWithEmptyAndMissingValues() {
        val list = GbisParser.parseArrivals(arrivalsJson)
        assertEquals(2, list.size)

        val empty = list[0]
        assertEquals("102", empty.routeNm)
        assertEquals(-1, empty.predictTime1)
        assertEquals(-1, empty.predictTime2)
        assertEquals(-1, empty.remainSeat1)
        assertEquals(0, empty.locationNo1)
        assertEquals("", empty.plateNo1)
        assertFalse(empty.endBus1)
        assertEquals("11", empty.routeTypeCd)
        assertEquals("PASS", empty.flag)
        assertEquals("1", empty.runBusFlag)

        val run = list[1]
        assertEquals("7007-1", run.routeNm)
        assertEquals(7, run.predictTime1)
        assertEquals(23, run.predictTime2)
        assertEquals(3, run.locationNo1)
        assertEquals("단국대정문", run.stationNm1)
        assertEquals(12, run.remainSeat1)
        assertEquals(-1, run.remainSeat2)
        assertEquals("경기74바1234", run.plateNo1)
        assertTrue(run.endBus1)
        assertFalse(run.endBus2)
        assertEquals("V100", run.vehId1)
        assertEquals("14", run.routeTypeCd)
        assertEquals("23:50", run.lastTime)
        assertEquals("", run.runBusFlag)
    }

    @Test
    fun emptyStationMeansNoArrivals() {
        val json = """{"result":{"busArrivalInfo":[],"count":0,"stationNm":"빈 정류장","stationId":"1"}}"""
        assertTrue(GbisParser.parseArrivals(json).isEmpty())
        assertEquals("빈 정류장", GbisParser.parseStationName(json))
    }

    @Test
    fun emptyRouteDetailGgReturnsNull() {
        val json = """{"result":{"realTime":{"count":0},"estimateTime":[],"separation":[{"routeId":"200000001","sepYN":"N"}],"gg":{"route":{},"middlePnt":"0","down":{"count":0,"list":[]},"up":{"count":0,"list":[]}}},"success":true}"""
        assertNull(GbisParser.parseRouteDetail(json))
        assertTrue(GbisParser.parseRoutes(json).isEmpty())
    }

    @Test
    fun htmlOrXmlErrorPageIsRejected() {
        val html = "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.0 Transitional//EN\"><html><head><title>404</title></head></html>"
        val xml = "<?xml version=\"1.0\"?><response><result>error</result></response>"
        for (bad in listOf(html, xml, "", "   ", "not json at all")) {
            try {
                GbisParser.parseArrivals(bad)
                throw AssertionError("예외가 나야 한다")
            } catch (e: GbisParser.GbisParseException) {
                assertNotNull(e.message)
            }
        }
        // 잘린 JSON 도 거절
        try {
            GbisParser.parseRoutes("""{"result":{"busRoute":{"list":[{"routeId":"1"}}""")
            throw AssertionError("예외가 나야 한다")
        } catch (e: GbisParser.GbisParseException) {
            assertNotNull(e.message)
        }
    }

    @Test
    fun missingListKeysReturnEmpty() {
        assertTrue(GbisParser.parseRoutes("""{"result":{}}""").isEmpty())
        assertTrue(GbisParser.parseArrivals("""{"result":{"busArrivalInfo":null}}""").isEmpty())
        assertTrue(GbisParser.parseRoutes("""{"success":true}""").isEmpty())
    }

    @Test
    fun widgetSnapshotFromArrivalAndJsonRoundTrip() {
        val s = BusSetting(
            id = "s1", routeId = "228000393", routeNm = "7007-1", directionLabel = "단국대 방면",
            stationId = "228001736", stationName = "단국대.치과병원", stationLat = 0.0, stationLng = 0.0,
            days = "2,3,4,5,6", startMin = 420, endMin = 540, alertMins = setOf(20, 15), enabled = true,
            routeTypeCd = "14"
        )
        val arrival = GbisParser.parseArrivals(arrivalsJson)[1]
        val snap = WidgetSnapshot.fromArrival(s, arrival, 1234L)
        assertEquals("7007-1", snap.routeNm)
        assertEquals("14", snap.routeTypeCd)
        assertEquals(7, snap.etaMin)
        assertEquals(3, snap.locationNo1)
        assertEquals(12, snap.remainSeat1)
        assertEquals(23, snap.nextMin2)
        assertEquals("RUN", snap.status)
        assertEquals("", snap.error)
        assertEquals(1234L, snap.updatedAt)
        assertEquals(1234L, snap.lastAttemptAt)
        assertEquals(7, snap.lastGoodEtaMin)
        assertEquals(1234L, snap.lastGoodAt)

        val back = WidgetSnapshot.fromJson(snap.toJson())
        assertEquals(snap, back)

        // 목록에 노선이 없으면(통신 실패·미운행) 마지막 성공 시각(0)은 그대로고 시도 시각만 남는다
        val err = WidgetSnapshot.fromArrival(s, null, 5678L)
        assertEquals(-1, err.etaMin)
        assertTrue(err.error.isNotEmpty())
        assertEquals(0L, err.updatedAt)
        assertEquals(5678L, err.lastAttemptAt)
        assertEquals(-1, err.lastGoodEtaMin)
        assertNull(WidgetSnapshot.fromJson(null))

        // PASS 응답은 오류가 아니라 상태(PASS)로 저장된다
        val passArrival = GbisParser.parseArrivals(arrivalsJson)[0]
        val passSetting = s.copy(routeId = "206000007", routeNm = "102")
        val passSnap = WidgetSnapshot.fromArrival(passSetting, passArrival, 9999L)
        assertEquals(-1, passSnap.etaMin)
        assertEquals("PASS", passSnap.status)
        assertEquals("", passSnap.error)
        assertEquals(9999L, passSnap.updatedAt)
    }
}
