package com.happybrown.busarrival

import android.content.Context
import android.location.Geocoder
import android.location.LocationManager
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** 지금 위치와 거리 계산. 권한이 없거나 위치를 모르면 null 을 돌려준다. */
object Loc {

    /** 마지막으로 확인한 위치(위도, 경도). 1시간 넘은 값은 쓰지 않는다. */
    fun last(ctx: Context, p: Prefs): Pair<Double, Double>? {
        var best: Pair<Double, Double>? = null
        var bestTime = 0L
        try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (lm != null) {
                for (prov in listOf(
                    LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER
                )) {
                    val l = try { lm.getLastKnownLocation(prov) } catch (e: SecurityException) { null } ?: continue
                    if (l.time > bestTime) {
                        bestTime = l.time
                        best = l.latitude to l.longitude
                    }
                }
            }
        } catch (e: Exception) {
            // 위치 서비스가 없으면 아래 저장 값으로 넘어간다
        }
        val now = System.currentTimeMillis()
        if (best != null && now - bestTime <= 60 * 60 * 1000L) return best
        val savedAt = p.lastLocTime
        if (savedAt > 0 && now - savedAt <= 60 * 60 * 1000L) return p.lastLat to p.lastLng
        return null
    }

    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLng / 2) * Math.sin(dLng / 2)
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    /** 정류장 이름으로 좌표 찾기: 안드로이드 지오코더 → OpenStreetMap Nominatim */
    fun geocode(ctx: Context, name: String): Pair<Double, Double>? {
        try {
            if (Geocoder.isPresent()) {
                @Suppress("DEPRECATION")
                val res = Geocoder(ctx, Locale.KOREA).getFromLocationName(name, 1)
                if (res != null && res.isNotEmpty()) {
                    return res[0].latitude to res[0].longitude
                }
            }
        } catch (e: Exception) {
            // 지오코더를 못 쓰면 아래로
        }
        try {
            val q = URLEncoder.encode(name, "UTF-8")
            val url = URL("https://nominatim.openstreetmap.org/search?q=$q&format=json&limit=1&countrycodes=kr")
            val conn = url.openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", "BusEta/1.0 (personal bus alert app)")
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()
            val arr = JSONArray(text)
            if (arr.length() > 0) {
                val o = arr.getJSONObject(0)
                val lat = o.optString("lat").toDoubleOrNull()
                val lon = o.optString("lon").toDoubleOrNull()
                if (lat != null && lon != null) return lat to lon
            }
        } catch (e: Exception) {
            // 좌표를 못 찾으면 0 으로 남는다
        }
        return null
    }
}
