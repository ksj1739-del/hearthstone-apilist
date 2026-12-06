package com.hsbg.tracker.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.util.UUID
import kotlin.math.abs

// ---------------------------------------------------------------- 모델

/**
 * 추적하는 사람. 나(isMe) 또는 즐겨찾기.
 *
 * 리더보드에는 `#1234` 가 없어 이름만으로 찾는다. 같은 이름이 여럿이면(AP 시즌19: 82개 이름이 2~3명)
 * 마지막으로 본 점수와 가장 가까운 줄을 같은 사람으로 본다.
 */
@Serializable
data class TrackedPlayer(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** 표시용 `#1234`. 매칭에는 쓸 수 없다. */
    val tag: String? = null,
    val board: String = Board.DEFAULT.id,
    val isMe: Boolean = false,
    val seasonId: Int = 0,
    val season: String? = null,
    val rank: Int? = null,
    val rating: Int? = null,
    val seasonHigh: Int? = null,
    val onBoard: Boolean = false,
    val checkedAt: Long = 0,
    val changedAt: Long = 0,
    val addedAt: Long = nowSec(),
) {
    val boardKey: Board get() = Board.parse(board) ?: Board.DEFAULT
    val display: String get() = name + (tag?.let { if (it.startsWith("#")) it else "#$it" } ?: "")
}

/** 점수 이력 한 점. t = 유닉스 초. */
@Serializable
data class Sample(val t: Long, val rank: Int, val rating: Int, val season: Int = 0)

// ---------------------------------------------------------------- 저장소

class TrackStore private constructor(private val context: Context) {
    private val file get() = File(context.filesDir, "tracked.json")
    private val histDir get() = File(context.filesDir, "history")
    private val lock = Mutex()
    private val ser = ListSerializer(TrackedPlayer.serializer())
    private val sampleSer = ListSerializer(Sample.serializer())

    private val _players = MutableStateFlow(load())
    val players: StateFlow<List<TrackedPlayer>> = _players.asStateFlow()

    /** 이력이 바뀌면 올라간다. 그래프가 다시 그려지도록. */
    private val _historyVersion = MutableStateFlow(0)
    val historyVersion: StateFlow<Int> = _historyVersion.asStateFlow()

    private fun load(): List<TrackedPlayer> =
        runCatching { if (file.exists()) AppJson.decodeFromString(ser, file.readText()) else emptyList() }.getOrDefault(emptyList())

    fun me(board: Board? = null): TrackedPlayer? =
        _players.value.firstOrNull { it.isMe && (board == null || it.board == board.id) }

    fun meAll(): List<TrackedPlayer> = _players.value.filter { it.isMe }
    fun favorites(): List<TrackedPlayer> = _players.value.filter { !it.isMe }
    fun byId(id: String) = _players.value.firstOrNull { it.id == id }

    fun find(board: Board, name: String) =
        _players.value.firstOrNull { it.board == board.id && it.name.equals(name, ignoreCase = true) }

    suspend fun upsert(p: TrackedPlayer) = mutate { list ->
        val i = list.indexOfFirst { it.id == p.id }
        if (i >= 0) list.toMutableList().also { it[i] = p } else list + p
    }

    suspend fun remove(id: String) {
        mutate { list -> list.filterNot { it.id == id } }
        withContext(Dispatchers.IO) { File(histDir, "$id.json").delete() }
        _historyVersion.value++
    }

    private suspend fun mutate(f: (List<TrackedPlayer>) -> List<TrackedPlayer>) = lock.withLock {
        val next = f(_players.value)
        withContext(Dispatchers.IO) { file.writeAtomic(AppJson.encodeToString(ser, next)) }
        _players.value = next
    }

    // ---- 이력

    suspend fun history(id: String): List<Sample> = withContext(Dispatchers.IO) {
        val f = File(histDir, "$id.json")
        runCatching { if (f.exists()) AppJson.decodeFromString(sampleSer, f.readText()) else emptyList() }.getOrDefault(emptyList())
    }

    /** 점수가 직전과 다를 때만 추가한다. */
    suspend fun appendHistory(id: String, s: Sample): Boolean = lock.withLock {
        val cur = history(id)
        val last = cur.lastOrNull()
        if (last != null && last.rating == s.rating && last.season == s.season) return@withLock false
        withContext(Dispatchers.IO) { File(histDir, "$id.json").writeAtomic(AppJson.encodeToString(sampleSer, cur + s)) }
        _historyVersion.value++
        true
    }

