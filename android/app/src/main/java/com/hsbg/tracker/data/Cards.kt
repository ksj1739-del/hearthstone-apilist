package com.hsbg.tracker.data

import android.content.Context
import com.hsbg.tracker.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.time.Instant

// ---------------------------------------------------------------- 모델 (collector/fetch_cards.py 와 같은 스키마)

/** 카드 종류. [key] 는 공식 사이트 bgCardType 값. */
enum class CardType(val key: String, val label: String) {
    HERO("hero", "영웅"), MINION("minion", "하수인"), QUEST("quest", "퀘스트"), REWARD("reward", "보상"),
    ANOMALY("anomaly", "변형물"), SPELL("spell", "주문"), TRINKET("trinket", "장신구"),
    TIMEWARP("timewarp", "시간왜곡"), DARK_GIFT("darkGift", "어둠의 선물");

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key }
    }
}

@Serializable
data class Tribe(val key: String, val name: String, val race: String = "")

@Serializable
data class SubCard(
    val id: Int,
    val name: String? = null,
    val text: String? = null,
    val cost: Int? = null,
    val attack: Int? = null,
    val health: Int? = null,
    val tier: Int? = null,
)

@Serializable
data class Card(
    val id: Int,
    val cardId: String? = null,
    val type: String,
    val name: String,
    val text: String = "",
    val tier: Int? = null,
    val tribes: List<Int> = emptyList(),
    val attack: Int? = null,
    val health: Int? = null,
    val armor: Int? = null,
    val cost: Int? = null,
    val image: String? = null,
    val imageGold: String? = null,
    val cropImage: String? = null,
    /** 1 = 1인, 2 = 듀오, 3 = 둘 다 */
    val modes: Int = 3,
    val inPool: Boolean? = null,
    val golden: SubCard? = null,
    val heroPower: SubCard? = null,
    val buddy: SubCard? = null,
) {
    val cardType: CardType? get() = CardType.of(type)
    val solos get() = modes and 1 != 0
    val duos get() = modes and 2 != 0
    /** 목록 썸네일. 영웅·하수인은 등급 틀이 들어간 전장 이미지, 나머지는 잘린 그림. */
    val thumb: String? get() = image ?: cropImage
    /**
     * 영웅 초상. 공식 잘린 그림은 일부가 거의 빈 파일이라(강화로봇 883바이트) HearthstoneJSON 원화(256px, 10~20 KB)를 쓴다.
     * 2026-12-06 영웅 125명 전원 200 확인. HSReplay 도 같은 출처를 쓴다.
     */
    val portrait: String? get() = cardId?.let { artUrl(it) } ?: cropImage ?: image

    companion object {
        fun artUrl(cardId: String) = "https://art.hearthstonejson.com/v1/256x/$cardId.jpg"
    }
}

@Serializable
data class CardsFile(
    val schemaVersion: Int = 1,
    val generatedAt: String = "",
    val generatedBy: String = "",
    val counts: Map<String, Int> = emptyMap(),
    val tribes: Map<String, Tribe> = emptyMap(),
    val cards: List<Card> = emptyList(),
)

/** 메모리 인덱스. 1,105장이라 DB 없이 맵 두 개면 충분하다. */
class CardIndex(val file: CardsFile, val fromBundle: Boolean) {
    val byId: Map<Int, Card> = file.cards.associateBy { it.id }
    val byCardId: Map<String, Card> = file.cards.mapNotNull { c -> c.cardId?.let { it to c } }.toMap()
    val heroes: List<Card> = file.cards.filter { it.type == CardType.HERO.key }.sortedBy { it.name }
    val tribeById: Map<Int, Tribe> = file.tribes.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }.toMap()

    fun tribeName(id: Int) = tribeById[id]?.name ?: "종족 $id"
    fun ofType(t: CardType) = file.cards.filter { it.type == t.key }
    val generatedAt: Instant? = runCatching { Instant.parse(file.generatedAt) }.getOrNull()

    /** Firestone 은 영웅 스킨 ID 를 쓸 때가 있다(예: TB_BaconShop_HERO_16_SKIN_A). 접미사를 떼고 다시 찾는다. */
    fun findByCardId(cid: String): Card? =
        byCardId[cid] ?: byCardId[cid.substringBefore("_SKIN_")] ?: byCardId[cid.replace(Regex("_SKIN_.*$"), "")]
}

sealed interface CardsState {
    data object Loading : CardsState
    data class Ready(val index: CardIndex) : CardsState
    data class Failed(val message: String) : CardsState
}

// ---------------------------------------------------------------- 저장소

/**
 * 도감. 첫 실행은 APK 에 동봉한 cards.json(수집기 결과)으로 바로 뜨고,
 * 이후 [CardRefresher] 가 공식 사이트에서 직접 갱신해 filesDir 에 저장한다.
 */
class CardRepository private constructor(private val context: Context) {
    private val file get() = File(context.filesDir, "cards.json")
    private val _state = MutableStateFlow<CardsState>(CardsState.Loading)
    val state: StateFlow<CardsState> = _state.asStateFlow()
    private val lock = Mutex()

