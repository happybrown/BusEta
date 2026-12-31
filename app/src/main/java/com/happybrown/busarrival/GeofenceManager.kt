package com.happybrown.busarrival

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingClient
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 정류장 반경 자동 끄기용 지오펜스를 Google Play 서비스 GeofencingClient 에 등록·갱신한다 (v0.9.0).
 *
 * - 반경 안으로 들어오면(ENTER) 그 정류장은 '이탈 아님'으로 풀고
 * - 반경 밖으로 나가면(EXIT) '이탈'로 표시해 AlertWorker 가 위치를 묻지 않고도 알림을 멈추게 한다.
 *
 * 등록이 살아 있는 동안(Prefs.geofenceActive = true) AlertWorker 는 LocationManager 를 전혀 부르지 않는다.
 * Play 서비스가 없거나 권한이 없어 등록에 실패하면 geofenceActive = false 로 두어 기존 위치 폴링으로 폴백한다.
 */
object GeofenceManager {
    /** 지오펜스 PendingIntent 를 알아볼 요청 코드 */
    private const val PI_REQUEST_CODE = 0x6273 // 'bs'

    /** 지오펜스 등록에 필요한 위치 권한이 있는지: (정밀 또는 대략) 위치 + API 29+ 백그라운드 위치 */
    fun hasPermission(ctx: Context): Boolean {
        val fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return false
        if (Build.VERSION.SDK_INT >= 29 &&
            ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return false
        return true
    }

    /**
     * 지금 설정에 맞게 지오펜스를 다시 등록한다.
     * 항상 기존 buseta:* 지오펜스를 내린 뒤 등록 대상(알림 켜짐 · 반경 자동 끄기 · 켜진 설정 · 좌표 있음, 최대 100개)만
     * 새로 올린다. 결과는 비동기로 Prefs.geofenceActive 에 반영되고, 끝나면 onDone 을 한 번 부른다.
     */
    fun sync(context: Context, onDone: () -> Unit = {}) {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val finished = AtomicBoolean(false)
        val finish = { if (finished.compareAndSet(false, true)) onDone() }
        try {
            val client: GeofencingClient = LocationServices.getGeofencingClient(app)
            val pi = pendingIntent(app)
            val targets = GeofenceLogic.eligibleSettings(prefs.loadSettings(), prefs.enabled, prefs.locationOff)
            if (!hasPermission(app) || targets.isEmpty()) {
                // 등록할 것이 없다: 기존 지오펜스를 내리고 기존 위치 폴링으로 되돌린다
                prefs.geofenceActive = false
                client.removeGeofences(pi).addOnCompleteListener { finish() }
                return
            }
            // 설정·반경이 바뀌었을 수 있으니 기존 것(같은 PendingIntent 의 buseta:* 전부)을 먼저 내린다
            client.removeGeofences(pi).addOnCompleteListener {
                try {
                    val request = buildRequest(targets, prefs.autoDisableRadiusM)
                    client.addGeofences(request, pi)
                        .addOnSuccessListener {
                            prefs.geofenceActive = true
                            finish()
                        }
                        .addOnFailureListener {
                            // Play 서비스 미지원·권한 거부·한도 초과 등 → 기존 위치 폴링으로 폴백
                            prefs.geofenceActive = false
                            finish()
                        }
                } catch (e: Exception) {
                    prefs.geofenceActive = false
                    finish()
                }
            }
        } catch (e: Exception) {
            // Play 서비스가 없는 기기 등: 지오펜스를 못 쓰므로 기존 위치 폴링으로 폴백한다
            prefs.geofenceActive = false
            finish()
        }
    }

    /**
     * 지금 등록할 지오펜스 요청.
     * - 반경은 최소 100m 로 올린다(GeofenceLogic.safeRadius).
     * - 반경 밖으로 나갈 때(EXIT)와 안으로 들어올 때(ENTER) 모두 받는다.
     * - 처음 등록하는 순간 기기 위치가 반경 안이면 ENTER, 밖이면 EXIT 를 한 번 받아
     *   등록 직후부터 이탈 상태가 실제 위치와 맞도록 초기 트리거를 ENTER | EXIT 로 둔다.
     * - 만료 없음(NEVER_EXPIRE).
     */
    fun buildRequest(targets: List<BusSetting>, radiusM: Int): GeofencingRequest {
        val radius = GeofenceLogic.safeRadius(radiusM)
        val fences = targets.map { s ->
            Geofence.Builder()
                .setRequestId(GeofenceLogic.requestId(s.id))
                .setCircularRegion(s.stationLat, s.stationLng, radius)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(
                    Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT
                )
                .build()
        }
        return GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_EXIT)
            .addGeofences(fences)
            .build()
    }

    /**
     * 지오펜스 이벤트를 받을 브로드캐스트 PendingIntent.
     * Play 서비스가 인텐트에 이벤트 내용을 채워 넣으므로 API 31+ 에서는 FLAG_MUTABLE 이 필수다.
     */
    fun pendingIntent(ctx: Context): PendingIntent {
        val intent = Intent(ctx, GeofenceReceiver::class.java).setAction(GeofenceReceiver.ACTION_GEOFENCE)
        @Suppress("UnspecifiedImmutableFlag")
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        return PendingIntent.getBroadcast(ctx, PI_REQUEST_CODE, intent, flags)
    }
}
