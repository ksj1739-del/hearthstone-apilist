package com.hsbg.tracker

import com.hsbg.tracker.data.CardIndex
import com.hsbg.tracker.data.CardRepository
import com.hsbg.tracker.data.MatchEntry
import com.hsbg.tracker.data.PcFile
import com.hsbg.tracker.data.PcGame
import com.hsbg.tracker.data.PcLobby
import com.hsbg.tracker.data.PcMinion
import com.hsbg.tracker.data.PcSync
import com.hsbg.tracker.data.TrackedPlayer
import com.hsbg.tracker.data.AppJson
import com.hsbg.tracker.ui.match.findMinion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** PC 로그 판과 리더보드 점수 변화(auto)를 한 줄로 합치는 규칙. 실제 로그 모양을 본떴다(이름은 가명). */
class PcSyncTest {
    private val cards: CardIndex by lazy { CardIndex(CardRepository.parse(File("src/main/assets/cards.json").readText()), true) }
    private val me = TrackedPlayer(id = "me1", name = "TestUser", tag = "1234", board = "AP-solo", isMe = true)

    private fun game(id: String, end: Long, hero: String = "TB_BaconShop_HERO_56", place: Int = 1, player: String = "TestUser#1234") =
        PcGame(
            id = id, start = end - 1500, end = end, complete = true, mode = "solo", player = player, hero = hero,
            placement = place, rounds = 26, tavernTier = 6, tribes = listOf("DRAGON", "PIRATE"),
            board = listOf(PcMinion("BG37_304_G", 2118, 2885, true)),
            lobby = listOf(PcLobby(hero, place, player, true)),
        )

    @Test fun newGameAdded() {
        val r = PcSync.merge(emptyList(), listOf(game("g1", 10_000)), listOf(me), cards)
        assertEquals(1, r.added)
        val e = r.entries.single()
        assertEquals("me1", e.playerId)
        assertEquals(1, e.placement)
        assertEquals(cards.findByCardId("TB_BaconShop_HERO_56")!!.id, e.heroId)
        assertEquals("g1", e.pcId)
    }

    @Test fun attachesToAutoScoreEntry() {
        // 판이 끝나고 20분 뒤 리더보드 확인에서 +185 가 잡힌 auto 기록이 있었다 -> 한 줄로 합친다
        val auto = MatchEntry(id = 1, playerId = "me1", board = "AP-solo", time = 10_000 + 1200, before = 10100, after = 10285, auto = true)
        val r = PcSync.merge(listOf(auto), listOf(game("g1", 10_000)), listOf(me), cards)
        assertEquals(1, r.attached)
        val e = r.entries.single()
        assertEquals(185, e.delta)
        assertEquals("g1", e.pcId)
        assertEquals(1, e.placement)
    }

    @Test fun doesNotAttachFarAway() {
        val auto = MatchEntry(id = 1, playerId = "me1", board = "AP-solo", time = 10_000 + 3 * 3600, before = 1, after = 2, auto = true)
        val r = PcSync.merge(listOf(auto), listOf(game("g1", 10_000)), listOf(me), cards)
        assertEquals(1, r.added)
        assertEquals(2, r.entries.size)
    }

    @Test fun idempotentAndKeepsUserEdits() {
        val first = PcSync.merge(emptyList(), listOf(game("g1", 10_000)), listOf(me), cards).entries
        val edited = first.map { it.copy(placement = 2) } // 사용자가 고침
        val again = PcSync.merge(edited, listOf(game("g1", 10_000)), listOf(me), cards)
        assertEquals(0, again.added)
        assertEquals(2, again.entries.single().placement)
    }

    @Test fun otherAccountSkippedOnlyWhenSomeoneRegistered() {
        val other = game("g2", 20_000, player = "SomeoneElse#999")
        assertEquals(1, PcSync.merge(emptyList(), listOf(other), listOf(me), cards).skipped)
        val noReg = PcSync.merge(emptyList(), listOf(other), emptyList(), cards)
        assertEquals("pc:SomeoneElse", noReg.entries.single().playerId)
        // 나중에 등록하면 그 사람에게 옮겨진다
        val later = TrackedPlayer(id = "me2", name = "SomeoneElse", board = "AP-solo", isMe = true)
        val moved = PcSync.merge(noReg.entries, listOf(other), listOf(later), cards)
        assertEquals("me2", moved.entries.single().playerId)
    }

