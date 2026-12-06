package com.hsbg.tracker

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.hsbg.tracker.data.CardRepository
import com.hsbg.tracker.ingame.LiveWatchService
import com.hsbg.tracker.work.CardSyncWorker
import com.hsbg.tracker.work.Notifier
import com.hsbg.tracker.work.ScoreWatchWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BgApp : Application(), ImageLoaderFactory {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        // 도감은 동봉본(없으면 캐시)으로 바로 뜬다. 첫 화면이 비지 않도록 먼저 올린다.
        appScope.launch {
            CardRepository.get(this@BgApp).load()
            // PC 연동이 켜져 있으면 앱을 열 때 방금 판들을 받는다.
            if (com.hsbg.tracker.data.AppPrefs.get(this@BgApp).pcUrl.isNotBlank()) {
                com.hsbg.tracker.data.PcSync.sync(this@BgApp)
            }
        }
        ScoreWatchWorker.schedule(this)
        CardSyncWorker.schedule(this)
        LiveWatchService.sync(this)
    }

    /** 카드 이미지는 CloudFront 에서 오고 거의 바뀌지 않는다. 디스크 캐시를 넉넉히. */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(200L * 1024 * 1024).build() }
            .respectCacheHeaders(false)
            .crossfade(true)
            .build()
}
