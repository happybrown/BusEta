package com.happybrown.busarrival

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class RouteInfo(val routeId: String, val routeNm: String, val region: String)

data class StopInfo(val stationId: String, val name: String, val staOrder: Int)

data class RouteDetail(
    val routeId: String,
    val routeNm: String,
    val turnSeq: Int,
    val startName: String,
    val farName: String,
    val stops: List<StopInfo>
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
    val flag: String
)

/** 경기버스정보 실시간 도착 정보 (로그인 없이 쓰는 공개 주소) */
object Gbis {
    private const val ENDPOINT = "https://www.gbis.go.kr/gbis2014/schBusAPI.action"

    private fun post(body: String): JSONObject {
        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10000
        conn.readTimeout = 15000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        return JSONObject(text)
    }

    /** 노선 번호로 노선 찾기 */
    fun searchRoutes(keyword: String): List<RouteInfo> {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val body = "cmd=searchAllJson&searchKeyword=$enc&pageOfRoute=1&pageOfBus=1&pageOfSubway=1&pageOfPOI=1"
        val list = post(body).optJSONObject("result")
            ?.optJSONObject("busRoute")
            ?.optJSONArray("list") ?: return emptyList()
        val out = ArrayList<RouteInfo>()
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i)
            out.add(RouteInfo(o.optString("routeId"), o.optString("routeNm"), o.optString("routeRegoin")))
        }
        return out
    }

    /** 노선의 방향(회차점 순번)과 경유 정류장 목록 */
    fun routeDetail(routeId: String): RouteDetail? {
        val res = post("cmd=searchRouteJson&routeId=$routeId").optJSONObject("result") ?: return null
        val gg = res.optJSONObject("gg")?.optJSONObject("route")
        val turnSeq = gg?.optString("turnSeq")?.toIntOrNull() ?: 0
        val startName = gg?.optString("stStaNm") ?: ""
        val arr = res.optJSONArray("estimateTime") ?: return null
        val stops = ArrayList<StopInfo>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            stops.add(
                StopInfo(
                    stationId = o.optString("stationId"),
                    name = o.optString("stationNm"),
                    staOrder = o.optString("staOrder").toIntOrNull() ?: 0
                )
            )
        }
        val farName = stops.firstOrNull { it.staOrder == turnSeq }?.name ?: (stops.lastOrNull()?.name ?: "")
        return RouteDetail(routeId, gg?.optString("routeNm") ?: "", turnSeq, startName, farName, stops)
    }

    /** 정류장에 오는 버스들의 도착 정보 */
    fun arrivals(stationId: String): List<Arrival> {
        val arr = post("cmd=searchBusStationJson&stationId=$stationId")
            .optJSONObject("result")
            ?.optJSONArray("busArrivalInfo") ?: return emptyList()
        val out = ArrayList<Arrival>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                Arrival(
                    routeId = o.optString("routeId"),
                    routeNm = o.optString("routeName"),
                    routeDestName = o.optString("routeDestName"),
                    predictTime1 = o.optString("predictTime1").toIntOrNull() ?: -1,
                    predictTime2 = o.optString("predictTime2").toIntOrNull() ?: -1,
                    plateNo1 = o.optString("plateNo1"),
                    plateNo2 = o.optString("plateNo2"),
                    locationNo1 = o.optString("locationNo1").toIntOrNull() ?: 0,
                    locationNo2 = o.optString("locationNo2").toIntOrNull() ?: 0,
                    stationNm1 = o.optString("stationNm1"),
                    stationNm2 = o.optString("stationNm2"),
                    vehId1 = o.optString("vehId1"),
                    vehId2 = o.optString("vehId2"),
                    remainSeat1 = o.optString("remainSeatCnt1").toIntOrNull() ?: -1,
                    remainSeat2 = o.optString("remainSeatCnt2").toIntOrNull() ?: -1,
                    endBus1 = o.optString("endBus1") == "1",
                    endBus2 = o.optString("endBus2") == "1",
                    firstTime = o.optString("firstTime"),
                    lastTime = o.optString("lastTime"),
                    flag = o.optString("flag")
                )
            )
        }
        return out
    }
}
