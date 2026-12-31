package com.happybrown.busarrival

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 재부팅·앱 업데이트 뒤에도 지오펜스가 살아 있게 다시 등록한다 (v0.9.0).
 * Play 서비스 지오펜스는 재부팅이나 앱 업데이트 때 지워질 수 있어서, 켜져 있는 설정을 다시 올린다.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val finished = AtomicBoolean(false)
        val handler = Handler(Looper.getMainLooper())
        val timeout = Runnable { finishOnce(pending, finished) }
        // Play 서비스 응답이 늦어도 브로드캐스트 제한 시간 안에 정리한다
        handler.postDelayed(timeout, 8_000L)
        try {
            // 재부팅·앱 업데이트 뒤에는 Play 서비스 지오펜스가 지워졌을 수 있으므로 서명이 같아도 강제 재등록한다
            GeofenceManager.sync(context.applicationContext, force = true) {
                handler.removeCallbacks(timeout)
                finishOnce(pending, finished)
            }
        } catch (e: Exception) {
            handler.removeCallbacks(timeout)
            finishOnce(pending, finished)
        }
    }

    private fun finishOnce(pending: BroadcastReceiver.PendingResult, finished: AtomicBoolean) {
        if (finished.compareAndSet(false, true)) {
            try { pending.finish() } catch (e: Exception) { }
        }
    }
}