    val index: CardIndex? get() = (state.value as? CardsState.Ready)?.index

    suspend fun load(): CardIndex? = lock.withLock {
        index?.let { return it }
        withContext(Dispatchers.IO) {
            val local = runCatching { if (file.exists()) parse(file.readText()) else null }.getOrNull()
            val bundled = runCatching {
                context.assets.open("cards.json").use { parse(it.readBytes().toString(Charsets.UTF_8)) }
            }.getOrNull()
            // 앱을 새 버전으로 바꿨는데 동봉본이 더 새로우면 동봉본을 쓴다.
            val pick = listOfNotNull(local?.let { it to false }, bundled?.let { it to true })
                .maxByOrNull { it.first.generatedAt }
            if (pick == null) {
                _state.value = CardsState.Failed("도감 데이터를 읽지 못했어요")
                null
            } else {
                CardIndex(pick.first, pick.second).also { _state.value = CardsState.Ready(it) }
            }
        }
    }

    /** 공식 사이트에서 다시 받는다. 성공하면 바로 화면에 반영된다. */
    suspend fun refresh(onProgress: (String) -> Unit = {}): Result<CardIndex> = runCatching {
        val prev = load()
        val fresh = CardRefresher.build(prev?.file, onProgress)
        withContext(Dispatchers.IO) { file.writeAtomic(AppJson.encodeToString(fresh)) }
        CardIndex(fresh, false).also { _state.value = CardsState.Ready(it) }
    }

    companion object {
        fun parse(text: String): CardsFile = AppJson.decodeFromString(CardsFile.serializer(), text)

        @Volatile private var instance: CardRepository? = null
        fun get(context: Context): CardRepository =
            instance ?: synchronized(this) { instance ?: CardRepository(context.applicationContext).also { instance = it } }
    }
}

// ---------------------------------------------------------------- 직접 갱신

/**
 * collector/fetch_cards.py 와 같은 규칙으로 도감을 만든다.
 *
 * 공식 프록시(요청 약 15회, gzip 약 300 KB)가 목록·이미지·본문의 기준이다. 문자열 카드 ID·영웅 능력·
 * 황금 버전은 이전 도감에서 dbfId 로 이어받고, 이어받을 수 없는 새 카드가 있을 때만
 * HearthstoneJSON(gzip 1.8 MB)을 받는다. 패치가 없으면 대부분 프록시만으로 끝난다.
 */
object CardRefresher {
    private const val PROXY = "https://hearthstone.blizzard.com/ko-kr/api/cards"
    private const val HSJSON = "https://api.hearthstonejson.com/v1/latest/koKR/cards.json"
    private val RACE_KO = mapOf(
        "BEAST" to ("beast" to "야수"), "DEMON" to ("demon" to "악마"), "DRAGON" to ("dragon" to "용족"),
        "ELEMENTAL" to ("elemental" to "정령"), "MECHANICAL" to ("mech" to "기계"), "MURLOC" to ("murloc" to "멀록"),
        "NAGA" to ("naga" to "나가"), "PIRATE" to ("pirate" to "해적"), "QUILBOAR" to ("quilboar" to "가시멧돼지"),
        "UNDEAD" to ("undead" to "언데드"), "ALL" to ("all" to "모두"), "ABERRATION" to ("aberration" to "돌연변이"),
    )

    private suspend fun fetchAll(params: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        var page = 1
        while (true) {
            val j = AppJson.parseToJsonElement(
                Http.getText("$PROXY?gameMode=battlegrounds&$params&pageSize=500&page=$page&locale=ko_KR"),
            ).jsonObject
            j["cards"]?.jsonArray?.forEach { out += it.jsonObject }
            val pages = j["pageCount"]?.jsonPrimitive?.intOrNull ?: 1
            if (page >= pages) return out
            page++
        }
    }

