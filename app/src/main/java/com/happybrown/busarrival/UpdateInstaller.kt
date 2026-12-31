package com.happybrown.busarrival

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.io.File

/**
 * Installs a checked update APK through Android's [PackageInstaller] session API, instead of
 * handing a file to the package installer with a content URI.
 *
 * The verified `.apk` in the app cache is streamed into a full-install session
 * ([PackageInstaller.SessionParams.MODE_FULL_INSTALL]) for this package, fsynced and committed
 * with a broadcast [PendingIntent] to [UpdateInstallReceiver]. On Android 12+ (API 31+) the
 * session asks the OS not to require another user action where it allows that for a self
 * update (`USER_ACTION_NOT_REQUIRED`); when the OS still answers `STATUS_PENDING_USER_ACTION`
 * (and always on Android 8–11) the receiver opens the system confirmation intent it carries.
 */
class UpdateInstaller(private val context: Context) {

    sealed class Result {
        /** The session is committed; [UpdateInstallReceiver] will report what the OS decided. */
        object Started : Result()
        /** The session could not be created or written; [message] is for the status line. */
        class Failed(val message: String) : Result()
    }

    /**
     * Opens an install session for [apkFile], copies it in, fsyncs and commits it. The session
     * is closed (or abandoned on error) before this returns. Safe to call off the main thread.
     */
    fun install(apkFile: File, sessionIdExtra: String? = null): Result {
        if (!apkFile.isFile) return Result.Failed("업데이트 파일이 없어요")
        return try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                setAppPackageName(context.packageName)
                setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Android 12+: a self-update the OS allows needs no extra confirmation.
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    setPackageSource(PackageInstaller.PACKAGE_SOURCE_OTHER)
                }
            }
            val sessionId = installer.createSession(params)
            val session = try {
                installer.openSession(sessionId)
            } catch (e: Exception) {
                runCatching { installer.abandonSession(sessionId) }
                return Result.Failed(e.message ?: "설치 세션을 열지 못했어요")
            }
            try {
                session.openWrite(APK_NAME_IN_SESSION, 0L, apkFile.length()).use { out ->
                    apkFile.inputStream().use { input -> input.copyTo(out, COPY_CHUNK) }
                    out.flush()
                    session.fsync(out)
                }
                val statusIntent = Intent(context, UpdateInstallReceiver::class.java).apply {
                    action = UpdateInstallReceiver.ACTION_INSTALL_STATUS
                    putExtra(PackageInstaller.EXTRA_SESSION_ID, sessionId)
                    if (sessionIdExtra != null) putExtra(UpdateInstallReceiver.EXTRA_VERSION, sessionIdExtra)
                }
                // Android 12+ requires an explicit mutability flag; MUTABLE lets the OS fill in
                // EXTRA_INTENT for STATUS_PENDING_USER_ACTION. On 8–11 it is mutable by default.
                var flags = PendingIntent.FLAG_UPDATE_CURRENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags = flags or PendingIntent.FLAG_MUTABLE
                val pending = PendingIntent.getBroadcast(context, sessionId, statusIntent, flags)
                session.commit(pending.intentSender)
                Result.Started
            } catch (e: Exception) {
                runCatching { session.abandon() }
                runCatching { installer.abandonSession(sessionId) }
                Result.Failed(e.message ?: "설치를 시작하지 못했어요")
            } finally {
                runCatching { session.close() }
            }
        } catch (e: Exception) {
            Result.Failed(e.message ?: "설치를 시작하지 못했어요")
        }
    }

    companion object {
        private const val APK_NAME_IN_SESSION = "base.apk"
        private const val COPY_CHUNK = 64 * 1024

        /** Whether this Android lets BusEta ask the package installer to install an APK. */
        fun canInstall(context: Context): Boolean = try {
            context.packageManager.canRequestPackageInstalls()
        } catch (e: Exception) {
            false
        }
    }
}

/** Where [UpdateInstallReceiver] reports the OS's install decision while a dialog is open. */
object UpdateInstallStatus {
    interface Listener {
        fun onInstallStatus(status: Int, message: String?)
    }

    @Volatile
    var listener: Listener? = null

    private val main = Handler(Looper.getMainLooper())

    fun dispatch(status: Int, message: String?) {
        val l = listener ?: return
        main.post { listener?.onInstallStatus(status, message) }
    }
}

/**
 * Receives the result of an update install session committed by [UpdateInstaller]. Declared
 * `exported="false"`: only the OS reaches it, through the PendingIntent the session was
 * committed with.
 */
class UpdateInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = confirmIntent(intent)
                val started = confirm != null && runCatching {
                    context.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                if (started) {
                    UpdateInstallStatus.dispatch(status, message)
                } else {
                    Toast.makeText(context, "업데이트 확인 화면을 열지 못했어요", Toast.LENGTH_LONG).show()
                    UpdateDownload.clearCache(context)
                    UpdateInstallStatus.dispatch(PackageInstaller.STATUS_FAILURE, null)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, "업데이트를 설치했어요", Toast.LENGTH_SHORT).show()
                UpdateInstallStatus.dispatch(status, message)
            }
            else -> {
                UpdateDownload.clearCache(context)
                Toast.makeText(context, "업데이트 설치에 실패했어요", Toast.LENGTH_LONG).show()
                UpdateInstallStatus.dispatch(status, message)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun confirmIntent(intent: Intent): Intent? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
    } catch (e: Exception) {
        null
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "com.happybrown.busarrival.action.UPDATE_INSTALL_STATUS"
        const val EXTRA_VERSION = "version"
    }
}
