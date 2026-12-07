package com.hsbg.tracker.data

import android.content.Context
import com.hsbg.tracker.net.Http
import kotlin.math.abs

data class PcMergeResult(val entries: List<MatchEntry>, val added: Int, val attached: Int, val updated: Int, val skipped: Int)

/**
 * PC 에이전트(pc_agent/hs_bg_agent.py)가 하스스톤 로그에서 만든 판 기록을 받아 내 판 기록에 합친다.
 *
 * 같은 판이 두 길로 들어올 수 있다: 리더보드 점수 변화(auto, 점수만 있음)와 PC 로그(영웅·등수·보드, 점수 없음).
 * 시간이 가까우면 한 줄로 합친다. PC 판이 끝난 뒤 5분 전 ~ 90분 후에 생긴 영웅 없는 auto 기록이 짝이다.
 */
object PcSync {
    const val PAIR_BEFORE_SEC = 5 * 60L
    const val PAIR_AFTER_SEC = 90 * 60L

    fun nameOf(battleTag: String?) = battleTag?.substringBefore('#')?.trim().orEmpty()

    /** DarkThorn#31181 -> DarkThorn-31181 (pc_agent/hs_bg_agent.py slug 와 같다) */
    fun slug(battleTag: String) = battleTag.replace("#", "-").replace("/", "_").trim()

    @kotlinx.serialization.Serializable
    data class IndexEntry(val battletag: String, val file: String)

    @kotlinx.serialization.Serializable
    data class Index(val version: Int = 1, val players: List<IndexEntry> = emptyList())

    /**
     * 등록한 사람의 피드 파일 찾기. raw.githubusercontent 는 대소문자를 구분해서(Darkthorn ≠ DarkThorn)
     * 목록(index.json)에서 이름을 대소문자 무시로 맞춘다. #숫자가 있으면 그것까지 맞아야 하고, 없으면 이름만.
     */
    fun findInIndex(index: Index, p: TrackedPlayer): IndexEntry? {
        val name = p.name.trim()
        val tag = p.tag?.trim()?.removePrefix("#")?.takeIf { it.isNotEmpty() }
        return index.players.firstOrNull { e ->
            val en = nameOf(e.battletag)
            val et = e.battletag.substringAfter('#', "")
            en.equals(name, ignoreCase = true) && (tag == null || et == tag)
        }
    }

    /** 이 PC 판이 누구의 기록인지. 등록한 '나'가 없으면 모두 받는다. 있는데 이름이 다르면(같은 PC 의 다른 계정) 버린다. */
    fun ownerOf(g: PcGame, me: List<TrackedPlayer>): String? {
        if (me.isEmpty()) return "pc:" + nameOf(g.player)
        val same = me.filter { it.name.equals(nameOf(g.player), ignoreCase = true) }
        if (same.isEmpty()) return null
        val mode = if (g.mode == "duo") Mode.DUO else Mode.SOLO
        return (same.firstOrNull { it.boardKey.mode == mode } ?: same.first()).id
    }

    fun merge(existing: List<MatchEntry>, games: List<PcGame>, me: List<TrackedPlayer>, cards: CardIndex?): PcMergeResult {
        // 등록 전에 받아 둔 PC 판(주인 'pc:이름')을 나중에 등록한 나에게 옮긴다.
        var updated = 0
        val list = existing.map { e ->
            val pcName = e.playerId.takeIf { it.startsWith("pc:") }?.removePrefix("pc:")
            val owner = pcName?.let { n -> e.pc?.let { ownerOf(it, me) } ?: me.firstOrNull { it.name.equals(n, ignoreCase = true) }?.id }
            if (owner != null && !owner.startsWith("pc:")) {
                updated++
                e.copy(playerId = owner, board = me.first { it.id == owner }.board)
            } else e
        }.toMutableList()
        var added = 0; var attached = 0; var skipped = 0
        val boardOf = me.associate { it.id to it.board }
        for (g in games.sortedBy { it.start }) {
            if (!g.complete) { skipped++; continue }
            val owner = ownerOf(g, me) ?: run { skipped++; null } ?: continue
            val t = g.end ?: g.start
            val heroId = cards?.findByCardId(g.hero)?.id
            val i = list.indexOfFirst { it.pcId == g.id }
            if (i >= 0) {
                val e = list[i]
                val next = e.copy(
                    pc = g, heroId = e.heroId ?: heroId, placement = e.placement ?: g.placement,
                    before = e.before ?: g.ratingBefore, after = e.after ?: g.ratingAfter,
                )
                if (next != e) { list[i] = next; updated++ }
                continue
            }
            val pair = list.withIndex()
                .filter { (_, e) ->
                    e.pcId == null && e.playerId == owner && e.heroId == null && e.auto &&
                        e.time >= t - PAIR_BEFORE_SEC && e.time <= t + PAIR_AFTER_SEC
                }
                .minByOrNull { (_, e) -> abs(e.time - t) }
            if (pair != null) {
                val e = pair.value
                list[pair.index] = e.copy(
                    pcId = g.id, pc = g, heroId = heroId, placement = g.placement, time = t,
                    before = e.before ?: g.ratingBefore, after = e.after ?: g.ratingAfter,
                )
                attached++
                continue
            }
            list += MatchEntry(
                id = t * 1000 + (abs(g.id.hashCode()) % 1000),
                playerId = owner,
                board = boardOf[owner] ?: if (g.mode == "duo") "AP-duo" else "AP-solo",
                time = t,
                heroId = heroId,
                placement = g.placement,
                pcId = g.id,
                pc = g,
                before = g.ratingBefore,
                after = g.ratingAfter,
            )
            added++
        }
        return PcMergeResult(list.sortedByDescending { it.time }, added, attached, updated, skipped)
    }

