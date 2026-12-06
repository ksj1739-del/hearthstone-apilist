package com.hsbg.tracker.ingame

import android.Manifest
import android.app.AppOpsManager
import android.app.Notification
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.hsbg.tracker.R
import com.hsbg.tracker.data.AppPrefs
import com.hsbg.tracker.data.ScoreChecker
import com.hsbg.tracker.data.TrackStore
import com.hsbg.tracker.work.Notifier
import com.hsbg.tracker.work.ScoreWatchWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 안드로이드 하스스톤 패키지. Play 스토어 id (실기기 확인 전 — 설정 화면에서 설치 여부를 보여 준다).
 */
const val HS_PACKAGE = "com.blizzard.wtcg.hearthstone"

fun isHearthstoneInstalled(context: Context): Boolean =
    runCatching { context.packageManager.getPackageInfo(HS_PACKAGE, 0); true }.getOrDefault(false)

/** '사용 기록 접근' 허용 여부 (FloaTFT GameDetector 와 같은 판정). */
fun hasUsageStatsPermission(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    } else {
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    }
    return if (mode == AppOpsManager.MODE_DEFAULT) {
        context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
    } else mode == AppOpsManager.MODE_ALLOWED
}

fun usageAccessSettingsIntent(): Intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/**
 * 하스스톤이 화면 앞에 있는지 UsageStats 이벤트로 본다(접근성·화면 캡처 없음).
 * FloaTFT 의 GameDetector 를 단순화했다: 재개된 액티비티 집합이 비면 백그라운드.
 */
class HsDetector(context: Context) {
    private val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
    private val resumed = mutableSetOf<String>()
    private var lastEnd = 0L
    var foreground: Boolean = false
        private set

    /** 상태가 바뀌었으면 true. */
    fun poll(): Boolean {
        val m = usage ?: return false
        val now = System.currentTimeMillis()
        val start = if (lastEnd == 0L) now - 2 * 3600_000L else (lastEnd - 10_000L).coerceAtLeast(now - 2 * 3600_000L)
        val events = runCatching { m.queryEvents(start, now) }.getOrNull() ?: return false
        val e = UsageEvents.Event()
        var saw = false
        while (events.hasNextEvent()) {
            if (!events.getNextEvent(e)) break
            if (e.packageName != HS_PACKAGE) continue
            saw = true
            val key = e.className.orEmpty()
            when (e.eventType) {
                1 -> resumed += key
                2, 23, 24 -> resumed -= key
            }
        }
        lastEnd = now
        if (!saw) return false
        val fg = resumed.isNotEmpty()
        val changed = fg != foreground
        foreground = fg
        return changed
    }
}

/**
 * 폰에서 하스스톤을 할 때만 쓰는 실시간 감지.
 * - 하스스톤이 뒤로 가면 20초 뒤 내 점수를 확인한다 (판이 끝나고 로비로 나간 경우 등)
 * - 앞에 있는 동안에도 6분마다 확인한다 (전장 한 판은 보통 10분 이상)
 */
class LiveWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!AppPrefs.get(this).liveWatch || !hasUsageStatsPermission(this)) { stopSelf(); return START_NOT_STICKY }
        ServiceCompat.startForeground(
            this, 42, notification("하스스톤 실행을 기다리는 중"),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    private suspend fun run() {
        val d = HsDetector(this)
        var lastCheck = 0L
        while (scope.isActive) {
            if (d.poll()) {
                update(if (d.foreground) "하스스톤 플레이 중 — 판이 끝나면 점수를 확인해요" else "하스스톤 실행을 기다리는 중")
                if (!d.foreground) {
                    delay(20_000)
                    check(); lastCheck = System.currentTimeMillis()
                }
            }
            if (d.foreground && System.currentTimeMillis() - lastCheck > 6 * 60_000L) {
                check(); lastCheck = System.currentTimeMillis()
            }
            delay(5_000)
        }
    }

    private suspend fun check() {
        if (TrackStore.get(this).meAll().isEmpty()) return
        runCatching { ScoreChecker.check(this, onlyMe = true) }
    }

    private fun notification(text: String): Notification =
        NotificationCompat.Builder(this, Notifier.CH_LIVE)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle("전장 실시간 감지")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(Notifier.openAppIntent(this))
            .build()

    private fun update(text: String) {
        if (Notifier.canNotify(this)) runCatching {
            androidx.core.app.NotificationManagerCompat.from(this).notify(42, notification(text))
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun sync(context: Context) {
            val i = Intent(context, LiveWatchService::class.java)
            if (AppPrefs.get(context).liveWatch && hasUsageStatsPermission(context)) {
                runCatching { ContextCompat.startForegroundService(context, i) }
            } else {
                context.stopService(i)
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ScoreWatchWorker.schedule(context)
        LiveWatchService.sync(context)
    }
}
