package com.hsbg.tracker.data

import android.content.Context
import com.hsbg.tracker.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.time.Instant

// ---------------------------------------------------------------- 필터

enum class MetaPeriod(val key: String, val label: String) {
    LAST_PATCH("last-patch", "이번 패치"), PAST_THREE("past-three", "최근 3일"), PAST_SEVEN("past-seven", "최근 7일");

    companion object { fun of(k: String) = entries.firstOrNull { it.key == k } ?: LAST_PATCH }
}

/** Firestone MMR 구간. 100 = 전체, 50 = 상위 50% ... (조사 문서 §6) */
val MMR_OPTIONS = listOf(100 to "전체", 50 to "상위 50%", 25 to "상위 25%", 10 to "상위 10%", 1 to "상위 1%")

fun mmrLabel(p: Int) = MMR_OPTIONS.firstOrNull { it.first == p }?.second ?: "상위 $p%"

// ---------------------------------------------------------------- Firestone 원본 (필요한 필드만)

@Serializable data class FsMmr(val percentile: Int = 100, val mmr: Int = 0)
@Serializable data class FsPlace(val rank: Int = 0, val percentage: Double = 0.0, val totalMatches: Int = 0)
@Serializable data class FsTurnWin(val turn: Int = 0, val winrate: Double = 0.0)
@Serializable data class FsWarband(val turn: Int = 0, val averageStats: Double = 0.0)
@Serializable data class FsTribe(
    val tribe: Int = 0, val dataPoints: Int = 0, val averagePosition: Double = 0.0,
    val impactAveragePosition: Double = 0.0, val impactStdError: Double = 0.0,
)

@Serializable data class FsHero(
    val heroCardId: String = "",
    val dataPoints: Int = 0,
    val totalOffered: Int = 0,
    val totalPicked: Int = 0,
    val averagePosition: Double = 0.0,
    val standardDeviationOfTheMean: Double = 0.0,
    val placementDistribution: List<FsPlace> = emptyList(),
    val combatWinrate: List<FsTurnWin> = emptyList(),
    val warbandStats: List<FsWarband> = emptyList(),
    val tribeStats: List<FsTribe> = emptyList(),
)

@Serializable data class FsHeroFile(
    val lastUpdateDate: String = "",
    val dataPoints: Int = 0,
    val mmrPercentiles: List<FsMmr> = emptyList(),
    val heroStats: List<FsHero> = emptyList(),
)

@Serializable data class FsRankCount(val rank: Int = 0, val totalMatches: Int = 0)
@Serializable data class FsMmrPlacement(val mmr: Int = 100, val dataPoints: Int = 0, val placement: Double = 0.0)
@Serializable data class FsDistAtMmr(val mmr: Int = 100, val dataPoints: Int = 0, val placementDistribution: List<FsRankCount> = emptyList())
@Serializable data class FsCompHero(val heroCardId: String = "", val dataPoints: Int = 0, val averagePlacement: Double = 0.0)
@Serializable data class FsComp(
    val archetype: String = "",
    val dataPoints: Int = 0,
    val averagePlacement: Double = 0.0,
    val averagePlacementAtMmr: List<FsMmrPlacement> = emptyList(),
    val placementDistribution: List<FsRankCount> = emptyList(),
    val placementDistributionAtMmr: List<FsDistAtMmr> = emptyList(),
    val heroStats: List<FsCompHero> = emptyList(),
)
@Serializable data class FsCompFile(val lastUpdateDate: String = "", val dataPoints: Int = 0, val compStats: List<FsComp> = emptyList())

@Serializable data class FsStratCard(val cardId: String = "", val name: String = "", val status: String = "")
@Serializable data class FsTip(val author: String = "", val tip: String = "", val whenToCommit: String = "")
@Serializable data class FsStrategy(
    val compId: String = "",
    val name: String = "",
    val powerLevel: String = "",
    val difficulty: String = "",
    val cards: List<FsStratCard> = emptyList(),
    val tips: List<FsTip> = emptyList(),
)

@Serializable data class FsCardStat(
    val cardId: String = "", val totalPlayed: Int = 0,
    val averagePlacement: Double = 0.0, val averagePlacementOther: Double = 0.0,
)
@Serializable data class FsCardFile(val lastUpdateDate: String = "", val dataPoints: Int = 0, val cardStats: List<FsCardStat> = emptyList())

// ---------------------------------------------------------------- 화면용

