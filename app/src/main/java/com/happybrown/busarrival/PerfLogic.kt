package com.happybrown.busarrival

/**
 * v0.11.0 성능·배터리·네트워크 최적화에 쓰는 순수 판단 로직.
 * 안드로이드 클래스에 기대지 않아 JVM 단위 테스트로 그대로 검증한다.
 *
 *  - [GeofenceSyncSignature] : 등록할 지오펜스 집합이 직전과 같으면 Play 서비스 remove/add IPC 생략
 *  - [WorkerWakeLogic]       : 시간대 밖에서는 15분 주기 워커를 재우고, 다음 시간대 예약·즉시 확인을 겹치지 않게
 *  - [WidgetSnapshotDiff]    : 위젯 표시 내용이 직전과 같으면 updateAppWidget IPC 생략
 *  - [ArrivalTtlCache]       : 같은 정류장 도착 정보를 짧은 시간 안에 다시 요청하면 네트워크 대신 캐시 사용
 */

// ───────────────────────────── 지오펜스 동기화 서명 ─────────────────────────────

/**
 * 지금 등록해야 할 지오펜스 집합을 한 줄 서명으로 만든다.
 *
 * - 각 항목은 (requestId, 반경, 만료 절대 시각)이다. 만료는 "그 시간대가 끝나는 분의 절대 시각"이라
 *   같은 시간대 안에서는 언제 계산해도 같은 값이 나온다. (남은 ms 를 그대로 쓰면 동기화할 때마다 값이 달라져
 *   아무것도 건너뛸 수 없다.)
 * - 권한이 없거나 등록 대상이 없으면 [NONE].
 * - 직전에 성공한 서명과 같으면 지오펜스는 이미 그대로 등록되어 있으므로 remove/add IPC 를 하지 않는다.
 *   재부팅·앱 업데이트·EXIT·시간대 시작·권한 변경처럼 Play 서비스 상태가 바뀌었을 수 있는 경로는 force 로 강제한다.
 */
object GeofenceSyncSignature {
    const val NONE = "none"

    data class Entry(val requestId: String, val radiusM: Int, val expireAtMs: Long)

    fun entries(
        targets: List<BusSetting>,
        radiusM: Int,
        minuteOfDay: Int,
        second: Int = 0,
        millis: Int = 0,
        nowMs: Long
    ): List<Entry> {
        if (targets.isEmpty()) return emptyList()
        val radius = GeofenceLogic.safeRadius(radiusM).toInt()
        val minuteStart = nowMs - (second * 1000L + millis)
        return targets.map { s ->
            // 분(초=0) 기준 남은 시간이라 이번 분 안에서는 초·밀리초와 무관하게 같은 절대 시각이 나온다
            val endAt = minuteStart + GeofenceLogic.windowRemainingMs(s, minuteOfDay, 0, 0)
            Entry(GeofenceLogic.requestId(s.id), radius, endAt)
        }
    }

    fun signature(entries: List<Entry>, permissionOk: Boolean = true): String {
        if (!permissionOk || entries.isEmpty()) return NONE
        return entries.sortedBy { it.requestId }
            .joinToString("|") { "${it.requestId}:${it.radiusM}:${it.expireAtMs}" }
    }

    /** 직전 성공 서명과 같고 강제가 아니면 IPC 를 건너뛴다 */
    fun shouldSkip(lastSignature: String?, newSignature: String, force: Boolean): Boolean =
        !force && !lastSignature.isNullOrEmpty() && lastSignature == newSignature
}

// ───────────────────────────── 워커 깨우기·예약 ─────────────────────────────

/**
 * AlertWorker 의 15분 주기 작업과 다음 시간대(window-start) 예약을 겹치지 않게 관리한다.
 *
 * - 시간대 안에 설정이 있거나 1회 알림이 대기 중일 때만 주기 작업을 유지한다.
 *   그 밖(시간대 밖)에서는 주기 작업을 내려 15분마다 헛되이 깨지 않게 하고,
 *   다음 시간대 시작은 window-start 예약과 앱을 열었을 때의 즉시 확인이 맡는다.
 * - 같은 시각에 이미 잡혀 있는 window-start 예약은 다시 걸지 않는다(WorkManager DB 쓰기·재예약 생략).
 */
object WorkerWakeLogic {
    /** 워커가 끝난 뒤 15분 주기 작업을 유지해야 하는지 */
    fun shouldKeepPeriodic(enabled: Boolean, anyActive: Boolean, pendingOneOff: Boolean): Boolean =
        enabled && (anyActive || pendingOneOff)

    /** 주기 작업을 새로 걸어야 하는지 (유지해야 하는데 아직 걸려 있지 않을 때만) */
    fun shouldArmPeriodic(keep: Boolean, armed: Boolean): Boolean = keep && !armed