    /**
     * 판 기록을 두 곳에서 받는다.
     * 1) GitHub 피드 `players/<이름-숫자>.json` : 등록한 배틀태그(#숫자 포함)만 있으면 어디서든 받는다
     *    (PC 에이전트가 올린다. 상대 이름은 빠져 있다)
     * 2) 같은 와이파이의 PC 에이전트 `/matches.json` : 상대 이름까지 있고 가장 빠르다
     * 둘 다 안 되면 조용히 실패한다.
     */
    suspend fun sync(context: Context): Result<String> = runCatching {
        val prefs = AppPrefs.get(context)
        val me = TrackStore.get(context).meAll()
        val all = LinkedHashMap<String, PcGame>()
        val sources = mutableListOf<String>()
        val errors = mutableListOf<String>()

        val feed = prefs.feedUrl.trim().let { if (it.isEmpty() || it.endsWith("/")) it else "$it/" }
        if (feed.isNotEmpty() && me.isNotEmpty()) {
            val index = runCatching {
                AppJson.decodeFromString(Index.serializer(), Http.get(feed + "players/index.json", retries = 1, timeoutMs = 10_000).toString(Charsets.UTF_8))
            }.getOrNull()
            for (p in me.distinctBy { it.display.lowercase() }) {
                val entry = index?.let { findInIndex(it, p) }
                val file = entry?.file ?: if (!p.tag.isNullOrBlank()) slug(p.display) + ".json" else null
                if (file == null) {
                    errors += "GitHub 기록에 '${p.display}' 가 없어요 (올라온 배틀태그: ${index?.players?.joinToString { it.battletag } ?: "목록 못 받음"})"
                    continue
                }
                val url = feed + "players/" + android.net.Uri.encode(file.removeSuffix(".json")) + ".json"
                runCatching {
                    AppJson.decodeFromString(PcFile.serializer(), Http.get(url, retries = 1, timeoutMs = 15_000).toString(Charsets.UTF_8))
                }.onSuccess { f ->
                    val owner = entry?.battletag ?: p.display
                    f.games.forEach { g -> all[g.id] = if (g.player == null) g.copy(player = owner) else g }
                    sources += "GitHub"
                }.onFailure { errors += "GitHub(${p.display}): ${it.message}" }
            }
        }
        if (prefs.pcUrl.isNotBlank()) {
            val base = prefs.pcUrl
            val url = (if (base.startsWith("http")) base else "http://$base") + "/matches.json"
            runCatching {
                AppJson.decodeFromString(PcFile.serializer(), Http.get(url, retries = 0, timeoutMs = 5_000).toString(Charsets.UTF_8))
            }.onSuccess { f ->
                prefs.pcPlayers = f.players.joinToString(",")
                f.games.forEach { g -> all[g.id] = g } // PC 쪽에 상대 이름까지 있어 덮어쓴다
                sources += "PC"
            }.onFailure { errors += "PC: ${it.message}" }
        }
        if (sources.isEmpty()) {
            error(errors.firstOrNull() ?: "등록한 배틀태그에 #숫자가 없고 PC 연동 주소도 없어요")
        }
        val store = MatchStore.get(context)
        val cards = CardRepository.get(context).load()
        val r = merge(store.entries.value, all.values.toList(), me, cards)
        if (r.added + r.attached + r.updated > 0) store.replaceAll(r.entries)
        val msg = "${sources.distinct().joinToString("·")} ${all.size}판 · 새로 ${r.added + r.attached}판" +
            if (r.skipped > 0) " · 다른 계정 ${r.skipped}판 제외" else ""
        prefs.lastPcSync = nowSec()
        prefs.lastPcMessage = msg
        msg
    }.onFailure {
        AppPrefs.get(context).lastPcMessage = "연결 실패: ${it.message ?: it.javaClass.simpleName}"
    }

    /** 판 기록을 받을 곳이 하나라도 있는지 */
    fun enabled(context: Context): Boolean {
        val prefs = AppPrefs.get(context)
        return prefs.pcUrl.isNotBlank() || (prefs.feedUrl.isNotBlank() && TrackStore.get(context).meAll().isNotEmpty())
    }
}
