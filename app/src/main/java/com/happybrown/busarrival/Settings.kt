package com.happybrown.busarrival

import org.json.JSONObject
import java.util.UUID

/** 노선·정류장·시간·알림 기준을 묶은 설정 하나. 여러 개 저장할 수 있다. */
data class BusSetting(
    val id: String,
    val routeId: String,
    val routeNm: String,
    val directionLabel: String,
    val stationId: String,
    val stationName: String,
    val stationLat: Double,
    val stationLng: Double,
    val days: String,
    val startMin: Int,
    val endMin: Int,
    val alertMins: Set<Int>,
    val enabled: Boolean
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("routeId", routeId)
        put("routeNm", routeNm)
        put("directionLabel", directionLabel)
        put("stationId", stationId)
        put("stationName", stationName)
        put("stationLat", stationLat)
        put("stationLng", stationLng)
        put("days", days)
        put("startMin", startMin)
        put("endMin", endMin)
        put("alertMins", alertMins.sortedDescending().joinToString(","))
        put("enabled", enabled)
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()

        fun fromJson(o: JSONObject): BusSetting = BusSetting(
            id = o.optString("id").ifEmpty { newId() },
            routeId = o.optString("routeId"),
            routeNm = o.optString("routeNm"),
            directionLabel = o.optString("directionLabel"),
            stationId = o.optString("stationId"),
            stationName = o.optString("stationName"),
            stationLat = o.optDouble("stationLat", 0.0),
            stationLng = o.optDouble("stationLng", 0.0),
            days = o.optString("days", "2,3,4,5,6"),
            startMin = o.optInt("startMin", 7 * 60),
            endMin = o.optInt("endMin", 9 * 60),
            alertMins = o.optString("alertMins", "20,15")
                .split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }.toSet(),
            enabled = o.optBoolean("enabled", true)
        )
    }
}
