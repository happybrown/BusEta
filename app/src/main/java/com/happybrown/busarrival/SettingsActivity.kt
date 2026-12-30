package com.happybrown.busarrival

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 앱 전용 설정: 테마, 자동 새로고침, 자동 끄기 반경, 소리·진동, JSON 백업 */
class SettingsActivity : StyledActivity() {

    private lateinit var prefs: Prefs
    private lateinit var content: LinearLayout
    private lateinit var backupStatus: TextView
    private var statusMessage: String = ""

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val json = BackupCodec.encode(prefs.loadSettings(), prefs.globalSettings(), System.currentTimeMillis())
            contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            showStatus("✓ 백업 파일을 저장했어요 (설정 ${prefs.loadSettings().size}개)")
        } catch (e: Exception) {
            showStatus("⚠ 저장하지 못했어요: ${e.message ?: "파일 오류"}")
        }
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFrom(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        applyInsetsPadding(root, 16, 8, 16, 28)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(pal.bg)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root)
        })

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        header.addView(pill("←", pal.surface2, pal.text, size = 16f, hPad = 12, vPad = 8) { finish() })
        val headCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headCol.addView(tv("설정", 22f, pal.text, true))
        headCol.addView(tv("테마 · 새로고침 · 알림 · 백업", 12.5f, pal.dim).apply { setPadding(0, dp(3), 0, 0) })
        header.addView(headCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(12)
        })
        root.addView(header)

        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(content)

        backupStatus = tv("", 13f, pal.primarySoftText, true).apply {
            setPadding(dp(2), dp(10), 0, 0)
            visibility = View.GONE
        }

        rebuildContent()
    }

    private fun rebuildContent() {
        content.removeAllViews()

        // ── 테마 ──
        val themeCard = card(radiusDp = 24f)
        themeCard.addView(tv("테마", 16f, pal.text, true))
        themeCard.addView(tv("앱을 켜는 순간 선택한 테마가 바로 적용돼요", 12.5f, pal.dim).apply {
            setPadding(0, dp(4), 0, dp(12))
        })
        themeCard.addView(chipRows(
            listOf("시스템" to 0, "라이트" to 1, "다크" to 2),
            selected = prefs.themeMode
        ) { mode ->
            prefs.themeMode = mode
            BusEtaApp.applyThemeMode(mode)
            rebuildContent()
        })
        content.addView(themeCard, lpMatch(top = 6))

        // ── 자동 새로고침 ──
        val refreshCard = card(radiusDp = 24f)
        refreshCard.addView(tv("자동 새로고침", 16f, pal.text, true))
        refreshCard.addView(tv("도착판을 새로 불러오는 간격", 12.5f, pal.dim).apply {
            setPadding(0, dp(4), 0, dp(12))
        })
        refreshCard.addView(chipRows(
            listOf("15초" to 15, "30초" to 30, "60초" to 60),
            selected = prefs.refreshSec
        ) { sec ->
            prefs.refreshSec = sec
            rebuildContent()
        })
        content.addView(refreshCard, lpMatch(top = 14))

        // ── 자동 끄기 반경 ──
        val radiusCard = card(radiusDp = 24f)
        radiusCard.addView(tv("정류장 반경 자동 끄기", 16f, pal.text, true))
        radiusCard.addView(tv("정류장에서 이 반경 밖으로 벗어나면 그날 알림을 쉬어요 (위치 권한 필요)", 12.5f, pal.dim).apply {
            setPadding(0, dp(4), 0, dp(12))
        })
        val curRadius = prefs.autoDisableRadiusM
        radiusCard.addView(chipRows(
            listOf("사용 안 함" to 0, "1km" to 1000, "2km" to 2000, "3km" to 3000, "5km" to 5000),
            selected = curRadius
        ) { m ->
            prefs.setAutoDisableRadius(m)
            rebuildContent()
        })
        content.addView(radiusCard, lpMatch(top = 14))

        // ── 알림 소리·진동 ──
        val alertCard = card(radiusDp = 24f)
        alertCard.addView(tv("알림", 16f, pal.text, true))
        alertCard.addView(switchRow("알림 받기", "끄면 도착 알림을 보내지 않아요", prefs.enabled) {
            prefs.enabled = it
        })
        alertCard.addView(switchRow("소리", "도착 알림에 소리를 울려요", prefs.soundOn) {
            prefs.soundOn = it
        })
        alertCard.addView(switchRow("진동", "도착 알림에 진동을 울려요", prefs.vibrateOn) {
            prefs.vibrateOn = it
        })
        content.addView(alertCard, lpMatch(top = 14))

        // ── 백업 ──
        val backupCard = card(radiusDp = 24f)
        backupCard.addView(tv("백업 · 복원", 16f, pal.text, true))
        backupCard.addView(tv("저장한 정류장 설정과 앱 설정을 JSON 파일로 내보내고 다시 불러올 수 있어요.", 12.5f, pal.dim)
            .apply { setPadding(0, dp(4), 0, dp(12)) })
        val backupRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        backupRow.addView(pill("⬇ JSON 내보내기", pal.primarySoft, pal.primarySoftText, size = 13.5f, hPad = 10, vPad = 11) {
            val stamp = SimpleDateFormat("yyyyMMdd", Locale.KOREA).format(Date())
            try {
                exportLauncher.launch("buseta-backup-$stamp.json")
            } catch (e: Exception) {
                showStatus("⚠ 파일 저장 화면을 열지 못했어요")
            }
        }, lpWeight(1f))
        backupRow.addView(pill("⬆ JSON 가져오기", pal.surface2, pal.text, size = 13.5f, hPad = 10, vPad = 11) {
            try {
                importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            } catch (e: Exception) {
                showStatus("⚠ 파일 선택 화면을 열지 못했어요")
            }
        }, lpWeight(1f, start = 8))
        backupCard.addView(backupRow)
        if (statusMessage.isNotEmpty()) {
            backupStatus.text = statusMessage
            backupStatus.visibility = View.VISIBLE
            if (backupStatus.parent != null) (backupStatus.parent as ViewGroup).removeView(backupStatus)
            backupCard.addView(backupStatus)
        }
        content.addView(backupCard, lpMatch(top = 14))

        // ── 정보 ──
        val aboutCard = card(radiusDp = 24f)
        aboutCard.addView(tv("버스에타 정보", 16f, pal.text, true))
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "—"
        } catch (e: Exception) { "—" }
        aboutCard.addView(tv("버전  v$version", 13.5f, pal.text).apply { setPadding(0, dp(8), 0, 0) })
        aboutCard.addView(tv("도착 정보: 경기버스정보 실시간 공개 API · 로그인·키 없음", 12.5f, pal.dim).apply {
            setPadding(0, dp(4), 0, 0)
        })
        content.addView(aboutCard, lpMatch(top = 14))

        content.addView(tv("버스에타 · BusEta", 11f, pal.dim).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        })
    }

    /** 선택지 칩들을 한 줄에 3개씩 배치 */
    private fun chipRows(options: List<Pair<String, Int>>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val chunks = options.chunked(3)
        for ((ci, chunk) in chunks.withIndex()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((idx, pair) in chunk.withIndex()) {
                val (label, value) = pair
                val on = value == selected
                val chip = TextView(this).apply {
                    text = label
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setPadding(dp(4), dp(11), dp(4), dp(11))
                    isClickable = true
                    setTextColor(if (on) pal.onPrimary else pal.text)
                    if (on) setTypeface(typeface, android.graphics.Typeface.BOLD)
                    background = ripple(rounded(if (on) pal.primary else pal.surface2, 999f))
                    setOnClickListener { onSelect(value) }
                }
                row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { if (idx < chunk.size - 1) marginEnd = dp(6) })
            }
            for (i in chunk.size until 3) {
                row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(6) })
            }
            box.addView(row, lpMatch(top = if (ci == 0) 0 else 6))
        }
        return box
    }

    private fun importFrom(uri: Uri) {
        val text = try {
            contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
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
        MaterialAlertDialogBuilder(this)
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
        Toast.makeText(this, "✓ 설정 ${merged.size}개로 가져왔어요", Toast.LENGTH_SHORT).show()
        showStatus("✓ 설정 ${merged.size}개로 가져왔어요")
    }

    private fun showStatus(msg: String) {
        statusMessage = msg
        rebuildContent()
    }
}