data class TribeImpact(val tribeId: Int, val name: String, val impact: Double, val avg: Double, val games: Int)

data class HeroMetaRow(
    val cardId: String,
    val card: Card?,
    val name: String,
    val games: Int,
    val avg: Double,
    val stdErr: Double,
    val pickRate: Double?,
    /** 1~8등 비율 (합 100) */
    val dist: List<Double>,
    val tier: String,
    val delta: Double,
    val combat: List<Pair<Int, Double>>,
    val warband: List<Pair<Int, Double>>,
    val tribes: List<TribeImpact>,
) {
    val top4: Double get() = dist.take(4).sum()
    val first: Double get() = dist.firstOrNull() ?: 0.0
    val lowSample: Boolean get() = games < MetaRepository.MIN_GAMES
}

data class HeroMeta(
    val mmr: Int,
    val period: MetaPeriod,
    val updatedAt: Instant?,
    val totalGames: Int,
    val mmrFloor: Int?,
    val mean: Double,
    val rows: List<HeroMetaRow>,
)

data class CompMetaRow(
    val id: String,
    val name: String,
    val tribeKey: String,
    val power: String?,
    val difficulty: String?,
    val games: Int,
    val avg: Double,
    val firstRate: Double,
    val top4Rate: Double,
    val core: List<Card>,
    val addon: List<Card>,
    val cycle: List<Card>,
    val timewarp: List<Card>,
    val tips: List<FsTip>,
    val heroes: List<Pair<Card?, FsCompHero>>,
)

data class CompMeta(val mmr: Int, val updatedAt: Instant?, val totalGames: Int, val rows: List<CompMetaRow>)

data class CardStat(val played: Int, val avg: Double, val avgOther: Double) {
    val impact: Double get() = avg - avgOther
}

// ---------------------------------------------------------------- 저장소

/**
 * Firestone 공개 통계(static.zerotoheroes.com)를 기기에서 직접 받는다. 개인·비상업 용도.
 * 원본 Cache-Control 이 8시간이라 디스크 캐시를 6시간 유지한다.
 *
 * 주의: 트래커 사용자 표본이라 평균 등수의 판수 가중 평균이 4.5 가 아니라 약 3.9 다(조사 문서 §6).
 * 그래서 등급은 절대값이 아니라 '같은 표본 평균 대비' 로 매긴다.
 */
class MetaRepository private constructor(private val context: Context) {
    private val dir get() = File(context.filesDir, "meta")
    private val lock = Mutex()
    private val heroCache = HashMap<String, HeroMeta>()
    private var compCache: Pair<Int, CompMeta>? = null
    private val cardCache = HashMap<Int, Map<String, CardStat>>()

    private suspend fun cachedText(name: String, url: String, force: Boolean): String = withContext(Dispatchers.IO) {
        val f = File(dir, name)
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < TTL_MS
        if (fresh && !force) return@withContext f.readText()
        try {
            String(Http.get(url), Charsets.UTF_8).also { f.writeAtomic(it) }
        } catch (e: Exception) {
            if (f.exists()) f.readText() else throw e
        }
    }

    fun cacheTime(name: String): Long = File(dir, name).takeIf { it.exists() }?.lastModified() ?: 0

    suspend fun heroes(mmr: Int, period: MetaPeriod, force: Boolean = false): HeroMeta = lock.withLock {
        val key = "$mmr-${period.key}"
        if (!force) heroCache[key]?.let { return it }
        val text = cachedText("heroes-$key.json", "$BASE/hero-stats-v3/mmr-$mmr/${period.key}/overview-from-hourly.gz.json", force)
        val file = withContext(Dispatchers.Default) { AppJson.decodeFromString(FsHeroFile.serializer(), text) }
        val cards = CardRepository.get(context).load()
        buildHeroMeta(file, mmr, period, cards).also { heroCache[key] = it }
    }

