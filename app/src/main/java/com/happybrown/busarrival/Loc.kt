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

    /** 자동 반경 판정에 쓰는 위치의 최대 나이 (5분). 더 오래된 위치는 '오래됨'으로 보고 반경 판정을 건너뛴다. */
    const val FRESH_MS = 5 * 60 * 1000L

    /** 저장해 둔 마지막 위치를 쓰는 기본 최대 나이 (60분) */
    const val CACHED_MAX_AGE_MS = 60 * 60 * 1000L

    /**
     * 저장해 둔 마지막 위치만 읽는다. LocationManager(getLastKnownLocation) 를 전혀 건드리지 않는다.
     * 위젯·백그라운드 갱신처럼 위치를 새로 물어볼 상황이 아닐 때 쓴다.
     * 저장한 적이 없거나(savedAt <= 0) maxAgeMs 보다 오래됐거나 좌표가 비어 있으면 null.
     */
    fun cached(
        p: Prefs,
        maxAgeMs: Long = CACHED_MAX_AGE_MS,
        now: Long = System.currentTimeMillis()
    ): Pair<Double, Double>? = cached(p.lastLat, p.lastLng, p.lastLocTime, now, maxAgeMs)

    /** 값만 받는 순수 계산 (단위 테스트용). 안드로이드 클래스를 쓰지 않는다. */
    fun cached(lat: Double, lng: Double, savedAt: Long, now: Long, maxAgeMs: Long): Pair<Double, Double>? {
        if (savedAt <= 0L) return null
        if (now - savedAt > maxAgeMs) return null
        if (lat == 0.0 && lng == 0.0) return null
        return lat to lng
    }

    /** 마지막으로 확인한 위치(위도, 경도). maxAgeMs 보다 오래된 값은 쓰지 않는다. */
    fun last(ctx: Context, p: Prefs, maxAgeMs: Long = 60 * 60 * 1000L): Pair<Double, Double>? {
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
        if (best != null && now - bestTime <= maxAgeMs) return best
        return cached(p, maxAgeMs, now)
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

    /**
     * 정류장 이름으로 좌표 찾기: 안드로이드 지오코더 → OpenStreetMap Nominatim.
     * near(현재 위치)를 주면 그 주변(약 ±20km)을 먼저 찾아 동명이인 정류장이 다른 도시로 잡히는 것을 줄인다.
     */
    fun geocode(ctx: Context, name: String, near: Pair<Double, Double>? = null): Pair<Double, Double>? {
        val delta = 0.2
        try {
            if (Geocoder.isPresent()) {
                val gc = Geocoder(ctx, Locale.KOREA)
                @Suppress("DEPRECATION")
                val res = if (near != null) {
                    gc.getFromLocationName(
                        name, 3,
                        near.first - delta, near.second - delta,
                        near.first + delta, near.second + delta
                    )
                } else {
                    gc.getFromLocationName(name, 1)
                }
                if (res != null && res.isNotEmpty()) {
                    return res[0].latitude to res[0].longitude
                }
            }
        } catch (e: Exception) {
            // 지오코더를 못 쓰면 아래로
        }
        if (near != null) {
            val bounded = nominatim(name, near)
            if (bounded != null) return bounded
        }
        return nominatim(name, null)
    }

    private fun nominatim(name: String, near: Pair<Double, Double>?): Pair<Double, Double>? {
        try {
            val q = URLEncoder.encode(name, "UTF-8")
            val box = near?.let {
                // Nominatim viewbox: left(lon_min),top(lat_max),right(lon_max),bottom(lat_min)
                val d = 0.2
                String.format(
                    Locale.US, "&viewbox=%.5f,%.5f,%.5f,%.5f&bounded=1",
                    it.second - d, it.first + d, it.second + d, it.first - d
                )
            } ?: ""
            val url = URL("https://nominatim.openstreetmap.org/search?q=$q&format=json&limit=1&countrycodes=kr$box")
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
