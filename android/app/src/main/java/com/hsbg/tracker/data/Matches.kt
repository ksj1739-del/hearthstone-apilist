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

/**
 * 내 판 기록. 점수 변화가 감지되면 자동으로 생기고(auto), 영웅·등수는 사용자가 한 번 눌러 채운다.
 * 리더보드 밖 사용자는 점수까지 직접 넣는다. 기기 밖으로 나가지 않는다.
 *
 * 확인 주기 사이에 여러 판을 했으면 한 줄로 합쳐진다 — [games] 를 사용자가 고칠 수 있다.
 */
@Serializable
data class MatchEntry(
    val id: Long = System.currentTimeMillis(),
    val playerId: String,
    val board: String,
    /** 유닉스 초 */
    val time: Long = nowSec(),
    val before: Int? = null,
    val after: Int? = null,
    val heroId: Int? = null,
    val placement: Int? = null,
    val auto: Boolean = false,
    val games: Int = 1,
    val note: String? = null,
    val season: Int = 0,
    /** PC 에이전트가 하스스톤 로그에서 읽은 판 (없으면 점수 변화나 직접 입력으로만 생긴 기록) */
    val pcId: String? = null,
    val pc: PcGame? = null,
) {
    val delta: Int? get() = if (before != null && after != null) after - before else null
    val needsInput: Boolean get() = heroId == null || placement == null
    /** 입력을 권할 판: 점수 변화나 직접 기록으로만 생긴 판 (PC/HDT 판은 기록이 끝난 것) */
    val askInput: Boolean get() = needsInput && pc == null
}

/** pc_agent/bg_log_parser.py 의 summary() 와 같은 모양. */
@Serializable
data class PcGame(
    val id: String,
    val start: Long = 0,
    val end: Long? = null,
    val complete: Boolean = true,
    val mode: String = "solo",
    val player: String? = null,
    val hero: String = "",
    val placement: Int? = null,
    val rounds: Int = 0,
    val tavernTier: Int? = null,
    /** HearthstoneJSON race 문자열 (DRAGON, MECHANICAL ...) */
    val tribes: List<String> = emptyList(),
    val board: List<PcMinion> = emptyList(),
    val trinkets: List<String> = emptyList(),
    val lobby: List<PcLobby> = emptyList(),
    /** HDT 가 메모리에서 읽은 전장 점수(MMR). 로그에는 없다. */
    val ratingBefore: Int? = null,
    val ratingAfter: Int? = null,
) {
    /** 로그 없이 HDT 기록(MMR·최근 등수)만 있는 옛 판 */
    val hdtOnly: Boolean get() = id.startsWith("hdt-")
}

@Serializable
data class PcMinion(val cardId: String, val atk: Int = 0, val health: Int = 0, val golden: Boolean = false)

@Serializable
data class PcLobby(val hero: String, val place: Int, val name: String? = null, val me: Boolean = false, val tier: Int? = null)

@Serializable
data class PcFile(val version: Int = 1, val updatedAt: Long = 0, val players: List<String> = emptyList(), val games: List<PcGame> = emptyList())

data class HeroRecord(val heroId: Int, val games: Int, val avgPlacement: Double, val top4Rate: Double, val wins: Int, val deltaSum: Int)

data class MyStats(
    val games: Int,
    val withPlacement: Int,
    val avgPlacement: Double?,
    val top4Rate: Double?,
    val winRate: Double?,
    val deltaSum: Int,
    val byHero: List<HeroRecord>,
)

class MatchStore private constructor(private val context: Context) {
    private val file get() = File(context.filesDir, "matches.json")
    private val ser = ListSerializer(MatchEntry.serializer())
    private val lock = Mutex()
    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<MatchEntry>> = _entries.asStateFlow()

    private fun load(): List<MatchEntry> =
        runCatching { if (file.exists()) AppJson.decodeFromString(ser, file.readText()) else emptyList() }
            .getOrDefault(emptyList()).sortedByDescending { it.time }

    fun byId(id: Long) = _entries.value.firstOrNull { it.id == id }

    suspend fun add(e: MatchEntry) = mutate { it + e }
    suspend fun update(e: MatchEntry) = mutate { list -> list.map { if (it.id == e.id) e else it } }
    suspend fun delete(id: Long) = mutate { list -> list.filterNot { it.id == id } }
    suspend fun replaceAll(list: List<MatchEntry>) = mutate { list }

    private suspend fun mutate(f: (List<MatchEntry>) -> List<MatchEntry>) = lock.withLock {
        val next = f(_entries.value).sortedByDescending { it.time }
        withContext(Dispatchers.IO) { file.writeAtomic(AppJson.encodeToString(ser, next)) }
        _entries.value = next
    }

    companion object {
        @Volatile private var instance: MatchStore? = null
        fun get(context: Context): MatchStore =
            instance ?: synchronized(this) { instance ?: MatchStore(context.applicationContext).also { instance = it } }

        fun stats(entries: List<MatchEntry>): MyStats {
            val placed = entries.filter { it.placement != null }
            val byHero = placed.filter { it.heroId != null }.groupBy { it.heroId!! }.map { (hero, list) ->
                HeroRecord(
                    heroId = hero,
                    games = list.size,
                    avgPlacement = list.map { it.placement!! }.average(),
                    top4Rate = list.count { it.placement!! <= 4 }.toDouble() / list.size,
                    wins = list.count { it.placement == 1 },
                    deltaSum = list.sumOf { it.delta ?: 0 },
                )
            }.sortedWith(compareByDescending<HeroRecord> { it.games }.thenBy { it.avgPlacement })
            return MyStats(
                games = entries.sumOf { it.games },
                withPlacement = placed.size,
                avgPlacement = placed.takeIf { it.isNotEmpty() }?.map { it.placement!! }?.average(),
                top4Rate = placed.takeIf { it.isNotEmpty() }?.let { l -> l.count { it.placement!! <= 4 }.toDouble() / l.size },
                winRate = placed.takeIf { it.isNotEmpty() }?.let { l -> l.count { it.placement == 1 }.toDouble() / l.size },
                deltaSum = entries.sumOf { it.delta ?: 0 },
                byHero = byHero,
            )
        }
    }
}