    /** 주기 작업을 내려야 하는지 (깨어 있을 필요가 없는데 걸려 있을 때만) */
    fun shouldSleepPeriodic(keep: Boolean, armed: Boolean): Boolean = !keep && armed

    /**
     * 다음 시간대 예약을 건너뛸지. 같은 목표 시각(±60초)에 이미 예약되어 있고,
     * 워커 자신의 후속 예약(append)이나 앱 시작(keepExisting)처럼 "이미 있는 예약을 건드리면 안 되는" 경우가 아니면 건너뛴다.
     */
    fun shouldSkipArmWindow(force: Boolean, alreadyArmedAtMs: Long, targetAtMs: Long): Boolean {
        if (force || alreadyArmedAtMs <= 0L) return false
        return kotlin.math.abs(targetAtMs - alreadyArmedAtMs) <= 60_000L
    }

    /**
     * 다음 시간대 예약을 마친 뒤, 지금 열린 시간대나 1회 알림이 있으면 워커를 바로 한 번 돌릴지.
     * 워커 자신의 호출이면(무한 반복 방지) 돌리지 않는다.
     */
    fun shouldRunNowAfterArm(fromWorker: Boolean, openWindow: Boolean, pendingOneOff: Boolean): Boolean =
        !fromWorker && (openWindow || pendingOneOff)
}

// ───────────────────────────── 위젯 다시 그리기 생략 ─────────────────────────────

/**
 * 위젯(상세·핵심)이 지금 그릴 표시 값이 직전에 그린 것과 완전히 같으면
 * AppWidgetManager.updateAppWidget(IPC)를 다시 부르지 않는다.
 * 사용자가 직접 누른 새로고침(manual)과 위젯이 새로 놓였을 때(provider onUpdate)는 force 로 항상 갱신한다.
 */
object WidgetSnapshotDiff {
    fun signature(night: Boolean, d: WidgetDisplay): String = buildString {
        append(if (night) "N" else "L")
        val parts = arrayOf(
            if (d.empty) "1" else "0",
            d.routeCompact, d.routeDetail, d.routeType ?: "\u0000",
            d.stationLine,
            d.etaCompact, d.etaDetail,
            d.etaCompactSizeSp.toString(), d.etaDetailSizeSp.toString(), d.etaAlpha.toString(),
            d.seatCompact ?: "\u0000", d.seatDetail ?: "\u0000",
            if (d.seatNeutral) "1" else "0", d.seatUrgency.name, d.seatAlpha.toString(),
            d.updatedDetail, d.metaCompact, d.nextLine, d.liveHint,
            if (d.refreshing) "1" else "0"
        )
        for (p in parts) append('\u001f').append(p)
    }

    fun shouldUpdate(force: Boolean, lastSignature: String?, newSignature: String): Boolean {
        if (force) return true
        if (lastSignature.isNullOrEmpty()) return true
        return lastSignature != newSignature
    }
}

// ───────────────────────────── 도착 정보 짧은 캐시 ─────────────────────────────

/**
 * 같은 정류장(stationId)의 도착 정보를 TTL(기본 10초) 안에 다시 요청하면 네트워크 대신 마지막 응답을 돌려준다.
 * - 설정 여러 개가 같은 정류장을 볼 때, 앱 진입 직후 위치 콜백으로 곧바로 다시 새로고침할 때,
 *   알림 워커 직후 위젯 작업이 같은 정류장을 볼 때의 중복 HTTP 요청을 막는다.
 * - 자동 새로고침 최소 간격(15초)보다 짧게 잡아 정상 자동 갱신을 막지 않는다.
 * - 실패한 응답은 캐시에 넣지 않는다. 사용자가 직접 누른 새로고침(manual)은 fresh=true 로 캐시를 건너뛴다.
 */
class ArrivalTtlCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = 8
) {
    private class Entry(val list: List<Arrival>, val atMs: Long)

    private val map = object : LinkedHashMap<String, Entry>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(stationId: String, nowMs: Long): List<Arrival>? {
        val e = map[stationId] ?: return null
        if (nowMs < e.atMs || nowMs - e.atMs > ttlMs) {
            map.remove(stationId)
            return null
        }
        return e.list
    }

    @Synchronized
    fun put(stationId: String, list: List<Arrival>, nowMs: Long) {
        if (stationId.isEmpty()) return
        map[stationId] = Entry(list, nowMs)
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size

    companion object {
        /** 자동 새로고침 최소 간격(15초)보다 짧은 기본 TTL */
        const val DEFAULT_TTL_MS = 10_000L
    }
}