    companion object {
        @Volatile private var instance: TrackStore? = null
        fun get(context: Context): TrackStore =
            instance ?: synchronized(this) { instance ?: TrackStore(context.applicationContext).also { instance = it } }
    }
}

// ---------------------------------------------------------------- 위치 찾기

sealed interface LocateResult {
    data class Found(val row: LbRow, val seasonId: Int, val season: String?, val totalSize: Int, val pagesFetched: Int) : LocateResult
    data class NotFound(val seasonId: Int, val season: String?, val cutoff: Int?, val totalSize: Int) : LocateResult
}

/** 한 번의 확인 동안 같은 페이지를 두 번 받지 않도록 묶어 둔다 (나와 즐겨찾기가 같은 페이지에 있을 수 있다). */
class PageCache {
    private val map = HashMap<String, LbPage>()
    var fetched = 0
        private set

    suspend fun get(board: Board, page: Int): LbPage =
        map.getOrPut("${board.id}|$page") { fetched++; LeaderboardApi.fetchPage(board, page) }
}

object Locator {
    const val WINDOW = 4

    fun pageOf(rank: Int) = (rank - 1) / LeaderboardApi.PAGE_SIZE + 1

    /** 직전 순위 페이지부터 위아래로 넓혀 가며 찾는다: p, p-1, p+1, p-2, p+2 ... */
    fun searchOrder(start: Int, totalPages: Int, window: Int = WINDOW): List<Int> {
        val out = mutableListOf<Int>()
        for (d in 0..window) {
            if (d == 0) { if (start in 1..totalPages) out += start; continue }
            if (start - d >= 1) out += start - d
            if (start + d <= totalPages) out += start + d
        }
        return out
    }

    /** 이름이 같은 줄 중 직전 점수와 가장 가까운 줄. 직전 점수를 모르면 가장 위 줄. */
    fun pick(candidates: List<LbRow>, lastRating: Int?): LbRow? =
        if (lastRating == null) candidates.minByOrNull { it.rank }
        else candidates.minByOrNull { abs(it.rating - lastRating) }

    /**
     * [allowFullScan] 이 false 면 최대 9페이지(약 150 KB)만 본다. 못 찾으면 전체(최대 약 3 MB)를 받는다.
     * 시즌이 바뀌었으면(첫 페이지 seasonId 가 다름) 순위가 의미 없으니 전체를 받는다.
     */
    suspend fun locate(
        context: Context,
        board: Board,
        name: String,
        lastRank: Int?,
        lastRating: Int?,
        lastSeason: Int,
        cache: PageCache,
        allowFullScan: Boolean,
    ): LocateResult {
        val start = lastRank?.let { pageOf(it) } ?: 1
        val first = runCatching { cache.get(board, start) }.getOrElse { cache.get(board, 1) }
        val seasonChanged = lastSeason != 0 && first.seasonId != lastSeason
        if (!seasonChanged && lastRank != null) {
            for (p in searchOrder(start, first.totalPages)) {
                val page = cache.get(board, p)
                if (page.seasonId != first.seasonId) continue
                pick(page.rows.filter { it.name.equals(name, ignoreCase = true) }, lastRating)?.let {
                    return LocateResult.Found(it, page.seasonId, page.seasonName ?: first.seasonName, page.totalSize, cache.fetched)
                }
            }
        } else if (first.totalPages == 1 || start == 1) {
            pick(first.rows.filter { it.name.equals(name, ignoreCase = true) }, if (seasonChanged) null else lastRating)?.let {
                return LocateResult.Found(it, first.seasonId, first.seasonName, first.totalSize, cache.fetched)
            }
        }
        val repo = LeaderboardRepository.get(context)
        val cached = repo.cached(board)
        val snap = if (allowFullScan || first.totalPages <= 12) {
            repo.refresh(board, preferFeed = true).getOrNull()
        } else cached?.takeIf { it.seasonId == first.seasonId && nowSec() - it.fetchedAt < 3 * 3600 }
        if (snap != null && snap.seasonId == first.seasonId) {
            pick(snap.exact(name), if (seasonChanged) null else lastRating)?.let {
                return LocateResult.Found(it, snap.seasonId, snap.season, snap.totalSize, cache.fetched)
            }
            return LocateResult.NotFound(snap.seasonId, snap.season, snap.cutoff, snap.totalSize)
        }
        val cutoff = runCatching { cache.get(board, first.totalPages).rows.lastOrNull()?.rating }.getOrNull()
        return LocateResult.NotFound(first.seasonId, first.seasonName, cutoff, first.totalSize)
    }
}