    private fun JsonObject.int(k: String) = this[k]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
    private fun JsonObject.str(k: String) = this[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
        ?.takeIf { it.isNotBlank() }
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun JsonObject.ints(k: String) = (this[k] as? JsonArray)?.mapNotNull { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
        ?: emptyList()

    fun clean(text: String?): String = text.orEmpty()
        .replace("[x]", "").replace("\n", " ")
        .replace(Regex("[$#](\\d+)"), "$1")
        .replace(Regex("\\s+"), " ").trim()

    suspend fun build(prev: CardsFile?, onProgress: (String) -> Unit): CardsFile {
        val byType = LinkedHashMap<Int, Pair<CardType, JsonObject>>()
        for (t in CardType.entries) {
            onProgress("${t.label} 받는 중")
            for (c in fetchAll("bgCardType=${t.key}")) {
                val id = c.int("id") ?: continue
                byType.putIfAbsent(id, t to c)
            }
        }
        onProgress("1인/듀오 구분 중")
        val modes = HashMap<Int, Int>()
        for ((bit, m) in listOf(1 to "solos", 2 to "duos")) {
            for (c in fetchAll("bgGameMode=$m")) c.int("id")?.let { modes[it] = (modes[it] ?: 0) or bit }
        }
        if (byType.size < 500) error("카드가 너무 적어요(${byType.size}장). 공식 사이트 응답이 바뀐 것 같아요")

        val old = prev?.cards?.associateBy { it.id } ?: emptyMap()
        var tribes = prev?.tribes ?: emptyMap()
        val needHs = byType.keys.any { old[it]?.cardId == null }
        var hs: Map<Int, JsonObject> = emptyMap()
        if (needHs) {
            onProgress("새 카드 정보 받는 중 (1.8 MB)")
            hs = AppJson.parseToJsonElement(Http.getText(HSJSON)).jsonArray
                .mapNotNull { e -> (e as? JsonObject)?.let { o -> o.int("dbfId")?.let { it to o } } }.toMap()
            tribes = buildTribes(byType, hs).ifEmpty { tribes }
        }
        val raceToId = tribes.entries.associate { (k, v) -> v.race to k.toInt() }

        fun hsSub(id: Int?, withStats: Boolean = false): SubCard? = id?.let { hs[it] }?.let { o ->
            SubCard(
                id = o.int("dbfId")!!, name = o.str("name"), text = clean(o.str("text")), cost = o.int("cost"),
                attack = if (withStats) o.int("attack") else null, health = if (withStats) o.int("health") else null,
                tier = o.int("techLevel"),
            )
        }

        val cards = byType.map { (id, pair) ->
            val (t, c) = pair
            val bg = c.obj("battlegrounds") ?: JsonObject(emptyMap())
            val o = old[id]
            val h = hs[id]
            val races = h?.let { (it["races"] as? JsonArray)?.map { r -> r.jsonPrimitive.content } ?: listOfNotNull(it.str("race")) }
            val tr = races?.mapNotNull { raceToId[it] }?.takeIf { it.isNotEmpty() }
                ?: o?.tribes?.takeIf { it.isNotEmpty() }
                ?: (listOfNotNull(c.int("minionTypeId")) + c.ints("multiTypeIds"))
            Card(
                id = id,
                cardId = h?.str("id") ?: o?.cardId,
                type = t.key,
                name = c.str("name") ?: h?.str("name") ?: o?.name ?: "#$id",
                text = c.str("text") ?: clean(h?.str("text")),
                tier = bg.int("tier"),
                tribes = tr,
                attack = c.int("attack"), health = c.int("health"), armor = c.int("armor"), cost = c.int("manaCost"),
                image = bg.str("image") ?: c.str("image"),
                imageGold = bg.str("imageGold") ?: c.str("imageGold"),
                cropImage = c.str("cropImage"),
                modes = modes[id]?.takeIf { it != 0 } ?: 3,
                inPool = if (t == CardType.MINION) (h?.get("isBattlegroundsPoolMinion")?.jsonPrimitive?.booleanOrNull ?: o?.inPool ?: true) else null,
                golden = if (t == CardType.MINION) hsSub(h?.int("battlegroundsPremiumDbfId") ?: bg.int("upgradeId"), true) ?: o?.golden else null,
                heroPower = if (t == CardType.HERO) hsSub(h?.int("heroPowerDbfId") ?: bg.int("heroPowerId")) ?: o?.heroPower else null,
                buddy = if (t == CardType.HERO) hsSub(h?.int("battlegroundsBuddyDbfId") ?: bg.int("companionId")) ?: o?.buddy else null,
            )
        }.sortedWith(compareBy({ it.cardType?.ordinal ?: 99 }, { it.tier ?: 0 }, { it.name }))

        return CardsFile(
            schemaVersion = 1,
            generatedAt = Instant.now().toString().substringBefore('.') + "Z",
            generatedBy = "app",
            counts = cards.groupingBy { it.type }.eachCount(),
            tribes = tribes,
            cards = cards,
        )
    }

    private fun buildTribes(byType: Map<Int, Pair<CardType, JsonObject>>, hs: Map<Int, JsonObject>): Map<String, Tribe> {
        val pairs = HashMap<Pair<Int, String>, Int>()
        for ((id, p) in byType) {
            val tid = p.second.int("minionTypeId") ?: continue
            val races = (hs[id]?.get("races") as? JsonArray)?.map { it.jsonPrimitive.content } ?: continue
            if (races.size == 1) pairs.merge(tid to races[0], 1, Int::plus)
        }
        val best = HashMap<Int, String>()
        pairs.entries.sortedByDescending { it.value }.forEach { (k, _) -> best.putIfAbsent(k.first, k.second) }
        return best.toSortedMap().map { (tid, race) ->
            val (key, ko) = RACE_KO[race] ?: (race.lowercase() to race.lowercase().replaceFirstChar { it.uppercase() })
            tid.toString() to Tribe(key, ko, race)
        }.toMap()
    }
}
