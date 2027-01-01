package com.happybrown.busarrival

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/** Pure layout arithmetic for [UpdateDialog], kept apart so the no-jump sizing can be tested. */
internal object UpdateDialogLayout {
    /**
     * Dialog width in pixels: the screen minus [edgePx] (both side gaps together), capped at
     * [maxWidthPx]. Never zero or negative, even on a strange tiny or zero width report.
     */
    fun dialogWidthPx(screenWidthPx: Int, maxWidthPx: Int, edgePx: Int): Int =
        minOf(screenWidthPx - edgePx, maxWidthPx).coerceAtLeast(1)

    /**
     * The padding to apply for a system bar/cutout inset (left, top, right, bottom), or null
     * when it equals [current] -- then setPadding is skipped so the view does not re-layout
     * for an unchanged inset.
     */
    fun insetPaddingOrNull(current: IntArray?, left: Int, top: Int, right: Int, bottom: Int): IntArray? {
        val next = intArrayOf(left, top, right, bottom)
        return if (current != null && current.contentEquals(next)) null else next
    }
}

/**
 * A newer BusEta, as the update check found it (UpdateCheck): what it brings, from the
 * release's own notes, and the answers "나중에" / "다운로드 및 설치" / "GitHub에서 보기". Update
 * fetches and checks the signed APK (UpdateDownload) with its progress here, then asks Android
 * to install it through a PackageInstaller session (UpdateInstaller) -- after checking, on
 * Android 8+, that BusEta may install unknown apps; when it may not, Settings opens and the
 * install resumes on return. The OS's decision comes back through UpdateInstallReceiver.
 *
 * Built by hand in BusEta's own palette (like the rest of the app) rather than from layout XML.
 */
