package com.hsbg.tracker.data

import android.content.Context
import com.hsbg.tracker.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 설정. 값이 바뀔 때마다 [version] 이 올라가 화면이 다시 그려진다. */
class AppPrefs private constructor(context: Context) {
    private val sp = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun bump() { _version.value++ }

    /** 점수 확인 주기(분). 0 이면 끔. WorkManager 최소 15분. */
    var watchIntervalMin: Int
        get() = sp.getInt("watchIntervalMin", 30)
        set(v) { sp.edit().putInt("watchIntervalMin", v).apply(); bump() }

    /** 폰에서 하스스톤을 할 때 판 종료 직후 확인 (포그라운드 서비스). */
    var liveWatch: Boolean
        get() = sp.getBoolean("liveWatch", false)
        set(v) { sp.edit().putBoolean("liveWatch", v).apply(); bump() }

    var notifyScore: Boolean
        get() = sp.getBoolean("notifyScore", true)
        set(v) { sp.edit().putBoolean("notifyScore", v).apply(); bump() }

    /** 즐겨찾기한 사람 점수가 바뀌어도 알림. */
    var notifyFavorites: Boolean
        get() = sp.getBoolean("notifyFavorites", false)
        set(v) { sp.edit().putBoolean("notifyFavorites", v).apply(); bump() }

    /** 모바일 데이터에서도 리더보드 전체(최대 약 3 MB)를 받을지. */
    var fullScanOnMetered: Boolean
        get() = sp.getBoolean("fullScanOnMetered", false)
        set(v) { sp.edit().putBoolean("fullScanOnMetered", v).apply(); bump() }

    var feedUrl: String
        // 예전 버전(기본값 "")에서 빈 값이 저장돼 있어도 기본 GitHub 피드를 쓴다
        get() = sp.getString("feedUrl", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.DEFAULT_FEED_URL
        set(v) { sp.edit().putString("feedUrl", v.trim()).apply(); bump() }

    var lastBoard: String
        get() = sp.getString("lastBoard", Board.DEFAULT.id) ?: Board.DEFAULT.id
        set(v) { sp.edit().putString("lastBoard", v).apply(); bump() }

    var metaMmr: Int
        get() = sp.getInt("metaMmr", 100)
        set(v) { sp.edit().putInt("metaMmr", v).apply(); bump() }

    var metaPeriod: String
        get() = sp.getString("metaPeriod", MetaPeriod.LAST_PATCH.key) ?: MetaPeriod.LAST_PATCH.key
        set(v) { sp.edit().putString("metaPeriod", v).apply(); bump() }

    var lastCardRefresh: Long
        get() = sp.getLong("lastCardRefresh", 0)
        set(v) { sp.edit().putLong("lastCardRefresh", v).apply(); bump() }

    var lastCheckAt: Long
        get() = sp.getLong("lastCheckAt", 0)
        set(v) { sp.edit().putLong("lastCheckAt", v).apply(); bump() }

    var lastCheckMessage: String
        get() = sp.getString("lastCheckMessage", "") ?: ""
        set(v) { sp.edit().putString("lastCheckMessage", v).apply(); bump() }

    /** PC 에이전트 주소 (예: http://192.168.0.10:8765). 비어 있으면 PC 연동 안 함. */
    var pcUrl: String
        get() = sp.getString("pcUrl", "") ?: ""
        set(v) { sp.edit().putString("pcUrl", v.trim().trimEnd('/')).apply(); bump() }

    var lastPcSync: Long
        get() = sp.getLong("lastPcSync", 0)
        set(v) { sp.edit().putLong("lastPcSync", v).apply(); bump() }

    var lastPcMessage: String
        get() = sp.getString("lastPcMessage", "") ?: ""
        set(v) { sp.edit().putString("lastPcMessage", v).apply(); bump() }

    /** PC 로그에서 본 배틀태그들 (쉼표로). 설정에서 등록을 권할 때 쓴다. */
    var pcPlayers: String
        get() = sp.getString("pcPlayers", "") ?: ""
        set(v) { sp.edit().putString("pcPlayers", v).apply(); bump() }

    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) { sp.edit().putBoolean("onboarded", v).apply(); bump() }

    companion object {
        @Volatile private var instance: AppPrefs? = null
        fun get(context: Context): AppPrefs =
            instance ?: synchronized(this) { instance ?: AppPrefs(context.applicationContext).also { instance = it } }
    }
}
