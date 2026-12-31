package com.happybrown.busarrival

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveRouteParserTest {

    // 실제 searchRouteJson 응답(2026-12-31 조회, 7007-1 / routeId 228000393)에서 따온 형태
    private val liveRouteJson = """
        {"result":{"realTime":{"count":4,"busno":[["경기78아2970"]],"list":[
          {"busXList":[14149707],"density":"1","cdmaNo":"","busPosition":["2"],"routeNm":"7007-1","fromStationId":"228001736",
           "lowBusYn":["N"],"busDirList":["U"],"busYList":[4488158],"vehId":"228000949","seat":"37","toStationId":"228001978",
           "reservation":"Y","busNo":["경기78아2970"],"lowPlate":"0","vehType":"3"},
          {"busXList":[14135728],"density":"2","routeNm":"7007-1","fromStationId":"119000289","lowBusYn":["Y"],"busDirList":["D"],
           "busYList":[4508681],"vehId":"228000952","seat":"0","toStationId":"118000064","busNo":["경기78아2973"]},
          {"busXList":[14138055],"density":"1","routeNm":"7007-1","fromStationId":"228001978","lowBusYn":["N"],"busDirList":["U"],
           "busYList":[4494639],"vehId":"228000950","seat":"","toStationId":"228009999","busNo":["경기78아2971"]},
          {"density":"1","routeNm":"7007-1","busDirList":["D"],"vehId":"228000953","seat":"-1","toStationId":"118000070"}
        ]},
        "estimateTime":[{"stationNm":"단국대.치과병원","ptts":"23","length":"0","stationId":"228001736","routeId":"228000393","staOrder":"1"}],
        "gg":{"routeTypeCd":"11",
          "route":{"region":"과천,서울,성남,용인,의왕","routeId":"228000393","turnSeq":"56","stStaNm":"단국대.치과병원","routeNm":"7007-1","lastStaNm":"한국거래소"},
          "up":{"count":3,"list":[
            {"stationNo":"47682","lon":"14151564.35302","stationNm":"단국대.치과병원","stationSeq":"0","gnm":"용인시","stationId":"228001736","estiSeq":"1","lat":"4484110.777303"},
            {"stationNo":"47717","lon":"14151589.422868","stationNm":"단국대정문","stationSeq":"2","gnm":"용인시","stationId":"228001978","estiSeq":"2","lat":"4484271.186622"},
            {"stationNo":"","lon":"","stationNm":"좌표없는정류장","stationSeq":"4","stationId":"228009999","lat":""}
          ]},
          "down":{"count":2,"list":[
            {"stationNo":"","lon":"14129202.523015","stationNm":"여의도역6번출구","stationSeq":"0","gnm":"영등포구","stationId":"118000070","estiSeq":"57","lat":"4511938.308452"},
            {"stationNo":"87087","lon":"14130042.234337","stationNm":"진주아파트","stationSeq":"2","stationId":"118000064","lat":"4511745.309499"}
          ]}
        }},
        "success":true}
    """.trimIndent()

    private fun parsed(): LiveRouteData = GbisParser.parseLiveRoute(liveRouteJson)!!

    // ── Mercator ──

    @Test
    fun mercatorConvertsEpsg3857ToWgs84() {
        // 계획서 기준 좌표: 14155973, 4537755 → 약 37.70°N, 127.16°E
        val a = Mercator.toLatLng(14155973.0, 4537755.0)
        assertNotNull(a)
        assertEquals(37.7044, a!!.first, 0.001)
        assertEquals(127.1653, a.second, 0.001)

        // 실측 정류장 좌표(단국대.치과병원, EPSG:3857) → 약 37.3222°N, 127.1257°E
        val b = Mercator.toLatLng(14151564.35302, 4484110.777303)
        assertNotNull(b)
        assertEquals(37.322184, b!!.first, 0.0002)
        assertEquals(127.125666, b.second, 0.0002)

        // 여의도역6번출구 → 약 37.5207°N, 126.9248°E
        val c = Mercator.toLatLng(14129202.523015, 4511938.308452)
        assertNotNull(c)
        assertEquals(37.520714, c!!.first, 0.0002)
        assertEquals(126.924786, c.second, 0.0002)
    }

    @Test
    fun mercatorRejectsInvalidAndZero() {
        assertNull(Mercator.toLatLng(0.0, 0.0))
        assertNull(Mercator.toLatLng(0.0, 4537755.0))
        assertNull(Mercator.toLatLng(14155973.0, 0.0))
        assertNull(Mercator.toLatLng(Double.NaN, 4537755.0))
        assertNull(Mercator.toLatLng(14155973.0, Double.NaN))
        assertNull(Mercator.toLatLng(Double.POSITIVE_INFINITY, 4537755.0))
        // 범위를 벗어나는 결과(경도 180 초과)도 거절
        assertNull(Mercator.toLatLng(999999999.0, 4537755.0))
    }

    @Test
    fun mercatorPassesThroughAlreadyWgs84() {
        val p = Mercator.toLatLng(127.165, 37.704)
        assertNotNull(p)
        assertEquals(37.704, p!!.first, 0.0)
        assertEquals(127.165, p.second, 0.0)

        val q = Mercator.toLatLng(126.978, 37.5665)
        assertEquals(37.5665, q!!.first, 0.0)
        assertEquals(126.978, q.second, 0.0)
    }

    // ── parseLiveRoute ──

    @Test
    fun parsesLiveRouteInfoAndStops() {
        val d = parsed()
        assertEquals("228000393", d.routeId)
        assertEquals("7007-1", d.routeNm)
        assertEquals("11", d.routeTypeCd)

        assertEquals(3, d.upStops.size)
        val first = d.upStops[0]
        assertEquals("228001736", first.stationId)
        assertEquals("단국대.치과병원", first.name)
        assertEquals("47682", first.stationNo)
        assertEquals(0, first.seq)
        assertEquals(37.322184, first.lat, 0.0002)
        assertEquals(127.125666, first.lng, 0.0002)

        val second = d.upStops[1]
        assertEquals("228001978", second.stationId)
        assertEquals("단국대정문", second.name)
        assertEquals(2, second.seq)

        // 좌표가 빈 정류장은 0.0 으로 남고 목록에는 유지된다
        val noCoord = d.upStops[2]
        assertEquals("228009999", noCoord.stationId)
        assertEquals(4, noCoord.seq)
        assertEquals(0.0, noCoord.lat, 0.0)
        assertEquals(0.0, noCoord.lng, 0.0)

        assertEquals(2, d.downStops.size)
        val down0 = d.downStops[0]
        assertEquals("118000070", down0.stationId)
        assertEquals("여의도역6번출구", down0.name)
        assertEquals("", down0.stationNo)
        assertEquals(37.520714, down0.lat, 0.0002)
        assertEquals(126.924786, down0.lng, 0.0002)
        assertEquals("87087", d.downStops[1].stationNo)
    }

    @Test
    fun parsesLiveBusesWithSeatAndDirection() {
        val d = parsed()
        assertEquals(4, d.buses.size)

        val a = d.buses[0]
        assertEquals("228000949", a.vehId)
        assertEquals("U", a.dir)
        assertEquals("228001736", a.fromStationId)
        assertEquals("228001978", a.toStationId)
        assertEquals(37.351091, a.lat, 0.0002)
        assertEquals(127.108981, a.lng, 0.0002)
        assertEquals(37, a.remainSeat)
        assertEquals("1", a.density)
        assertFalse(a.lowFloor)

        val b = d.buses[1]
        assertEquals("D", b.dir)
        assertEquals(0, b.remainSeat)
        assertEquals("2", b.density)
        assertTrue(b.lowFloor)

        // seat 빈 문자열 → 정보 없음(-1)
        val c = d.buses[2]
        assertEquals("U", c.dir)
        assertEquals(-1, c.remainSeat)
        assertEquals("228009999", c.toStationId)

        // 좌표 배열이 없는 버스는 0.0, seat "-1" 도 -1
        val e = d.buses[3]
        assertEquals("228000953", e.vehId)
        assertEquals("D", e.dir)
        assertEquals(-1, e.remainSeat)
        assertEquals(0.0, e.lat, 0.0)
        assertEquals(0.0, e.lng, 0.0)
    }

    @Test
    fun parseLiveRouteHandlesMissingFieldsAndBadJson() {
        // result 없음 → null
        assertNull(GbisParser.parseLiveRoute("""{"success":true}"""))
        // gg.route 가 비어 있고 정류장도 없으면 null
        assertNull(
            GbisParser.parseLiveRoute(
                """{"result":{"realTime":{"count":0,"list":[]},"gg":{"route":{},"up":{"list":[]},"down":{"list":[]}}},"success":true}"""
            )
        )
        // 노선 정보만 있고 정류장·버스가 비어 있어도 데이터로 돌려준다
        val bare = GbisParser.parseLiveRoute(
            """{"result":{"realTime":{"list":[]},"gg":{"routeTypeCd":"13","route":{"routeId":"1","routeNm":"77"},"up":{"list":[]},"down":{"list":[]}}}}"""
        )
        assertNotNull(bare)
        assertEquals("77", bare!!.routeNm)
        assertEquals("13", bare.routeTypeCd)
        assertTrue(bare.upStops.isEmpty())
        assertTrue(bare.buses.isEmpty())

        // stationId 없는 정류장은 건너뛰고, stationSeq 가 없으면 목록 순서(2×i)로 채운다
        val missing = GbisParser.parseLiveRoute(
            """{"result":{"gg":{"route":{"routeId":"1","routeNm":"77"},"up":{"list":[
                {"stationNm":"이름만","stationSeq":"0"},
                {"stationId":"S1","stationNm":"첫째","stationSeq":"0","lon":"14151564.35302","lat":"4484110.777303"},
                {"stationId":"S2","stationNm":"순번없음","lon":"127.165","lat":"37.704"}
            ]}}}}"""
        )!!
        assertEquals(2, missing.upStops.size)
        assertEquals("S1", missing.upStops[0].stationId)
        assertEquals("S2", missing.upStops[1].stationId)
        assertEquals(2, missing.upStops[1].seq)
        // 이미 WGS84 로 내려온 좌표도 그대로 통과
        assertEquals(37.704, missing.upStops[1].lat, 0.0)
        assertEquals(127.165, missing.upStops[1].lng, 0.0)

        // HTML/XML/깨진 JSON 은 GbisParseException
        for (bad in listOf("<html></html>", "<?xml version=\"1.0\"?>", "", "{\"result\":{")) {
            try {
                GbisParser.parseLiveRoute(bad)
                throw AssertionError("예외가 나야 한다")
            } catch (e: GbisParser.GbisParseException) {
                assertNotNull(e.message)
            }
        }
    }

    // ── 방향 자동 선택 ──

    @Test
    fun autoDirectionPicksDirectionContainingTarget() {
        val d = parsed()
        // 내 정류장이 상행 목록에 있으면 상행
        assertEquals(LiveRouteLogic.Direction.UP, LiveRouteLogic.autoDirection(d, "228001736"))
        assertEquals(LiveRouteLogic.Direction.UP, LiveRouteLogic.autoDirection(d, "228009999"))
        // 하행 목록에만 있으면 하행
        assertEquals(LiveRouteLogic.Direction.DOWN, LiveRouteLogic.autoDirection(d, "118000070"))
        assertEquals(LiveRouteLogic.Direction.DOWN, LiveRouteLogic.autoDirection(d, "118000064"))
        // 어디에도 없으면 기본 상행
        assertEquals(LiveRouteLogic.Direction.UP, LiveRouteLogic.autoDirection(d, "000000000"))
        assertEquals(LiveRouteLogic.Direction.UP, LiveRouteLogic.autoDirection(d, ""))
    }

    @Test
    fun autoDirectionFallsBackToNonEmptySide() {
        val base = parsed()
        val downOnly = base.copy(upStops = emptyList())
        assertEquals(LiveRouteLogic.Direction.DOWN, LiveRouteLogic.autoDirection(downOnly, "없는정류장"))
        val upOnly = base.copy(downStops = emptyList())
        assertEquals(LiveRouteLogic.Direction.UP, LiveRouteLogic.autoDirection(upOnly, "없는정류장"))
        // 양쪽에 있으면 상행을 먼저 고른다
        val shared = base.copy(downStops = base.upStops)
        assertEquals(LiveRouteLogic.Direction.UP, LiveRouteLogic.autoDirection(shared, "228001978"))
    }

    // ── 방향별 버스 거르기 ──

    @Test
    fun busesForFiltersByDirection() {
        val d = parsed()
        val up = LiveRouteLogic.busesFor(d, LiveRouteLogic.Direction.UP)
        assertEquals(listOf("228000949", "228000950"), up.map { it.vehId })
        val down = LiveRouteLogic.busesFor(d, LiveRouteLogic.Direction.DOWN)
        assertEquals(listOf("228000952", "228000953"), down.map { it.vehId })

        // dir 이 비어 있으면 정류장 목록으로 추정한다
        val inferred = d.copy(
            buses = listOf(
                LiveBus("A", "", "228001736", "228001978", 37.32, 127.12, 10),
                LiveBus("B", "", "118000070", "118000064", 37.52, 126.92, 5),
                LiveBus("C", "", "없음", "없음", 0.0, 0.0, -1)
            )
        )
        assertEquals(listOf("A"), LiveRouteLogic.busesFor(inferred, LiveRouteLogic.Direction.UP).map { it.vehId })
        assertEquals(listOf("B"), LiveRouteLogic.busesFor(inferred, LiveRouteLogic.Direction.DOWN).map { it.vehId })
    }

    // ── 버스가 다가가는 정류장 찾기 ──

    @Test
    fun anchorStopIndexUsesFromStationIdThenToThenNearest() {
        val stops = parsed().upStops
        // 실측: 버스는 fromStationId 정류장에 붙어 있고(8~24m) toStationId 는 다음 정류장(150m~3.6km).
        // 둘 다 목록에 있으면 fromStationId 인덱스(여기서는 0)를 돌려준다 — toStationId(1)가 아니다
        assertEquals(0, LiveRouteLogic.anchorStopIndex(stops, LiveBus("x", "U", "228001736", "228001978", 37.35, 127.10, 23)))
        // fromStationId 를 못 찾으면 toStationId 인덱스로 떨어진다
        assertEquals(1, LiveRouteLogic.anchorStopIndex(stops, LiveBus("x", "U", "모르는곳", "228001978", 0.0, 0.0, 23)))
        // toStationId 도 못 찾으면 fromStationId
        assertEquals(0, LiveRouteLogic.anchorStopIndex(stops, LiveBus("x", "U", "228001736", "모르는곳", 0.0, 0.0, 23)))
        // 둘 다 없으면 좌표상 가장 가까운 정류장 (단국대정문 37.3233, 127.1259 근처)
        assertEquals(1, LiveRouteLogic.anchorStopIndex(stops, LiveBus("x", "U", "", "", 37.3230, 127.1260, 3)))
        // 아무 단서도 없으면 -1
        assertEquals(-1, LiveRouteLogic.anchorStopIndex(stops, LiveBus("x", "U", "", "", 0.0, 0.0, 3)))
        assertEquals(-1, LiveRouteLogic.anchorStopIndex(emptyList(), LiveBus("x", "U", "228001736", "228001978", 37.3, 127.1, 3)))
    }

    @Test
    fun busesByStopIndexGroupsApproachingBuses() {
        val d = parsed()
        val stops = LiveRouteLogic.stopsFor(d, LiveRouteLogic.Direction.UP)
        val buses = LiveRouteLogic.busesFor(d, LiveRouteLogic.Direction.UP)
        val grouped = LiveRouteLogic.busesByStopIndex(stops, buses)
        // 228000949 → fromStationId 단국대.치과병원(0) 에 있음, 228000950 → fromStationId 단국대정문(1) 에 있음
        // (toStationId 기준으로 한 정류장 앞서 잡히던 버그 수정 후)
        assertEquals(listOf("228000949"), grouped[0]?.map { it.vehId })
        assertEquals(listOf("228000950"), grouped[1]?.map { it.vehId })
        assertNull(grouped[2])
        assertNull(grouped[-1])

        // 정류장 ID 를 전혀 못 맞추면 -1 에 모인다
        val orphan = LiveRouteLogic.busesByStopIndex(
            stops,
            listOf(LiveBus("Z", "U", "", "", 0.0, 0.0, 5))
        )
        assertEquals(listOf("Z"), orphan[-1]?.map { it.vehId })
    }

    // ── 좌석 짧은 문구 ──

    @Test
    fun seatShortLabelReusesSeatLogic() {
        assertEquals("23석", SeatLogic.shortLabel(23))
        assertEquals("6석", SeatLogic.shortLabel(6))
        assertEquals("5석", SeatLogic.shortLabel(5))
        assertEquals("2석", SeatLogic.shortLabel(2))
        assertEquals("만석", SeatLogic.shortLabel(0))
        assertNull(SeatLogic.shortLabel(-1))
        assertNull(SeatLogic.shortLabel(-7))
        // 색 구분도 기존 SeatLogic 긴급도를 그대로 쓴다
        assertEquals(SeatUrgency.AVAILABLE, SeatLogic.urgency(23))
        assertEquals(SeatUrgency.LOW, SeatLogic.urgency(2))
        assertEquals(SeatUrgency.FULL, SeatLogic.urgency(0))
        assertEquals(SeatUrgency.UNKNOWN, SeatLogic.urgency(-1))
    }
}