class UpdateDialog(
    private val activity: StyledActivity,
    private val release: UpdateCheck.Release,
    private val onProgress: (Int) -> Unit = {},
    private val onClose: () -> Unit = {},
) {
    private enum class Step { READY, DOWNLOADING, PERMISSION, INSTALLING, FAILED }

    private val ui = Handler(Looper.getMainLooper())
    private val cancelFlag = AtomicBoolean(false)
    private var dialog: Dialog? = null
    private var step = Step.READY
    private var file: File? = null

    private lateinit var statusTv: TextView
    private lateinit var progressBox: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var percentTv: TextView
    private lateinit var btnLater: TextView
    private lateinit var btnPrimary: TextView
    private lateinit var btnLink: TextView

    /** Shows the dialog. Call [onResume] from the activity's onResume for the permission return. */
    fun show() {
        val pal = activity.pal
        val d = activity.resources.displayMetrics.density
        fun px(dp: Int) = (dp * d).toInt()
        val apk = release.apk
        val current = UpdateCheck.installedVersion(activity)

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = activity.rounded(pal.surface, 28f, pal.border)
            setPadding(px(20), px(20), px(20), px(16))
        }

        // ── 머리글: 제목 · 버전 배지 ──
        val head = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        headCol.addView(activity.tv("업데이트가 있어요", 19f, pal.text, true))
        headCol.addView(activity.tv("현재 v$current → 새 v${release.version}", 13f, pal.primarySoftText, true).apply {
            setPadding(0, px(5), 0, 0)
        })
        head.addView(headCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(activity.softPill("v${release.version}", pal.primarySoft, pal.primarySoftText, size = 12.5f))
        column.addView(head)

        formatDate(release.publishedAt)?.let { date ->
            column.addView(activity.tv("${date} 공개", 12f, pal.dim).apply {
                setPadding(0, px(4), 0, 0)
            })
        }

        // ── 릴리스 노트 ──
        column.addView(activity.tv("이번 버전 변경 내용", 13.5f, pal.text, true).apply {
            setPadding(0, px(14), 0, px(6))
        })
        if (release.notes.isEmpty()) {
            column.addView(activity.tv("이번 버전의 변경 내용이 따로 정리되어 있지 않아요.", 13f, pal.dim))
        } else {
            val notesContent = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(12), px(8), px(12), px(8))
                background = activity.rounded(pal.surface2, 16f)
            }
            for (line in release.notes) {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, px(3), 0, px(3))
                }
                row.addView(activity.tv("•", 13.5f, pal.primary).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = px(7) })
                row.addView(activity.tv(line, 13.5f, pal.text).apply {
                    setLineSpacing(0f, 1.2f)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                notesContent.addView(row)
            }
            column.addView(MaxHeightScrollView(activity, px(220)).apply {
                isVerticalScrollBarEnabled = true
                addView(notesContent)
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        // ── 진행률 ──
        progressBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(pal.primary)
            progressBackgroundTintList = ColorStateList.valueOf(pal.surface3)
        }
        progressBox.addView(progressBar, LinearLayout.LayoutParams(0, px(10), 1f))
        percentTv = activity.tv("", 12.5f, pal.dim, true, tnum = true).apply {
            gravity = Gravity.END
            minWidth = px(38)
        }
        progressBox.addView(percentTv, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = px(8) })
        column.addView(progressBox, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = px(14) })

        // ── 상태 줄 ──
        statusTv = activity.tv("", 13f, pal.dim).apply {
            setLineSpacing(0f, 1.15f)
        }
        column.addView(statusTv, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = px(10) })

        // ── 버튼 ──
        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        btnLater = activity.pill("나중에", pal.surface2, pal.text, size = 14f, hPad = 10, vPad = 12) {
            onLaterClick()
        }
        btnPrimary = activity.pill(
            if (apk != null) "다운로드 및 설치" else "GitHub에서 보기",
            pal.primary, pal.onPrimary, size = 14f, hPad = 10, vPad = 12
        ) {
            onPrimaryClick()
        }
        btnRow.addView(btnLater, activity.lpWeight(1f))
        btnRow.addView(btnPrimary, activity.lpWeight(1f, start = 8))
        column.addView(btnRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = px(14) })

        btnLink = activity.tv("GitHub에서 보기", 12.5f, pal.primarySoftText, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, px(12), 0, px(2))
            isClickable = true
            setOnClickListener { openPageAndClose() }
        }
        column.addView(btnLink, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val scroll = MaxHeightScrollView(activity, (activity.resources.displayMetrics.heightPixels * 0.9f).toInt()).apply {
            isFillViewport = false
            addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        // Edge-to-edge dialogs draw behind the system bars: keep the card clear of them.
        // v0.11.1: the first padding is taken from the activity window's current insets *before*
        // the dialog is shown, so it is never resized or re-padded right after appearing (the
        // "jump"). The listener only reacts when the inset values actually change afterwards.
        var appliedPadding: IntArray? = null
        fun applyInsetPadding(insets: WindowInsetsCompat?) {
            if (insets == null) return
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val next = UpdateDialogLayout.insetPaddingOrNull(
                appliedPadding, bars.left, bars.top, bars.right, bars.bottom
            ) ?: return
            appliedPadding = next
            scroll.setPadding(next[0], next[1], next[2], next[3])
        }
        applyInsetPadding(ViewCompat.getRootWindowInsets(activity.window.decorView))
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            applyInsetPadding(insets)
            insets
        }

        val dlg = Dialog(activity)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dlg.setContentView(scroll)
        // Size, gravity and background are set before show() so the dialog appears at its final
        // bounds in one pass (setOnShowListener used to resize it after it was already drawn).
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setGravity(Gravity.CENTER)
        dlg.window?.setLayout(
            UpdateDialogLayout.dialogWidthPx(
                activity.resources.displayMetrics.widthPixels,
                px(440),
                px(32)
            ),
            WindowManager.LayoutParams.WRAP_CONTENT
        )
        dlg.setCanceledOnTouchOutside(false)
        dlg.setOnDismissListener {
            cancelFlag.set(true)
            UpdateInstallStatus.listener = null
            onProgress(-1)
            // The cache only: a downloaded APK a later check may still use stays until clean().
            if (step == Step.DOWNLOADING || step == Step.FAILED) UpdateDownload.clearCache(activity)
            onClose()
        }
        dialog = dlg

        // Right after launch the dialog opens; the OS answers an install session's commit
        // through UpdateInstallReceiver, which reports here while the dialog is showing.
        UpdateInstallStatus.listener = object : UpdateInstallStatus.Listener {
            override fun onInstallStatus(status: Int, message: String?) {
                if (step != Step.INSTALLING) return
                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        setStatus("시스템 확인창이 열렸어요. '업데이트'를 누르면 설치돼요", pal.dim)
                    }
                    PackageInstaller.STATUS_SUCCESS -> {
                        setStatus("업데이트를 설치했어요", pal.tealSoftText)
                        btnLater.text = "닫기"
                    }
                    else -> showFailed(installFailureMessage(status, message))
                }
            }
        }

        applyReady()
        dlg.show()
    }

    /** The activity resumed: back from the unknown-apps settings with permission granted. */
    fun onResume() {
        if (step == Step.PERMISSION && UpdateInstaller.canInstall(activity)) startInstall()
    }

    /** Dismisses the dialog (activity finishing). */
    fun dismiss() {
        dialog?.dismiss()
    }

    // ───────── 상태별 화면 ─────────

    private fun applyReady() {
        val pal = activity.pal
        val apk = release.apk
        step = Step.READY
        onProgress(-1)
        progressBox.isVisible = false
        if (apk != null) {
            setStatus(
                "설치 파일 ${Formatter.formatShortFileSize(activity, apk.size)} · 덮어쓰기로 업데이트돼요",
                pal.dim
            )
        } else {
            setStatus("이 릴리스에는 설치할 APK가 없어요. GitHub에서 확인해 주세요.", pal.amberSoftText)
        }
        btnLater.isVisible = true
        btnLater.isEnabled = true
        btnLater.text = "나중에"
        btnPrimary.isVisible = true
        btnPrimary.isEnabled = true
        btnPrimary.text = if (apk != null) "다운로드 및 설치" else "GitHub에서 보기"
        btnLink.isVisible = apk != null
    }

    private fun startDownload() {
        val pal = activity.pal
        if (release.apk == null) return
        step = Step.DOWNLOADING
        cancelFlag.set(false)
        progressBox.isVisible = true
        progressBar.isIndeterminate = true
        percentTv.text = "0%"
        setStatus("다운로드를 준비하고 있어요…", pal.dim)
        btnLater.isVisible = true
        btnLater.isEnabled = true
        btnLater.text = "취소"
        btnPrimary.isVisible = false
        btnLink.isVisible = false

        val appContext = activity.applicationContext
        Thread({
            val downloader = UpdateDownload(appContext)
            val (downloaded, failure) = downloader.download(
                release,
                { read, total ->
                    // UpdateDownload posts progress to the main thread.
                    if (step == Step.DOWNLOADING) onDownloadProgress(read, total)
                },
                { cancelFlag.get() }
            )
            ui.post {
                if (step != Step.DOWNLOADING) return@post
                if (downloaded == null) showFailed(downloadFailureMessage(failure))
                else onDownloaded(downloaded)
            }
        }, "buseta-update-download").apply { isDaemon = true }.start()
    }

    private fun onDownloadProgress(read: Long, total: Long) {
        val pal = activity.pal
        val percent = if (total > 0) ((read * 100) / total).toInt().coerceIn(0, 100) else 0
        progressBar.isIndeterminate = false
        progressBar.progress = percent
        percentTv.text = "$percent%"
        setStatus(
            "다운로드 중 · ${Formatter.formatShortFileSize(activity, read)} / ${Formatter.formatShortFileSize(activity, total)}",
            pal.dim
        )
        onProgress(percent)
    }

    private fun onDownloaded(f: File) {
        file = f
        onProgress(-1)
        if (!UpdateInstaller.canInstall(activity)) {
            step = Step.PERMISSION
            val pal = activity.pal
            progressBox.isVisible = false
            setStatus("설치를 허용하면 이어서 설치할 수 있어요. 설정에서 '허용'을 눌러 주세요.", pal.amberSoftText)
            btnLater.isVisible = true
            btnLater.isEnabled = true
            btnLater.text = "닫기"
            btnPrimary.isVisible = true
            btnPrimary.isEnabled = true
            btnPrimary.text = "설치 허용 설정"
            btnLink.isVisible = false
            openUnknownSourcesSettings()
            return
        }
        startInstall()
    }

    private fun startInstall() {
        val pal = activity.pal
        val f = file ?: return startDownload()
        step = Step.INSTALLING
        progressBox.isVisible = true
        progressBar.isIndeterminate = true
        percentTv.text = ""
        setStatus("설치 세션을 준비하고 있어요…", pal.dim)
        btnLater.isVisible = true
        btnLater.isEnabled = true
        btnLater.text = "닫기"
        btnPrimary.isVisible = false
        btnLink.isVisible = false

        val appContext = activity.applicationContext
        Thread({
            val result = UpdateInstaller(appContext).install(f, release.version)
            ui.post {
                if (step != Step.INSTALLING) return@post
                when (result) {
                    is UpdateInstaller.Result.Failed -> showFailed("설치를 시작하지 못했어요: ${result.message}")
                    UpdateInstaller.Result.Started ->
                        setStatus("시스템 설치 창을 여는 중이에요…", pal.dim)
                }
            }
        }, "buseta-update-install").apply { isDaemon = true }.start()
    }

    private fun showFailed(message: String) {
        val pal = activity.pal
        step = Step.FAILED
        progressBox.isVisible = false
        onProgress(-1)
        setStatus(message, pal.coralSoftText)
        btnLater.isVisible = true
        btnLater.isEnabled = true
        btnLater.text = "닫기"
        btnPrimary.isVisible = true
        btnPrimary.isEnabled = true
        btnPrimary.text = "다시 시도"
        btnLink.isVisible = release.apk != null
    }

    // ───────── 버튼 ─────────

    private fun onPrimaryClick() {
        when (step) {
            Step.READY -> if (release.apk != null) startDownload() else openPageAndClose()
            Step.PERMISSION -> openUnknownSourcesSettings()
            Step.INSTALLING -> Unit
            Step.FAILED -> {
                val f = file
                // An install failure cleared the cache, so the file may be gone: fetch again.
                if (f != null && f.isFile) startInstall() else startDownload()
            }
            Step.DOWNLOADING -> Unit
        }
    }

    private fun onLaterClick() {
        when (step) {
            Step.DOWNLOADING -> {
                cancelFlag.set(true)
                applyReady()
            }
            else -> dialog?.dismiss()
        }
    }

    private fun openUnknownSourcesSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${activity.packageName}")
        )
        val opened = runCatching { activity.startActivity(intent) }.isSuccess
        if (!opened) {
            Toast.makeText(activity, "설치 허용 설정 화면을 열지 못했어요", Toast.LENGTH_LONG).show()
        }
    }

    private fun openPageAndClose() {
        dialog?.dismiss()
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.page))) }
    }

    private fun setStatus(text: String, color: Int) {
        statusTv.text = text
        statusTv.setTextColor(color)
    }

    private fun downloadFailureMessage(failure: UpdateDownload.Failure?): String = when (failure) {
        UpdateDownload.Failure.VERIFY -> "내려받은 파일이 이 앱의 정식 서명본과 달라 설치할 수 없어요"
        else -> "업데이트 파일을 내려받지 못했어요. 네트워크를 확인하고 다시 시도해 주세요"
    }

    private fun installFailureMessage(status: Int, message: String?): String {
        val reason = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "설치가 취소됐어요"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "설치가 차단됐어요"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "설치 중인 앱과 충돌했어요"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "이 기기와 호환되지 않는 패키지예요"
            PackageInstaller.STATUS_FAILURE_INVALID -> "패키지 파일이 올바르지 않아요"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "저장 공간이 부족해 설치하지 못했어요"
            else -> "업데이트 설치에 실패했어요"
        }
        val detail = message?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
        return if (detail != null) "$reason ($detail)" else reason
    }

    /** "2026-12-31T07:15:33Z" as "2026년 12월 31일" in the device's locale, or null. */
    private fun formatDate(iso: String?): String? {
        if (iso.isNullOrBlank()) return null
        return runCatching {
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val date = parser.parse(iso) ?: return null
            SimpleDateFormat("yyyy년 M월 d일", Locale.getDefault()).format(date)
        }.getOrNull()
    }

    /** A [ScrollView] that never grows past [maxHeight] (long notes scroll inside). */
    private class MaxHeightScrollView(context: Context, private val maxHeight: Int) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }
}
