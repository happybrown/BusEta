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
    val enabled: Boolean,
    /** 홈 도착판·위젯에 맨 먼저 보여 줄 고정 정류장 */
    val pinned: Boolean = false,
    /** 경기버스정보 노선유형 코드 (11 직행좌석, 13 일반, 14 광역급행, 30 마을 ...) */
    val routeTypeCd: String = ""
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
        put("pinned", pinned)
        put("routeTypeCd", routeTypeCd)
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
            enabled = o.optBoolean("enabled", true),
            pinned = o.optBoolean("pinned", false),
            routeTypeCd = o.optString("routeTypeCd", "")
        )
    }
}

/** 앱 전체에 적용되는 설정 값 */
data class GlobalSettings(
    val themeMode: Int = 0,          // 0 시스템, 1 라이트, 2 다크
    val refreshSec: Int = 30,        // 자동 새로고침 간격(초)
    val locationOff: Boolean = true, // 정류장 반경 밖이면 그날 알림 끄기 사용
    val radiusM: Int = 2000,         // 자동 끄기 반경(m)
    val soundOn: Boolean = true,     // 알림 소리
    val vibrateOn: Boolean = true,   // 알림 진동
    val skipHolidays: Boolean = true, // 공휴일엔 알림 쉬기
    val strongVibe: Boolean = false, // 강한 진동 (길게 세 번)
    val ttsOn: Boolean = false       // 음성 안내 (루루 녹음 클립 재생)
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("themeMode", themeMode)
        put("refreshSec", refreshSec)
        put("locationOff", locationOff)
        put("radiusM", radiusM)
        put("soundOn", soundOn)
        put("vibrateOn", vibrateOn)
        put("skipHolidays", skipHolidays)
        put("strongVibe", strongVibe)
        put("ttsOn", ttsOn)
    }

    companion object {
        fun clampRefresh(sec: Int): Int = when {
            sec <= 15 -> 15
            sec <= 30 -> 30
            else -> 60
        }

        fun clampRadius(m: Int): Int = when {
            m <= 0 -> 0
            m <= 1000 -> 1000
            m <= 2000 -> 2000
            m <= 3000 -> 3000
            m <= 5000 -> 5000
            else -> 5000
        }

        fun fromJson(o: JSONObject): GlobalSettings = GlobalSettings(
            themeMode = o.optInt("themeMode", 0).coerceIn(0, 2),
            refreshSec = clampRefresh(o.optInt("refreshSec", 30)),
            locationOff = o.optBoolean("locationOff", true),
            radiusM = clampRadius(o.optInt("radiusM", 2000)),
            soundOn = o.optBoolean("soundOn", true),
            vibrateOn = o.optBoolean("vibrateOn", true),
            skipHolidays = o.optBoolean("skipHolidays", true),
            strongVibe = o.optBoolean("strongVibe", false),
            ttsOn = o.optBoolean("ttsOn", false)
        )
    }
}
