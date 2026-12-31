package com.happybrown.busarrival

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 설정 탭: 테마·자동 새로고침·반경 자동 끄기·알림 소리/진동·권한 상태·JSON 백업·앱 정보.
 * 예전 전용 SettingsActivity 화면을 그대로 탭 안으로 옮겨 단일 구현으로 쓴다.
 */
class SettingsPanel(
    private val host: MainActivity,
    private val prefs: Prefs,
    private val launchExport: () -> Unit,
    private val launchImport: () -> Unit
) {
    private lateinit var content: LinearLayout
    private var statusMessage: String = ""
    private var previewIndex: Int = 0

    // ── 인앱 업데이트 상태 ──
    private enum class UpdateUiState { IDLE, CHECKING, LATEST, NEWER, FAILED }
    private var updateState = UpdateUiState.IDLE
    private var pendingRelease: UpdateCheck.Release? = null
    /** 다운로드 진행률(0~100). 진행 중이 아니면 -1 */
    private var updatePercent = -1
    private var updateStatusView: TextView? = null

    fun build(): View {
        val pal = host.pal
        val root = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        host.applyTopInsetPadding(root, 16, 8, 16, 24)

        val header = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(10))
        }
        val headCol = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        headCol.addView(host.tv("설정", 26f, pal.text, true))
        headCol.addView(host.tv("테마 · 새로고침 · 알림 · 권한 · 백업", 12.5f, pal.dim).apply {
            setPadding(0, host.dp(4), 0, 0)
        })
        header.addView(headCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        content = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        root.addView(content)

        rebuild()
        return ScrollView(host).apply {
            setBackgroundColor(pal.bg)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root)
        }
    }

    /** 탭으로 돌아오거나 권한 결과·가져오기 뒤에 다시 그린다 */
    fun refresh() {
        if (::content.isInitialized) rebuild()
    }

    private fun rebuild() {
        val pal = host.pal
        updateStatusView = null
        content.removeAllViews()

        // ── 테마 ──
        val themeCard = host.card(radiusDp = 24f)
        themeCard.addView(host.tv("테마", 16f, pal.text, true))
        themeCard.addView(host.tv("앱을 켜는 순간 선택한 테마가 바로 적용돼요", 12.5f, pal.dim).apply {
            setPadding(0, host.dp(4), 0, host.dp(12))
        })
        themeCard.addView(chipRows(
            listOf("시스템" to 0, "라이트" to 1, "다크" to 2),
            selected = prefs.themeMode
        ) { mode ->
            prefs.themeMode = mode
            BusEtaApp.applyThemeMode(mode)
            host.onGlobalSettingsChanged()
            rebuild()
        })
        content.addView(themeCard, host.lpMatch(top = 4))

        // ── 자동 새로고침 ──
        val refreshCard = host.card(radiusDp = 24f)
        refreshCard.addView(host.tv("자동 새로고침", 16f, pal.text, true))
        refreshCard.addView(host.tv("도착판을 새로 불러오는 간격", 12.5f, pal.dim).apply {
            setPadding(0, host.dp(4), 0, host.dp(12))
        })
        refreshCard.addView(chipRows(
            listOf("15초" to 15, "30초" to 30, "60초" to 60),
            selected = prefs.refreshSec
        ) { sec ->
            prefs.refreshSec = sec
            host.onGlobalSettingsChanged()
            rebuild()
        })
        content.addView(refreshCard, host.lpMatch(top = 14))

        // ── 자동 끄기 반경 ──
        val radiusCard = host.card(radiusDp = 24f)
        radiusCard.addView(host.tv("정류장 반경 자동 끄기", 16f, pal.text, true))
        radiusCard.addView(host.tv("정류장에서 이 반경 밖에 있는 동안은 알림을 쉬어요 (위치 권한 필요)", 12.5f, pal.dim).apply {
            setPadding(0, host.dp(4), 0, host.dp(12))
        })
        radiusCard.addView(chipRows(
            listOf("사용 안 함" to 0, "1km" to 1000, "2km" to 2000, "3km" to 3000, "5km" to 5000),
            selected = prefs.autoDisableRadiusM
        ) { m ->
            prefs.setAutoDisableRadius(m)
            host.onGlobalSettingsChanged()
            rebuild()
        })
        content.addView(radiusCard, host.lpMatch(top = 14))

        // ── 알림 소리·진동·강한 진동·음성 안내 ──
        val alertCard = host.card(radiusDp = 24f)
        alertCard.addView(host.tv("알림", 16f, pal.text, true))
        alertCard.addView(host.switchRow("알림 받기", "끄면 도착 알림을 보내지 않아요", prefs.enabled) {
            prefs.enabled = it
            host.onGlobalSettingsChanged()
        })
        alertCard.addView(host.switchRow("소리", "도착 알림에 소리를 울려요", prefs.soundOn) {
            prefs.soundOn = it
        })
        alertCard.addView(host.switchRow("진동", "도착 알림에 진동을 울려요 (끄면 소리만·무음으로 울려요)", prefs.vibrateOn) {
            prefs.vibrateOn = it
            rebuild()
        })
        alertCard.addView(host.tv("진동 세기", 14.5f, if (prefs.vibrateOn) pal.text else pal.dim, true).apply {
            setPadding(0, host.dp(12), 0, host.dp(2))
        })
        alertCard.addView(host.tv(
            if (prefs.vibrateOn) "기본은 짧게 두 번, 강하게는 길게 세 번 울려요"
            else "진동을 켜면 진동 세기를 고를 수 있어요",
            12f, pal.dim
        ).apply { setPadding(0, 0, 0, host.dp(8)) })
        if (prefs.vibrateOn) {
            alertCard.addView(chipRows(
                listOf("기본" to 0, "강하게" to 1),
                selected = if (prefs.strongVibe) 1 else 0,
                columns = 2
            ) { v ->
                prefs.strongVibe = v == 1
                rebuild()
            })
        }
        alertCard.addView(host.switchRow(
            "음성 안내",
            "도착 알림과 함께 안내 음성을 재생해요",
            prefs.ttsOn
        ) {
            prefs.ttsOn = it
            if (!it) VoiceAnnouncer.stop()
        })
        val testRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        testRow.addView(host.pill("🔔 테스트 알림", pal.primarySoft, pal.primarySoftText, size = 13.5f, hPad = 10, vPad = 11) {
            sendTestAlert()
        }, host.lpWeight(1f))
        testRow.addView(host.pill("🔊 미리 듣기", pal.surface2, pal.text, size = 13.5f, hPad = 10, vPad = 11) {
            previewVoiceClip()
        }, host.lpWeight(1f, start = 8))
        alertCard.addView(testRow, host.lpMatch(top = 12))
        alertCard.addView(host.tv("테스트 알림은 지금 설정한 소리·진동·음성 안내로 바로 한 번 울려요", 12f, pal.dim).apply {
            setPadding(0, host.dp(8), 0, 0)
        })
        alertCard.addView(host.switchRow("공휴일엔 알림 쉬기", "신정·설날·추석 같은 공휴일엔 알림을 보내지 않아요", prefs.skipHolidays) {
            prefs.skipHolidays = it
            host.onGlobalSettingsChanged()
        })
        content.addView(alertCard, host.lpMatch(top = 14))

        // ── 알림 점검: 권한 · 배터리 최적화 · 마지막 자동 확인 ──
        val permCard = host.card(radiusDp = 24f)
        permCard.addView(host.tv("알림 점검", 16f, pal.text, true))
        permCard.addView(host.tv("알림이 제때 오도록 권한과 배터리 설정을 확인해요", 12.5f, pal.dim).apply {
            setPadding(0, host.dp(4), 0, host.dp(4))
        })
        val notifRuntimeOk = Build.VERSION.SDK_INT < 33 ||
            host.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val notifEnabled = NotificationManagerCompat.from(host).areNotificationsEnabled()
        val notifOk = notifRuntimeOk && notifEnabled
        when {
            notifOk -> permCard.addView(permStatusRow("🔔", "알림", true, null))
            !notifRuntimeOk -> permCard.addView(permStatusRow("🔔", "알림", false, "권한 허용") {
                host.requestNotifPermission()
            })
            else -> permCard.addView(permStatusRow("🔔", "알림", false, "알림 설정") {
                host.openNotificationSettings()
            })
        }
        val locOk =
            host.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                host.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (locOk) permCard.addView(permStatusRow("📍", "위치", true, null))
        else permCard.addView(permStatusRow("📍", "위치", false, "권한 허용") { host.requestLocationPermission() })
        val pm = host.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryFree = try {
            pm?.isIgnoringBatteryOptimizations(host.packageName) ?: false
        } catch (e: Exception) {
            false
        }
        if (batteryFree) {
            permCard.addView(permStatusRow("🔋", "배터리 최적화", true, null, okLabel = "제한 없음"))
        } else {
            permCard.addView(permStatusRow("🔋", "배터리 최적화", false, "설정 열기", offLabel = "제한 있음") { openBatterySettings() })
        }
        val lastAt = prefs.lastWorkerAt
        val lastText = if (lastAt <= 0L) "아직 없음"
        else EtaLogic.ageLabel(lastAt, System.currentTimeMillis()).ifEmpty { "방금" }
        permCard.addView(infoStatusRow("⏱", "마지막 자동 확인", lastText))
        content.addView(permCard, host.lpMatch(top = 14))

        // ── 백업 ──
        val backupCard = host.card(radiusDp = 24f)
        backupCard.addView(host.tv("백업 · 복원", 16f, pal.text, true))
        backupCard.addView(
            host.tv("저장한 정류장 설정과 앱 설정을 JSON 파일로 내보내고 다시 불러올 수 있어요.", 12.5f, pal.dim)
                .apply { setPadding(0, host.dp(4), 0, host.dp(12)) }
        )
        val backupRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        backupRow.addView(host.pill("⬇ JSON 내보내기", pal.primarySoft, pal.primarySoftText, size = 13.5f, hPad = 10, vPad = 11) {
            try {
                launchExport()
            } catch (e: Exception) {
                showStatus("⚠ 파일 저장 화면을 열지 못했어요")
            }
        }, host.lpWeight(1f))
        backupRow.addView(host.pill("⬆ JSON 가져오기", pal.surface2, pal.text, size = 13.5f, hPad = 10, vPad = 11) {
            try {
                launchImport()
            } catch (e: Exception) {
                showStatus("⚠ 파일 선택 화면을 열지 못했어요")
            }
        }, host.lpWeight(1f, start = 8))
        backupCard.addView(backupRow)
        if (statusMessage.isNotEmpty()) {
            backupCard.addView(host.tv(statusMessage, 13f, pal.primarySoftText, true).apply {
                setPadding(host.dp(2), host.dp(10), 0, 0)
            })
        }
        content.addView(backupCard, host.lpMatch(top = 14))

        // ── 정보 ──
        val aboutCard = host.card(radiusDp = 24f)
        aboutCard.addView(host.tv("버스에타 정보", 16f, pal.text, true))
        val version = UpdateCheck.installedVersion(host)
        aboutCard.addView(host.tv("버전  v$version", 13.5f, pal.text).apply { setPadding(0, host.dp(8), 0, 0) })
        aboutCard.addView(host.tv("도착 정보: 경기버스정보 실시간 공개 API · 로그인·키 없음", 12.5f, pal.dim).apply {
            setPadding(0, host.dp(4), 0, 0)
        })

        // ── 업데이트 ──
        aboutCard.addView(host.hDivider())
        aboutCard.addView(host.tv("업데이트", 14.5f, pal.text, true))
        val (statusText, statusColor) = updateStatus(version)
        updateStatusView = host.tv(statusText, 12.5f, statusColor, true).apply {
            setPadding(0, host.dp(4), 0, host.dp(10))
        }
        aboutCard.addView(updateStatusView)
        val updateRow = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
        updateRow.addView(host.pill(updateButtonLabel(), pal.primarySoft, pal.primarySoftText, size = 13.5f, hPad = 10, vPad = 11) {
            onUpdateButtonClick()
        }, host.lpWeight(1f))
        updateRow.addView(host.pill("GitHub 저장소 열기", pal.surface2, pal.text, size = 13.5f, hPad = 10, vPad = 11) {
            try {
                host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/happybrown/BusEta")))
            } catch (e: Exception) {
                Toast.makeText(host, "브라우저를 열지 못했어요", Toast.LENGTH_SHORT).show()
            }
        }, host.lpWeight(1f, start = 8))
        aboutCard.addView(updateRow)
        content.addView(aboutCard, host.lpMatch(top = 14))

        content.addView(host.tv("버스에타 · BusEta", 11f, pal.dim).apply {
            gravity = Gravity.CENTER
            setPadding(0, host.dp(18), 0, 0)
        })
    }

    // ───────── 인앱 업데이트 ─────────

    /** 상태 줄 문구와 색: 진행률 % · 확인 중 · 최신 · 새 버전 · 오류 · 저장된 마지막 확인 결과 */
    private fun updateStatus(version: String): Pair<String, Int> {
        val pal = host.pal
        if (updatePercent in 0..100) return "업데이트 다운로드 중 · $updatePercent%" to pal.primarySoftText
        when (updateState) {
            UpdateUiState.CHECKING -> return "새 버전을 확인하고 있어요…" to pal.dim
            UpdateUiState.LATEST -> return "최신 버전입니다" to pal.tealSoftText
            UpdateUiState.NEWER -> return "v${pendingRelease?.version.orEmpty()} 업데이트 가능" to pal.primarySoftText
            UpdateUiState.FAILED -> return "확인하지 못했어요 · 다시 시도해 주세요" to pal.coralSoftText
            UpdateUiState.IDLE -> Unit
        }
        val st = UpdateCheck.state(UpdateCheck.prefs(host))
        val latest = st.latest
        return when {
            st.answeredAt > 0L && latest != null && UpdateCheck.compare(latest, version) > 0 ->
                "v$latest 업데이트 가능" to pal.primarySoftText
            st.answeredAt > 0L -> "최신 버전입니다" to pal.tealSoftText
            else -> "업데이트를 확인해 보세요" to pal.dim
        }
    }

    private fun updateButtonLabel(): String = when (updateState) {
        UpdateUiState.CHECKING -> "확인 중…"
        UpdateUiState.NEWER -> if (pendingRelease != null) "업데이트 설치" else "업데이트 확인"
        UpdateUiState.FAILED -> "다시 시도"
        else -> "업데이트 확인"
    }

    private fun onUpdateButtonClick() {
        if (updateState == UpdateUiState.CHECKING) return
        val known = pendingRelease
        if (updateState == UpdateUiState.NEWER && known != null) {
            if (updatePercent in 0..100) return
            host.showUpdateDialog(known)
            return
        }
        checkForUpdate()
    }

    /** GitHub 에 지금 물어본다. 새 버전이면 결과를 보여 주고 업데이트 다이얼로그를 바로 연다. */
    private fun checkForUpdate() {
        updateState = UpdateUiState.CHECKING
        pendingRelease = null
        updatePercent = -1
        rebuild()
        UpdateCheck.checkNow(UpdateCheck.prefs(host), UpdateCheck.installedVersion(host)) { result ->
            if (!::content.isInitialized) return@checkNow
            when (result) {
                is UpdateCheck.Result.Newer -> {
                    updateState = UpdateUiState.NEWER
                    pendingRelease = result.release
                    rebuild()
                    host.showUpdateDialog(result.release)
                }
                UpdateCheck.Result.Latest -> {
                    updateState = UpdateUiState.LATEST
                    rebuild()
                }
                UpdateCheck.Result.Failed -> {
                    updateState = UpdateUiState.FAILED
                    rebuild()
                }
            }
        }
    }

    /** 업데이트 다이얼로그의 다운로드 진행률(0~100), 끝나면 -1 */
    fun onUpdateProgress(percent: Int) {
        updatePercent = percent
        val v = updateStatusView ?: return
        if (percent < 0) {
            val (text, color) = updateStatus(UpdateCheck.installedVersion(host))
            v.text = text
            v.setTextColor(color)
            return
        }
        v.text = "업데이트 다운로드 중 · $percent%"
        v.setTextColor(host.pal.primarySoftText)
    }

    /** 업데이트 다이얼로그가 닫혔을 때: 진행률 표시를 지우고 상태를 다시 계산한다 */
    fun onUpdateDialogClosed() {
        updatePercent = -1
        if (::content.isInitialized) rebuild()
    }

    private fun permStatusRow(
        icon: String, label: String, ok: Boolean, actionLabel: String?,
        okLabel: String = "허용됨", offLabel: String = "꺼짐", action: (() -> Unit)? = null
    ): View {
        val pal = host.pal
        val row = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, host.dp(10), 0, host.dp(2))
        }
        row.addView(host.tv(icon, 17f, pal.text))
        row.addView(host.tv(label, 15f, pal.text, true).apply { setPadding(host.dp(8), 0, 0, 0) })
        row.addView(View(host), LinearLayout.LayoutParams(0, 1, 1f))
        if (ok) {
            row.addView(host.softPill(okLabel, pal.tealSoft, pal.tealSoftText, size = 12.5f))
        } else {
            row.addView(host.softPill(offLabel, pal.amberSoft, pal.amberSoftText, size = 12.5f))
            if (actionLabel != null && action != null) {
                row.addView(
                    host.pill(actionLabel, pal.primary, pal.onPrimary, size = 12.5f, hPad = 12, vPad = 8, onClick = action),
                    host.lpWrap(start = 6)
                )
            }
        }
        return row
    }

    /** 값만 보여 주는 상태 줄 (예: 마지막 자동 확인 · 3분 전) */
    private fun infoStatusRow(icon: String, label: String, value: String): View {
        val pal = host.pal
        val row = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, host.dp(10), 0, host.dp(2))
        }
        row.addView(host.tv(icon, 17f, pal.text))
        row.addView(host.tv(label, 15f, pal.text, true).apply { setPadding(host.dp(8), 0, 0, 0) })
        row.addView(View(host), LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(host.softPill(value, pal.surface2, pal.dim, size = 12.5f))
        return row
    }

    /** 배터리 최적화 해제 화면 열기 (실패하면 시스템 목록 → 앱 정보 순서로) */
    private fun openBatterySettings() {
        try {
            host.startActivity(
                Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${host.packageName}")
                )
            )
        } catch (e: Exception) {
            try {
                host.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e2: Exception) {
                host.openAppDetailsSettings()
            }
        }
    }

    /** 선택지 칩들을 한 줄에 columns 개씩 배치 */
    private fun chipRows(options: List<Pair<String, Int>>, selected: Int, columns: Int = 3, onSelect: (Int) -> Unit): LinearLayout {
        val pal = host.pal
        val box = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val chunks = options.chunked(columns)
        for ((ci, chunk) in chunks.withIndex()) {
            val row = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
            for ((idx, pair) in chunk.withIndex()) {
                val (label, value) = pair
                val on = value == selected
                val chip = TextView(host).apply {
                    text = label
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setPadding(host.dp(4), host.dp(11), host.dp(4), host.dp(11))
                    isClickable = true
                    setTextColor(if (on) pal.onPrimary else pal.text)
                    if (on) setTypeface(typeface, android.graphics.Typeface.BOLD)
                    background = host.ripple(host.rounded(if (on) pal.primary else pal.surface2, 999f))
                    setOnClickListener { onSelect(value) }
                }
                row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { if (idx < chunk.size - 1) marginEnd = host.dp(6) })
            }
            for (i in chunk.size until columns) {
                row.addView(View(host), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = host.dp(6) })
            }
            box.addView(row, host.lpMatch(top = if (ci == 0) 0 else 6))
        }
        return box
    }

    // ───────── 음성 안내·테스트 알림 ─────────

    /**
     * 미리 듣기는 누를 때마다 준비된 7가지 안내 중 다음 클립을 들려준다 (첫 번째는 5분 전 안내).
     * 미디어 볼륨으로 재생하므로 진동·무음 모드에서도 들리고, 볼륨이 0이면 높이라고 안내한다.
     * 재생에 실패하면 조용히 넘어가지 않고 토스트로 알려 준다.
     */
    private fun previewVoiceClip() {
        val clip = PREVIEW_CLIPS[previewIndex % PREVIEW_CLIPS.size]
        previewIndex = (previewIndex + 1) % PREVIEW_CLIPS.size
        val label = CLIP_LABELS.getValue(clip)
        val am = host.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val mediaVolume = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 1
        if (VoicePlaybackPolicy.previewNeedsVolumeHint(isPreview = true, mediaVolume = mediaVolume)) {
            Toast.makeText(host, "🔊 $label · 미디어 볼륨을 높여 주세요", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(host, "🔊 $label", Toast.LENGTH_SHORT).show()
        }
        VoiceAnnouncer.play(host, clip, isPreview = true) { msg ->
            Toast.makeText(host, "⚠ $msg", Toast.LENGTH_SHORT).show()
        }
    }

    /** 지금 설정한 소리·진동·음성 안내로 실제 도착 알림을 바로 한 번 울려 본다 (같은 ID 지우고 다시 올리기 포함) */
    private fun sendTestAlert() {
        val runtimeOk = Build.VERSION.SDK_INT < 33 ||
            host.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!runtimeOk) {
            Toast.makeText(host, "알림 권한을 먼저 허용해 주세요", Toast.LENGTH_SHORT).show()
            host.requestNotifPermission()
            return
        }
        if (!NotificationManagerCompat.from(host).areNotificationsEnabled()) {
            Toast.makeText(host, "시스템 알림이 꺼져 있어요. 알림 설정에서 켜 주세요", Toast.LENGTH_SHORT).show()
            host.openNotificationSettings()
            return
        }
        Notify.alert(host, prefs, TEST_SETTING, TEST_ARRIVAL, threshold = 5, isRefresh = false)
        Toast.makeText(host, "🔔 테스트 알림을 보냈어요", Toast.LENGTH_SHORT).show()
    }

    // ───────── 백업 파일 ─────────

    fun onExportResult(uri: Uri?) {
        if (uri == null) return
        try {
            val json = BackupCodec.encode(prefs.loadSettings(), prefs.globalSettings(), System.currentTimeMillis())
            host.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            showStatus("✓ 백업 파일을 저장했어요 (설정 ${prefs.loadSettings().size}개)")
        } catch (e: Exception) {
            showStatus("⚠ 저장하지 못했어요: ${e.message ?: "파일 오류"}")
        }
    }

    fun importFrom(uri: Uri) {
        val text = try {
            host.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        } catch (e: Exception) {
            null
        }
        if (text == null) {
            showStatus("⚠ 파일을 읽지 못했어요")
            return
        }
        val decoded = try {
            BackupCodec.decode(text)
        } catch (e: IllegalArgumentException) {
            showStatus("⚠ ${e.message ?: "백업 파일을 읽지 못했어요"}")
            return
        }
        if (decoded.settings.isEmpty() && decoded.global == null) {
            showStatus("⚠ 가져올 설정이 없어요")
            return
        }
        MaterialAlertDialogBuilder(host)
            .setTitle("백업 가져오기")
            .setMessage("설정 ${decoded.settings.size}개를 찾았어요.\n기존 설정에 추가할까요, 아니면 덮어쓸까요?")
            .setPositiveButton("추가") { _, _ -> applyImport(decoded, replace = false) }
            .setNeutralButton("덮어쓰기") { _, _ -> applyImport(decoded, replace = true) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun applyImport(decoded: BackupCodec.Decoded, replace: Boolean) {
        val current = prefs.loadSettings()
        val merged: MutableList<BusSetting> = if (replace) {
            ArrayList(decoded.settings)
        } else {
            val out = ArrayList(current)
            val ids = out.map { it.id }.toMutableSet()
            for (s in decoded.settings) {
                var c = s
                if (c.id in ids) c = c.copy(id = BusSetting.newId(), pinned = false)
                ids.add(c.id)
                out.add(c)
            }
            out
        }
        prefs.saveSettings(merged)
        decoded.global?.let {
            prefs.applyGlobalSettings(it)
            BusEtaApp.applyThemeMode(it.themeMode)
        }
        Toast.makeText(host, "✓ 설정 ${merged.size}개로 가져왔어요", Toast.LENGTH_SHORT).show()
        showStatus("✓ 설정 ${merged.size}개로 가져왔어요")
        host.onGlobalSettingsChanged()
        host.onSettingsChanged()
        // 가져온 설정을 위젯에도 바로 반영한다 (W5)
        WidgetUpdater.notifySettingsChanged(host.applicationContext)
        GeofenceManager.sync(host.applicationContext)
        AlertWorker.armNextWindow(host.applicationContext)
    }

    fun showStatus(msg: String) {
        statusMessage = msg
        if (::content.isInitialized) rebuild()
    }

    companion object {
        private const val TEST_ALERT_ID = "__buseta_test__"

        /** 테스트 알림용 가짜 도착 정보: 7007번 버스 · 5분 후 · 여유 23석 */
        private val TEST_SETTING = BusSetting(
            id = TEST_ALERT_ID,
            routeId = "test",
            routeNm = "7007",
            directionLabel = "",
            stationId = "test",
            stationName = "테스트 정류장",
            stationLat = 0.0,
            stationLng = 0.0,
            days = "",
            startMin = 0,
            endMin = 0,
            alertMins = emptySet(),
            enabled = false
        )

        private val TEST_ARRIVAL = Arrival(
            routeId = "test",
            routeNm = "7007",
            routeDestName = "",
            predictTime1 = 5,
            predictTime2 = -1,
            plateNo1 = "",
            plateNo2 = "",
            locationNo1 = 0,
            locationNo2 = 0,
            stationNm1 = "",
            stationNm2 = "",
            vehId1 = "",
            vehId2 = "",
            remainSeat1 = 23,
            remainSeat2 = -1,
            endBus1 = false,
            endBus2 = false,
            firstTime = "",
            lastTime = "",
            flag = ""
        )

        /** 미리 듣기 순서: 5분 전 → 곧 도착 → 10분 → 15분 → 20분 → 기본 → 만석 */
        private val PREVIEW_CLIPS = listOf(
            VoiceClipLogic.CLIP_5M,
            VoiceClipLogic.CLIP_SOON,
            VoiceClipLogic.CLIP_10M,
            VoiceClipLogic.CLIP_15M,
            VoiceClipLogic.CLIP_20M,
            VoiceClipLogic.CLIP_DEFAULT,
            VoiceClipLogic.CLIP_FULL
        )

        private val CLIP_LABELS = mapOf(
            VoiceClipLogic.CLIP_SOON to "곧 도착 안내",
            VoiceClipLogic.CLIP_5M to "5분 전 안내",
            VoiceClipLogic.CLIP_10M to "10분 전 안내",
            VoiceClipLogic.CLIP_15M to "15분 전 안내",
            VoiceClipLogic.CLIP_20M to "20분 전 안내",
            VoiceClipLogic.CLIP_DEFAULT to "기본 안내",
            VoiceClipLogic.CLIP_FULL to "만석 안내"
        )
    }
}
