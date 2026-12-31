package com.happybrown.busarrival

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class RouteInfo(
    val routeId: String,
    val routeNm: String,
    val region: String,
    val routeTypeCd: String = ""
)

data class StopInfo(val stationId: String, val name: String, val staOrder: Int)

data class RouteDetail(
    val routeId: String,
    val routeNm: String,
    val turnSeq: Int,
    val startName: String,
    val farName: String,
    val stops: List<StopInfo>,
    val routeTypeCd: String = ""
)

data class Arrival(
    val routeId: String,
    val routeNm: String,
    val routeDestName: String,
    val predictTime1: Int,
    val predictTime2: Int,
    val plateNo1: String,
    val plateNo2: String,
    val locationNo1: Int,
    val locationNo2: Int,
    val stationNm1: String,
    val stationNm2: String,
    val vehId1: String,
    val vehId2: String,
    val remainSeat1: Int,
    val remainSeat2: Int,
    val endBus1: Boolean,
    val endBus2: Boolean,
    val firstTime: String,
    val lastTime: String,
    val flag: String,
    val runBusFlag: String = "",
    val routeTypeCd: String = ""
)

/** 노선도·지도에 쓰는 정류장 좌표 (WGS84 위도·경도). 좌표를 못 풀면 0.0 */
data class RouteStopPoint(
    val stationId: String,
    val name: String,
    val stationNo: String,
    val seq: Int,
    val lat: Double,
    val lng: Double
)

/** 노선 위를 달리는 실시간 버스 한 대 */
data class LiveBus(
    val vehId: String,
    /** "U" 상행 / "D" 하행 */
    val dir: String,
    val fromStationId: String,
    val toStationId: String,
    val lat: Double,
    val lng: Double,
    /** 남은 빈자리. 정보가 없으면 -1 */
    val remainSeat: Int,
    val density: String = "",
    val lowFloor: Boolean = false
)

/** searchRouteJson 응답: 방향별 정류장과 지금 달리는 버스들 */
data class LiveRouteData(
    val routeId: String,
    val routeNm: String,
    val routeTypeCd: String,
    val upStops: List<RouteStopPoint>,
    val downStops: List<RouteStopPoint>,
    val buses: List<LiveBus>
)

class GbisException(message: String) : Exception(message)

/** 경기버스정보 실시간 도착 정보 (로그인 없이 쓰는 공개 주소) */
object Gbis {
    private const val ENDPOINT = "https://www.gbis.go.kr/gbis2014/schBusAPI.action"

    /** v0.11.0: 같은 정류장 도착 정보를 10초 안에 다시 요청하면 네트워크 대신 이 캐시를 쓴다 */
    private val arrivalCache = ArrivalTtlCache()

    private fun post(body: String): String {
        var conn: HttpURLConnection? = null
        var ok = false
        try {
            conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 8000
                readTimeout = 12000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                // Accept-Encoding 은 직접 넣지 않는다: 안드로이드 HttpURLConnection 이 gzip 을 자동으로 요청·압축해제한다
                setRequestProperty("User-Agent", "BusEta/1.0 (Android)")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) throw GbisException("경기버스정보 서버 응답 오류 ($code)")
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (text.isBlank()) throw GbisException("경기버스정보 응답이 비어 있어요")
            // 응답을 끝까지 읽고 스트림을 닫았으므로 disconnect 하지 않는다 — 연결(HTTP keep-alive)을 재사용해
            // 다음 요청의 TLS 핸드셰이크·연결 비용을 줄인다. 실패한 연결만 아래 finally 에서 끊는다.
            ok = true
            return text
        } catch (e: GbisException) {
            throw e
        } catch (e: Exception) {
            throw GbisException("경기버스정보에 연결하지 못했어요")
        } finally {
            if (!ok) try { conn?.disconnect() } catch (_: Exception) { }
        }
    }

    /** 노선 번호로 노선 찾기 */
    fun searchRoutes(keyword: String): List<RouteInfo> {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val body = "cmd=searchAllJson&searchKeyword=$enc&pageOfRoute=1&pageOfBus=1&pageOfSubway=1&pageOfPOI=1"
        return GbisParser.parseRoutes(post(body))
    }

    /** 노선의 방향(회차점 순번)과 경유 정류장 목록 */
    fun routeDetail(routeId: String): RouteDetail? =
        GbisParser.parseRouteDetail(post("cmd=searchRouteJson&routeId=$routeId"))

    /**
     * 정류장에 오는 버스들의 도착 정보.
     * v0.11.0: fresh = false 면 같은 정류장의 10초 이내 응답을 캐시에서 돌려준다
     * (설정 여러 개·위젯·앱이 곧바로 이어서 같은 정류장을 볼 때 중복 HTTP 생략).
     * 사용자가 직접 누른 새로고침(manual)은 fresh = true 로 항상 새로 받는다.
     */
    fun arrivals(stationId: String, fresh: Boolean = false): List<Arrival> {
        if (!fresh) {
            arrivalCache.get(stationId, System.currentTimeMillis())?.let { return it }
        }
        val list = GbisParser.parseArrivals(post("cmd=searchBusStationJson&stationId=$stationId"))
        // 실패(예외)는 캐시하지 않는다 — 여기까지 왔으면 정상 응답이다
        arrivalCache.put(stationId, list, System.currentTimeMillis())
        return list
    }

    /** 노선의 방향별 정류장 목록과 지금 달리는 버스들의 실시간 위치 (searchRouteJson) */
    fun liveRoute(routeId: String): LiveRouteData? =
        GbisParser.parseLiveRoute(post("cmd=searchRouteJson&routeId=$routeId"))
}