    @Test fun incompleteIgnored() {
        val r = PcSync.merge(emptyList(), listOf(game("g1", 10_000).copy(complete = false)), listOf(me), cards)
        assertEquals(0, r.added)
    }

    @Test fun parsesAgentJson() {
        val json = """{"version":1,"updatedAt":1,"players":["TestUser#1234"],"games":[{"id":"x","start":1,"end":2,
            "complete":true,"mode":"solo","player":"TestUser#1234","hero":"BG20_HERO_202_SKIN_B4","placement":4,"rounds":24,
            "tavernTier":6,"tribes":["PIRATE"],"board":[{"cardId":"BG26_ICC_901","atk":43,"health":51,"golden":false}],
            "trinkets":[],"lobby":[{"hero":"BG23_HERO_303","place":1,"name":"Akill","me":false,"tier":6}],"source":"Hearthstone_x"}]}"""
        val f = AppJson.decodeFromString(PcFile.serializer(), json)
        val g = f.games.single()
        assertNotNull("스킨 영웅도 도감 영웅으로 이어진다", cards.findByCardId(g.hero))
        assertNotNull(cards.findMinion(g.board.single().cardId))
    }

    @Test fun indexMatchIgnoresCaseAndMissingTag() {
        // 실제 실패 원인: 앱에 Darkthorn#31181 로 등록 -> DarkThorn-31181.json 을 못 찾아 404
        val idx = PcSync.Index(players = listOf(PcSync.IndexEntry("DarkThorn#31181", "DarkThorn-31181.json")))
        fun p(name: String, tag: String?) = TrackedPlayer(name = name, tag = tag, isMe = true)
        assertEquals("DarkThorn-31181.json", PcSync.findInIndex(idx, p("Darkthorn", "31181"))?.file)
        assertEquals("DarkThorn-31181.json", PcSync.findInIndex(idx, p("darkthorn", null))?.file)
        assertEquals("DarkThorn-31181.json", PcSync.findInIndex(idx, p("DarkThorn", "#31181"))?.file)
        assertNull(PcSync.findInIndex(idx, p("DarkThorn", "99999")))
        assertNull(PcSync.findInIndex(idx, p("Other", null)))
    }

    @Test fun slugMatchesAgent() {
        // pc_agent/hs_bg_agent.py slug() 와 같아야 GitHub 피드 파일을 찾는다
        assertEquals("DarkThorn-31181", PcSync.slug("DarkThorn#31181"))
    }

    @Test fun hdtRatingsCarriedIntoEntries() {
        val g = game("g1", 10_000).copy(ratingBefore = 737, ratingAfter = 1037)
        val e = PcSync.merge(emptyList(), listOf(g), listOf(me), cards).entries.single()
        assertEquals(300, e.delta)
        // HDT 만 있는 옛 판: 영웅 없음, 입력 권유 대상 아님
        val old = PcGame(id = "hdt-123", start = 100, end = 200, player = "TestUser#1234", hero = "", ratingBefore = 7000, ratingAfter = 6950)
        val o = PcSync.merge(emptyList(), listOf(old), listOf(me), cards).entries.single()
        assertEquals(-50, o.delta)
        assertEquals(false, o.askInput)
    }

    @Test fun seasonResetSplitsMmr() {
        // 12/2 시즌 초기화: 7115 -> 283
        val s = listOf(1L to 7073, 2L to 7115, 3L to 283, 4L to 325, 5L to 737)
        assertEquals(listOf(3L to 283, 4L to 325, 5L to 737), com.hsbg.tracker.ui.home.currentSeason(s))
        assertEquals(s, com.hsbg.tracker.ui.home.currentSeason(s.take(2)) + s.drop(2).let { emptyList<Pair<Long, Int>>() } + s.drop(2))
    }

    @Test fun goldenMinionLookup() {
        // 보드의 황금 하수인 id 는 _G 가 붙는다
        assertNotNull(cards.findMinion("BG26_ICC_901"))
        assertNull(cards.findByCardId("NOT_A_CARD"))
    }
}
