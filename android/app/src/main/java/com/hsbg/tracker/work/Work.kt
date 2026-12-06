package com.hsbg.tracker.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hsbg.tracker.MainActivity
import com.hsbg.tracker.R
import com.hsbg.tracker.data.AppPrefs
import com.hsbg.tracker.data.CardRepository
import com.hsbg.tracker.data.ScoreChange
import com.hsbg.tracker.data.ScoreChecker
import com.hsbg.tracker.data.TrackStore
import com.hsbg.tracker.data.signed
import java.util.concurrent.TimeUnit

/** 주기적으로 추적 중인 사람들의 점수를 확인한다. PC 에서 하스스톤을 해도 이걸로 판이 기록된다. */
class ScoreWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val noPlayers = TrackStore.get(applicationContext).players.value.isEmpty()
        if (noPlayers && !com.hsbg.tracker.data.PcSync.enabled(applicationContext)) return Result.success()
        val s = ScoreChecker.check(applicationContext, onlyMe = inputData.getBoolean(KEY_ONLY_ME, false))
        return if (s.errors.isNotEmpty() && s.changes.isEmpty() && runAttemptCount < 2) Result.retry() else Result.success()
    }

    companion object {
        const val KEY_ONLY_ME = "onlyMe"
        private const val NAME = "score-watch"

        fun schedule(context: Context) {
            val wm = WorkManager.getInstance(context)
            val minutes = AppPrefs.get(context).watchIntervalMin
            if (minutes <= 0) { wm.cancelUniqueWork(NAME); return }
            val req = PeriodicWorkRequestBuilder<ScoreWatchWorker>(minutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(NAME)
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        /** 실시간 감지가 판 종료를 봤을 때 등. 나만 확인한다. */
        fun runNow(context: Context, onlyMe: Boolean = true, delaySec: Long = 0) {
            val req = OneTimeWorkRequestBuilder<ScoreWatchWorker>()
                .setInitialDelay(delaySec, TimeUnit.SECONDS)
                .setInputData(androidx.work.workDataOf(KEY_ONLY_ME to onlyMe))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$NAME-now", ExistingWorkPolicy.REPLACE, req)
        }
    }
}

/** 도감을 일주일에 한 번 공식 사이트에서 다시 받는다 (요청 약 15회, 보통 300 KB). */
class CardSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val r = CardRepository.get(applicationContext).refresh()
        if (r.isSuccess) AppPrefs.get(applicationContext).lastCardRefresh = System.currentTimeMillis()
        return if (r.isSuccess || runAttemptCount >= 2) Result.success() else Result.retry()
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<CardSyncWorker>(7, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("card-sync", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

object Notifier {
    const val CH_SCORE = "score"
    const val CH_LIVE = "live"
    const val EXTRA_MATCH_ID = "matchId"
    const val EXTRA_PLAYER_ID = "playerId"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_SCORE, "점수 변화", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "전장 점수가 바뀌면 알려 줘요. 눌러서 영웅·등수를 기록할 수 있어요."
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_LIVE, "실시간 감지", NotificationManager.IMPORTANCE_MIN).apply {
                description = "폰에서 하스스톤을 할 때 판 종료를 감지하는 동안 표시돼요."
                setShowBadge(false)
            },
        )
    }

    fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun openAppIntent(context: Context, matchId: Long? = null, playerId: String? = null, requestCode: Int = 0): PendingIntent {
        val i = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            matchId?.let { putExtra(EXTRA_MATCH_ID, it) }
            playerId?.let { putExtra(EXTRA_PLAYER_ID, it) }
        }
        return PendingIntent.getActivity(context, requestCode, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun scoreChanged(context: Context, c: ScoreChange) {
        if (!canNotify(context)) return
        val delta = c.after - (c.before ?: c.after)
        val who = if (c.player.isMe) "전장 점수" else c.player.name
        val title = "$who ${signed(delta)}"
        val body = "%,d점 · %s %,d위".format(c.after, c.player.boardKey.label, c.rank) +
            if (c.match != null) " — 눌러서 영웅·등수 기록" else ""
        val n = NotificationCompat.Builder(context, CH_SCORE)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context, c.match?.id, c.player.id, c.player.id.hashCode()))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(c.player.id.hashCode(), n) }
    }
}
