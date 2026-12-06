package com.hsbg.tracker.data

import android.content.Context
import com.hsbg.tracker.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException

// ---------------------------------------------------------------- 모델

/** 리더보드 지역. `region=KR` 은 AP 결과를 그대로 주므로(실측) 셋만 둔다. */
enum class Region(val label: String) { AP("아시아"), EU("유럽"), US("미주") }

enum class Mode(val lbId: String, val short: String, val label: String) {
    SOLO("battlegrounds", "solo", "1인"), DUO("battlegroundsduo", "duo", "듀오");
}

data class Board(val region: Region, val mode: Mode) {
    val id: String get() = "${region.name}-${mode.short}"
    val label: String get() = "${region.label} ${mode.label}"

    companion object {
        val DEFAULT = Board(Region.AP, Mode.SOLO)
        val ALL = Region.entries.flatMap { r -> Mode.entries.map { Board(r, it) } }
        fun parse(id: String): Board? = ALL.firstOrNull { it.id == id }
    }
}

data class LbRow(val rank: Int, val name: String, val rating: Int)

data class LbSnapshot(
    val board: Board,
    val seasonId: Int,
    /** 게임 표기 시즌 이름 (예: "15시즌"). API seasonId 와 다르다. */
    val season: String?,
    val fetchedAt: Long,
    val totalSize: Int,
    val rows: List<LbRow>,
    val source: String = "app",
    /** 이 리더보드의 시즌별 표기 이름 (seasonId -> "14시즌"). 지난 시즌 칩에 쓴다. */
    val seasonNames: Map<Int, String> = emptyMap(),
) {
    val cutoff: Int? get() = rows.lastOrNull()?.rating

    fun seasonLabel(id: Int): String = seasonNames[id] ?: if (id == seasonId) season ?: "현재 시즌" else "시즌 #$id"

    fun search(query: String, limit: Int = 200): List<LbRow> =
        if (query.isBlank()) rows else rows.asSequence().filter { Hangul.matches(it.name, query) }.take(limit).toList()

    fun exact(name: String): List<LbRow> = rows.filter { it.name.equals(name, ignoreCase = true) }

    fun toJson(): String = buildJsonObject {
        put("board", board.id)
        put("seasonId", seasonId)
        season?.let { put("season", it) }
        put("fetchedAt", fetchedAt)
        put("totalSize", totalSize)
        put("source", source)
        if (seasonNames.isNotEmpty()) put("seasonNames", buildJsonObject { seasonNames.forEach { (k, v) -> put(k.toString(), v) } })
        put("rows", buildJsonArray {
            rows.forEach { r ->
                add(buildJsonArray { add(JsonPrimitive(r.rank)); add(JsonPrimitive(r.name)); add(JsonPrimitive(r.rating)) })
            }
        })
    }.toString()

    companion object {
        /** 앱이 저장한 파일과 수집기 latest.json 둘 다 읽는다 (rows 형식이 같다). */
        fun fromJson(text: String, fallbackBoard: Board, source: String? = null): LbSnapshot {
            val o = AppJson.parseToJsonElement(text).jsonObject
            fun p(k: String) = (o[k] as? JsonPrimitive)
            val board = p("board")?.contentOrNull?.let { Board.parse(it) } ?: fallbackBoard
            val rows = o["rows"]!!.jsonArray.map { e ->
                val a = e.jsonArray
                LbRow(a[0].jsonPrimitive.intOrNull ?: 0, a[1].jsonPrimitive.contentOrNull.orEmpty(), a[2].jsonPrimitive.intOrNull ?: 0)
            }
            return LbSnapshot(
                board = board,
                seasonId = p("seasonId")?.intOrNull ?: 0,
                season = p("season")?.contentOrNull,
                fetchedAt = p("fetchedAt")?.longOrNull ?: 0,
                totalSize = p("totalSize")?.intOrNull ?: rows.size,
                rows = rows,
                source = source ?: p("source")?.contentOrNull ?: "feed",
                seasonNames = (o["seasonNames"] as? JsonObject)?.mapNotNull { (k, v) ->
                    k.toIntOrNull()?.let { id -> (v as? JsonPrimitive)?.contentOrNull?.let { id to it } }
                }?.toMap().orEmpty(),
            )
        }
    }
}

data class LbPage(
    val seasonId: Int,
    val page: Int,
    val totalPages: Int,
    val totalSize: Int,
    val rows: List<LbRow>,
    val seasonName: String?,
    val seasonNames: Map<Int, String> = emptyMap(),
)

