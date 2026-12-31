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
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 정류장 반경 자동 끄기용 지오펜스를 Google Play 서비스 GeofencingClient 에 등록·갱신한다 (v0.10.0).
 *
 * - v0.9.0 처럼 24시간 상시(NEVER_EXPIRE)로 두지 않고, **지금 열린 모니터링 시간대 안의 설정만** 등록한다.
 *   (알림 전체 켜짐 · 반경 자동 끄기 · 설정 켜짐 · 좌표 유효 · 공휴일 아님 · 오늘 쉼/이탈 아님 · 요일·시간대 안)
 * - 각 지오펜스의 만료는 그 설정의 **시간대가 끝나는 시각**으로 둔다(setExpirationDuration). 시간대가 끝나면
 *   Play 서비스가 스스로 지오펜스를 내린다.
 * - 등록 대상이 없으면(시간대 밖·오늘 쉼·이탈·권한 없음·전역 알림 OFF) 기존 buseta:* 지오펜스를 모두 내린다.
 *   시간대 종료·EXIT·[탔어요]·[오늘 끄기]·전역 알림 OFF 때 즉시 해제되는 경로가 모두 이 sync 를 탄다.
 *
 * AlertWorker 는 geofenceActive 여부와 관계없이 백그라운드 위치(LocationManager)를 조회하지 않는다.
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
     * 지금 시각·설정 기준으로 지오펜스를 다시 맞춘다.
     *
     * v0.11.0: 등록할 지오펜스 집합(대상 requestId · 반경 · 시간대 끝 만료 시각 · 권한)의 서명이
     * 직전 성공 서명과 같으면 Play 서비스 remove/add IPC 를 건너뛴다. 주기 워커·앱 복귀처럼
     * 상태가 그대로인 경로에서 매번 지오펜스를 내렸다 다시 올리던 낭비를 없앤다.
     * 재부팅·앱 업데이트(BootReceiver), 시간대 시작(window-start), 지오펜스 EXIT, 권한 변경처럼
     * Play 서비스 상태가 바뀌었을 수 있는 경로는 force = true 로 강제 재등록한다.
     *
     * 결과는 비동기로 Prefs.geofenceActive 에 반영되고, 끝나면 onDone 을 한 번 부른다.
     */
    fun sync(context: Context, force: Boolean = false, onDone: () -> Unit = {}) {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val finished = AtomicBoolean(false)
        val finish = { if (finished.compareAndSet(false, true)) onDone() }
        try {
            val client: GeofencingClient = LocationServices.getGeofencingClient(app)
            val pi = pendingIntent(app)
            val now = Calendar.getInstance()
            val tctx = StopSelector.nowContext(now, prefs.skipHolidays)
            val settings = prefs.loadSettings()
            val resting = StopSelector.restingIds(settings, tctx.today) { prefs.stateOf(it) }
            val exited = GeofenceLogic.exitedToday(prefs.exitedState(), tctx.today)
            val targets = GeofenceLogic.eligibleSettings(
                settings = settings,
                enabled = prefs.enabled,
                autoStopByRadius = prefs.locationOff,
                ctx = tctx,
                restingIds = resting,
                exitedIds = exited
            )
            val permissionOk = hasPermission(app)
            val minuteOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            val second = now.get(Calendar.SECOND)
            val millis = now.get(Calendar.MILLISECOND)
            val radiusM = prefs.autoDisableRadiusM
            val entries = GeofenceSyncSignature.entries(
                targets, radiusM, minuteOfDay, second, millis, now.timeInMillis
            )
            val signature = GeofenceSyncSignature.signature(entries, permissionOk)
            if (GeofenceSyncSignature.shouldSkip(prefs.geofenceSyncSignature, signature, force)) {
                // 같은 집합이 이미 등록되어 있다 — IPC 없이 상태만 맞춘다
                if (signature == GeofenceSyncSignature.NONE) prefs.geofenceActive = false
                finish()
                return
            }
            if (!permissionOk || targets.isEmpty()) {
                // 지금 등록할 지오펜스가 없다: 기존 것을 즉시 내린다 (시간대 밖·오늘 쉼·이탈·권한 없음·알림 OFF)
                prefs.geofenceActive = false
                client.removeGeofences(pi)
                    .addOnSuccessListener {
                        prefs.geofenceSyncSignature = signature
                        finish()
                    }
                    .addOnFailureListener {
                        // 실패하면 서명을 남기지 않아 다음 sync 가 다시 시도한다
                        finish()
                    }
                return
            }
            // 설정·반경·시간대가 바뀌었을 수 있으니 기존 것(같은 PendingIntent 의 buseta:* 전부)을 먼저 내린다
            client.removeGeofences(pi).addOnCompleteListener {
                try {
                    val request = buildRequest(targets, radiusM) { s ->
                        GeofenceLogic.safeExpiration(
                            GeofenceLogic.windowRemainingMs(s, minuteOfDay, second, millis)
                        )
                    }
                    client.addGeofences(request, pi)
                        .addOnSuccessListener {
                            prefs.geofenceActive = true
                            prefs.geofenceSyncSignature = signature
                            finish()
                        }
                        .addOnFailureListener {
                            // Play 서비스 미지원·권한 거부·한도 초과 등 → 등록 없이 알림은 그대로 동작한다
                            prefs.geofenceActive = false
                            finish()
                        }
                } catch (e: Exception) {
                    prefs.geofenceActive = false
                    finish()
                }
            }
        } catch (e: Exception) {
            // Play 서비스가 없는 기기 등: 지오펜스 없이도 알림·3버튼은 그대로 동작한다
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
     * - 만료(expirationMs): v0.10.0 부터 NEVER_EXPIRE 대신 그 설정의 시간대가 끝날 때까지.
     */
    fun buildRequest(
        targets: List<BusSetting>,
        radiusM: Int,
        expirationMs: (BusSetting) -> Long
    ): GeofencingRequest {
        val radius = GeofenceLogic.safeRadius(radiusM)
        val fences = targets.map { s ->
            Geofence.Builder()
                .setRequestId(GeofenceLogic.requestId(s.id))
                .setCircularRegion(s.stationLat, s.stationLng, radius)
                .setExpirationDuration(GeofenceLogic.safeExpiration(expirationMs(s)))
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