    suspend fun comps(mmr: Int, force: Boolean = false): CompMeta = lock.withLock {
        if (!force) compCache?.takeIf { it.first == mmr }?.let { return it.second }
        val stats = AppJson.decodeFromString(
            FsCompFile.serializer(), cachedText("comps.json", "$BASE/comp-stats/last-patch/overview-v3.gz.json", force),
        )
        val strategies = runCatching {
            AppJson.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(FsStrategy.serializer()),
                cachedText("strategies.json", STRATEGIES, force),
            )
        }.getOrDefault(emptyList())
        val cards = CardRepository.get(context).load()
        buildCompMeta(stats, strategies, mmr, cards).also { compCache = mmr to it }
    }

    /** 카드를 플레이했을 때의 평균 등수. 1.6 MB(gzip 220 KB)라 도감 상세를 처음 열 때만 받는다. */
    suspend fun cardStats(mmr: Int = 100, force: Boolean = false): Map<String, CardStat> = lock.withLock {
        if (!force) cardCache[mmr]?.let { return it }
        val text = cachedText("cards-$mmr.json", "$BASE/card-stats/mmr-$mmr/last-patch/overview-from-hourly.gz.json", force)
        val f = withContext(Dispatchers.Default) { AppJson.decodeFromString(FsCardFile.serializer(), text) }
        f.cardStats.associate { it.cardId to CardStat(it.totalPlayed, it.averagePlacement, it.averagePlacementOther) }
            .also { cardCache[mmr] = it }
    }

    companion object {
        const val BASE = "https://static.zerotoheroes.com/api/bgs"
        const val STRATEGIES = "https://static.zerotoheroes.com/hearthstone/data/battlegrounds-strategies/bgs-comps-strategies.gz.json"
        const val TTL_MS = 6 * 3600 * 1000L
        const val MIN_GAMES = 300

        @Volatile private var instance: MetaRepository? = null
        fun get(context: Context): MetaRepository =
            instance ?: synchronized(this) { instance ?: MetaRepository(context.applicationContext).also { instance = it } }

        /** 같은 표본 평균 대비 등급. 평균보다 0.45 이상 낮으면(좋으면) S. */
        fun tierOf(delta: Double): String = when {
            delta <= -0.45 -> "S"
            delta <= -0.20 -> "A"
            delta <= 0.10 -> "B"
            delta <= 0.35 -> "C"
            else -> "D"
        }

        fun buildHeroMeta(file: FsHeroFile, mmr: Int, period: MetaPeriod, cards: CardIndex?): HeroMeta {
            val enough = file.heroStats.filter { it.dataPoints >= MIN_GAMES }.ifEmpty { file.heroStats }
            val total = enough.sumOf { it.dataPoints }.coerceAtLeast(1)
            val mean = enough.sumOf { it.averagePosition * it.dataPoints } / total
            val rows = file.heroStats.filter { it.dataPoints > 0 }.map { h ->
                val card = cards?.findByCardId(h.heroCardId)
                val dist = (1..8).map { r -> h.placementDistribution.firstOrNull { it.rank == r }?.percentage ?: 0.0 }
                val delta = h.averagePosition - mean
                HeroMetaRow(
                    cardId = h.heroCardId,
                    card = card,
                    name = card?.name ?: h.heroCardId,
                    games = h.dataPoints,
                    avg = h.averagePosition,
                    stdErr = h.standardDeviationOfTheMean,
                    pickRate = if (h.totalOffered > 0) h.totalPicked.toDouble() / h.totalOffered else null,
                    dist = dist,
                    tier = tierOf(delta),
                    delta = delta,
                    combat = h.combatWinrate.map { it.turn to it.winrate },
                    warband = h.warbandStats.map { it.turn to it.averageStats },
                    tribes = h.tribeStats.map {
                        TribeImpact(it.tribe, cards?.tribeName(it.tribe) ?: "종족 ${it.tribe}", it.impactAveragePosition, it.averagePosition, it.dataPoints)
                    }.sortedBy { it.impact },
                )
            }.sortedBy { it.avg }
            return HeroMeta(
                mmr = mmr,
                period = period,
                updatedAt = runCatching { Instant.parse(file.lastUpdateDate) }.getOrNull(),
                totalGames = file.dataPoints,
                mmrFloor = file.mmrPercentiles.firstOrNull { it.percentile == mmr }?.mmr?.takeIf { mmr != 100 },
                mean = mean,
                rows = rows,
            )
        }

        private val TRIBE_KO = mapOf(
            "beast" to "야수", "demon" to "악마", "dragon" to "용족", "elemental" to "정령", "mech" to "기계",
            "murloc" to "멀록", "naga" to "나가", "pirate" to "해적", "quilboar" to "가시멧돼지", "undead" to "언데드",
            "aberration" to "돌연변이", "neutral" to "중립",
        )
        private val TERM_KO = listOf(
            "End Of Turn" to "턴 종료", "Deathrattle" to "죽음의 메아리", "Divine Shield" to "천상의 보호막",
            "Battlecry" to "전투의 함성", "Self Damage" to "자해", "Spell Power" to "주문 공격력", "Spell" to "주문",
            "Bonus Keyword" to "추가 키워드", "Shop Buff" to "상점 강화", "Boost Shop" to "상점 강화",
            "Discover" to "발견", "Bounty" to "현상금", "Attack" to "공격력", "Handbuff" to "손 강화",
            "Apm" to "APM", "Divine" to "천상의", "Shield" to "보호막", "Choose One" to "선택",
            "Eternal Knight" to "영원의 기사", "Gem Spam" to "혈석", "Overflow" to "넘치기", "Reborn" to "환생",
            "Taunt" to "도발", "Venomous" to "맹독",
        )

        fun compName(id: String, strategyName: String?): Pair<String, String> {
            val tribeKey = id.substringBefore('_')
            val tribe = TRIBE_KO[tribeKey]
            val rest = (strategyName?.takeIf { it.isNotBlank() && !it.startsWith("#") }
                ?: id.substringAfter('_').replace('_', ' ').split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } })
                .replace('_', ' ')
                .let { if (tribe != null) it.replaceFirst(Regex("^${Regex.escape(tribeKey)}\\s*", RegexOption.IGNORE_CASE), "") else it }
            var ko = rest
            TERM_KO.forEach { (en, k) -> ko = ko.replace(en, k, ignoreCase = true) }
            return (if (tribe != null) "$tribe · $ko" else ko) to tribeKey
        }

        fun buildCompMeta(file: FsCompFile, strategies: List<FsStrategy>, mmr: Int, cards: CardIndex?): CompMeta {
            val strat = strategies.filter { it.compId.isNotBlank() }.associateBy { it.compId }
            fun cardsOf(s: FsStrategy?, status: String) =
                s?.cards.orEmpty().filter { it.status == status }.mapNotNull { cards?.findByCardId(it.cardId) }
            val rows = file.compStats.map { c ->
                val s = strat[c.archetype]
                val dist = c.placementDistributionAtMmr.firstOrNull { it.mmr == mmr }?.placementDistribution ?: c.placementDistribution
                val n = dist.sumOf { it.totalMatches }.coerceAtLeast(1)
                val at = c.averagePlacementAtMmr.firstOrNull { it.mmr == mmr }
                val (name, tribeKey) = compName(c.archetype, s?.name)
                CompMetaRow(
                    id = c.archetype,
                    name = name,
                    tribeKey = tribeKey,
                    power = s?.powerLevel?.takeIf { it.isNotBlank() && !it.startsWith("#") },
                    difficulty = s?.difficulty?.takeIf { it.isNotBlank() && !it.startsWith("#") }?.let {
                        when (it.lowercase()) { "easy" -> "쉬움"; "medium" -> "보통"; "hard" -> "어려움"; else -> it }
                    },
                    games = at?.dataPoints ?: c.dataPoints,
                    avg = at?.placement ?: c.averagePlacement,
                    firstRate = (dist.firstOrNull { it.rank == 1 }?.totalMatches ?: 0).toDouble() / n,
                    top4Rate = dist.filter { it.rank <= 4 }.sumOf { it.totalMatches }.toDouble() / n,
                    core = cardsOf(s, "CORE"),
                    addon = cardsOf(s, "ADDON"),
                    cycle = cardsOf(s, "CYCLE"),
                    timewarp = cardsOf(s, "TIMEWARP"),
                    tips = s?.tips.orEmpty(),
                    heroes = c.heroStats.filter { it.dataPoints >= 30 }.sortedBy { it.averagePlacement }.take(8)
                        .map { cards?.findByCardId(it.heroCardId) to it },
                )
            }.let { list ->
                // 표본 보정 평균 (분석가 페르소나): (n×평균 + 50×전체평균)/(n+50). 2판짜리 2.00등이 1위에 오르지 않는다.
                val n = list.sumOf { it.games }.coerceAtLeast(1)
                val mean = list.sumOf { it.avg * it.games } / n
                list.sortedWith(compareBy<CompMetaRow> { it.games < MIN_GAMES }.thenBy { (it.games * it.avg + 50 * mean) / (it.games + 50) })
            }
            return CompMeta(mmr, runCatching { Instant.parse(file.lastUpdateDate) }.getOrNull(), file.dataPoints, rows)
        }
    }
}