class ScanException(message: String) : IOException(message)

// ---------------------------------------------------------------- 원격

/**
 * 공식 리더보드 (`hearthstone.blizzard.com/.../api/community/leaderboardsData`).
 * 비공개 엔드포인트다. 25행 고정, pageSize 무시, 범위를 넘으면 빈 배열 (조사 문서 §3).
 */
object LeaderboardApi {
    const val PAGE_SIZE = 25
    private const val BASE = "https://hearthstone.blizzard.com/en-us/api/community/leaderboardsData"

    fun url(board: Board, page: Int, seasonId: Int? = null) =
        "$BASE?region=${board.region.name}&leaderboardId=${board.mode.lbId}&page=$page" +
            (seasonId?.let { "&seasonId=$it" } ?: "")

    suspend fun fetchPage(board: Board, page: Int, seasonId: Int? = null): LbPage {
        val text = Http.getText(url(board, page, seasonId))
        return withContext(Dispatchers.Default) { parsePage(text, board, page) }
    }

    fun parsePage(text: String, board: Board, page: Int): LbPage {
        val o = AppJson.parseToJsonElement(text).jsonObject
        val sid = o["seasonId"]?.jsonPrimitive?.intOrNull ?: throw ScanException("seasonId 없음")
        val lb = o["leaderboard"]?.jsonObject ?: throw ScanException("leaderboard 없음")
        val pag = lb["pagination"]?.jsonObject
        val names = seasonNames(o, board)
        val rows = (lb["rows"] as? JsonArray).orEmpty().mapNotNull { e ->
            val r = e as? JsonObject ?: return@mapNotNull null
            LbRow(
                rank = r["rank"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null,
                name = (r["accountid"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                rating = r["rating"]?.jsonPrimitive?.intOrNull ?: 0,
            )
        }
        return LbPage(
            seasonId = sid,
            page = page,
            totalPages = pag?.get("totalPages")?.jsonPrimitive?.intOrNull ?: 1,
            totalSize = pag?.get("totalSize")?.jsonPrimitive?.intOrNull ?: rows.size,
            rows = rows,
            seasonName = names[sid],
            seasonNames = names,
        )
    }

    /** seasonMetaData 에 있는 이 리더보드의 모든 시즌 표기 이름 (ko_KR, 없으면 en_US). */
    fun seasonNames(o: JsonObject, board: Board): Map<Int, String> {
        val seasons = (o["seasonMetaData"] as? JsonObject)?.get(board.region.name)?.let { it as? JsonObject }
            ?.get(board.mode.lbId)?.let { it as? JsonObject }?.get("seasons") as? JsonArray ?: return emptyMap()
        val out = HashMap<Int, String>()
        for (s in seasons) {
            val so = s as? JsonObject ?: continue
            val id = so["season_id"]?.jsonPrimitive?.intOrNull ?: continue
            val dn = so["display_name"] as? JsonObject ?: continue
            (dn["ko_KR"] ?: dn["en_US"])?.jsonPrimitive?.contentOrNull?.let { out[id] = it }
        }
        return out
    }

    /**
     * 한 리더보드를 끝까지 받는다. 시즌 말 약 200페이지(gzip 3.3 MB, 1~2분).
     * 실측에서 본 두 가지 이상 응답을 막는다: 502(재시도), 중간에 totalPages 가 작게 오는 잘린 응답(1페이지 값 고정).
     */
    suspend fun scan(board: Board, seasonId: Int? = null, onProgress: (Int, Int) -> Unit = { _, _ -> }): LbSnapshot {
        val first = fetchPage(board, 1, seasonId)
        val rows = ArrayList<LbRow>(first.totalSize)
        rows += first.rows
        onProgress(1, first.totalPages)
        for (page in 2..first.totalPages) {
            var p: LbPage? = null
            for (attempt in 0 until 5) {
                val got = fetchPage(board, page, first.seasonId)
                if (got.seasonId == first.seasonId && got.totalPages == first.totalPages) { p = got; break }
                delay(2_000L * (attempt + 1))
            }
            rows += (p ?: throw ScanException("$page 페이지 응답이 계속 이상해요")).rows
            onProgress(page, first.totalPages)
            delay(150)
        }
        validate(rows, first.totalSize)
        return LbSnapshot(board, first.seasonId, first.seasonName, nowSec(), first.totalSize, rows, "app", first.seasonNames)
    }

    fun validate(rows: List<LbRow>, totalSize: Int) {
        if (rows.size != totalSize) throw ScanException("행 수 ${rows.size} ≠ 전체 $totalSize")
        for (i in 1 until rows.size) {
            if (rows[i].rating > rows[i - 1].rating) throw ScanException("점수 순서가 어긋남 (${rows[i].rank}위)")
        }
    }
}

// ---------------------------------------------------------------- 저장소

/**
 * 리더보드 스냅샷 캐시. 현재 시즌은 `lb/{board}-current.json`, 지난 시즌은 `lb/{board}-s{id}.json`.
 * 피드 주소가 있으면 수집기 latest.json 을 먼저 쓰고(2시간 이내일 때), 없으면 직접 전체를 받는다.
 */
class LeaderboardRepository private constructor(private val context: Context) {
    private val dir get() = File(context.filesDir, "lb")
    private val _snapshots = MutableStateFlow<Map<String, LbSnapshot>>(emptyMap())
    val snapshots: StateFlow<Map<String, LbSnapshot>> = _snapshots.asStateFlow()

    private fun key(board: Board, seasonId: Int?) = board.id + (seasonId?.let { "-s$it" } ?: "-current")
    private fun file(board: Board, seasonId: Int?) = File(dir, key(board, seasonId) + ".json")

    fun peek(board: Board, seasonId: Int? = null): LbSnapshot? = _snapshots.value[key(board, seasonId)]

    suspend fun cached(board: Board, seasonId: Int? = null): LbSnapshot? {
        peek(board, seasonId)?.let { return it }
        val f = file(board, seasonId)
        val snap = withContext(Dispatchers.IO) {
            runCatching { if (f.exists()) LbSnapshot.fromJson(f.readText(), board) else null }.getOrNull()
        } ?: return null
        _snapshots.update { it + (key(board, seasonId) to snap) }
        return snap
    }

    suspend fun refresh(
        board: Board,
        seasonId: Int? = null,
        preferFeed: Boolean = true,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<LbSnapshot> = runCatching {
        val fromFeed = if (preferFeed && seasonId == null) runCatching { FeedClient.get(context)?.latest(board) }.getOrNull() else null
        val snap = if (fromFeed != null && nowSec() - fromFeed.fetchedAt < 2 * 3600) fromFeed
        else LeaderboardApi.scan(board, seasonId, onProgress)
        save(snap, if (seasonId == null) null else snap.seasonId)
        snap
    }

    suspend fun save(snap: LbSnapshot, seasonId: Int?) {
        withContext(Dispatchers.IO) { file(snap.board, seasonId).writeAtomic(snap.toJson()) }
        _snapshots.update { it + (key(snap.board, seasonId) to snap) }
    }

    companion object {
        @Volatile private var instance: LeaderboardRepository? = null
        fun get(context: Context): LeaderboardRepository =
            instance ?: synchronized(this) { instance ?: LeaderboardRepository(context.applicationContext).also { instance = it } }
    }
}

// ---------------------------------------------------------------- 선택: 수집기 피드

/** collector 를 GitHub Actions 로 돌릴 때만 쓰인다. 주소가 비어 있으면 null. */
class FeedClient(private val base: String) {
    suspend fun latest(board: Board): LbSnapshot =
        LbSnapshot.fromJson(Http.getText("${base}lb/${board.id}/latest.json", retries = 1), board, "feed")

    /** 그 이름의 점수 이력. 같은 이름 여러 명이면 배열이 여러 개다. */
    suspend fun history(board: Board, seasonId: Int, name: String): List<List<Sample>> {
        val shard = sha1(name.lowercase()).take(2)
        val o = AppJson.parseToJsonElement(
            Http.getText("${base}lb/${board.id}/s$seasonId/players/$shard.json", retries = 1),
        ).jsonObject
        val series = o[name] as? JsonArray ?: return emptyList()
        return series.map { s ->
            s.jsonArray.map { p: JsonElement ->
                val a = p.jsonArray
                Sample(a[0].jsonPrimitive.longOrNull ?: 0, a[1].jsonPrimitive.intOrNull ?: 0, a[2].jsonPrimitive.intOrNull ?: 0, seasonId)
            }
        }
    }

    companion object {
        fun get(context: Context): FeedClient? {
            val url = AppPrefs.get(context).feedUrl.trim()
            if (url.isEmpty()) return null
            return FeedClient(if (url.endsWith("/")) url else "$url/")
        }

        fun sha1(s: String): String =
            java.security.MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
