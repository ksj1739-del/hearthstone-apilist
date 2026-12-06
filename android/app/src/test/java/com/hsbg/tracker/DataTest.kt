package com.hsbg.tracker

import com.hsbg.tracker.data.AppJson
import com.hsbg.tracker.data.Board
import com.hsbg.tracker.data.CardIndex
import com.hsbg.tracker.data.CardRefresher
import com.hsbg.tracker.data.CardRepository
import com.hsbg.tracker.data.CardType
import com.hsbg.tracker.data.FsCompFile
import com.hsbg.tracker.data.FsHeroFile
import com.hsbg.tracker.data.FsStrategy
import com.hsbg.tracker.data.Hangul
import com.hsbg.tracker.data.LbRow
import com.hsbg.tracker.data.LbSnapshot
import com.hsbg.tracker.data.LeaderboardApi
import com.hsbg.tracker.data.Locator
import com.hsbg.tracker.data.MatchEntry
import com.hsbg.tracker.data.MatchStore
import com.hsbg.tracker.data.MetaPeriod
import com.hsbg.tracker.data.MetaRepository
import com.hsbg.tracker.data.Mode
import com.hsbg.tracker.data.Region
import com.hsbg.tracker.data.ScanException
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 실제로 배포되는 파일(assets/cards.json)과 2026-12-06 에 받은 실제 응답으로 검사한다.
 * 수집기나 원본 스키마가 바뀌면 여기서 먼저 깨진다.
 */
class DataTest {
    private fun res(name: String) = File("src/test/resources/$name").readText()
    private val cards: CardIndex by lazy { CardIndex(CardRepository.parse(File("src/main/assets/cards.json").readText()), true) }

    // ---------------------------------------------------------------- 도감

    @Test fun bundledCards() {
        val c = cards
        assertTrue(c.file.cards.size >= 1000)
        assertTrue(c.heroes.size >= 100)
        val minions = c.ofType(CardType.MINION)
        for (t in 1..7) assertTrue("${t}등급", minions.count { it.tier == t } >= 5)
        assertTrue(minions.all { it.cardId != null })
        assertEquals("야수", c.tribeName(20))
        assertEquals("돌연변이", c.tribeName(126))
        val kay = c.byId[57944]!!
        assertEquals("TB_BaconShop_HERO_16", kay.cardId)
        assertNotNull(kay.heroPower)
        assertEquals(kay, c.findByCardId("TB_BaconShop_HERO_16_SKIN_A"))
    }

    @Test fun cleanHsJsonText() {
        assertEquals("<b>죽음의 메아리:</b> 2/3 거북이를 소환합니다.", CardRefresher.clean("[x]<b>죽음의 메아리:</b>\n2/3 거북이를\n소환합니다."))
        assertEquals("피해를 3 줍니다", CardRefresher.clean("피해를 $3 줍니다"))
    }

    // ---------------------------------------------------------------- 리더보드

    @Test fun parseRealPage() {
        val p = LeaderboardApi.parsePage(res("lb_ap_solo_s19_p3.json"), Board(Region.AP, Mode.SOLO), 3)
        assertEquals(19, p.seasonId)
        assertEquals(25, p.rows.size)
        assertEquals(51, p.rows.first().rank)
        assertEquals(200, p.totalPages)
        assertEquals(4991, p.totalSize)
        assertNotNull(p.seasonName)
        // seasonId 20 = "15시즘" 처럼 API 번호와 게임 표기가 다르다. 지난 시즌 칩은 이 표로 이름을 붙인다.
        assertTrue(p.seasonNames.size >= 5)
        assertEquals(p.seasonName, p.seasonNames[19])
    }

    @Test fun readCollectorLatest() {
        val s = LbSnapshot.fromJson(res("collector_latest_ap_solo.json"), Board.DEFAULT)
        assertEquals(20, s.seasonId)
        assertEquals("feed", s.source)
        assertEquals(s.totalSize, s.rows.size)
        LeaderboardApi.validate(s.rows, s.totalSize)
        val back = LbSnapshot.fromJson(s.toJson(), Board.DEFAULT)
        assertEquals(s.rows, back.rows)
        assertEquals(s.seasonId, back.seasonId)
    }

    @Test(expected = ScanException::class)
    fun validateRejectsTruncated() {
        // 실측: 같은 날 totalPages 가 200 대신 4 로 와서 75행에서 멈춘 적이 있다.
        LeaderboardApi.validate(List(75) { LbRow(it + 1, "p$it", 20000 - it) }, 4991)
    }

    @Test(expected = ScanException::class)
    fun validateRejectsOrder() {
        LeaderboardApi.validate(listOf(LbRow(1, "a", 100), LbRow(2, "b", 200)), 2)
    }

    @Test fun boards() {
        assertEquals(6, Board.ALL.size)
        assertEquals(Board(Region.EU, Mode.DUO), Board.parse("EU-duo"))
        assertNull(Board.parse("KR-solo"))
    }

    // ---------------------------------------------------------------- 위치 찾기

    @Test fun pageMath() {
        assertEquals(1, Locator.pageOf(1))
        assertEquals(1, Locator.pageOf(25))
        assertEquals(2, Locator.pageOf(26))
        assertEquals(listOf(5, 4, 6, 3, 7, 2, 8, 1, 9), Locator.searchOrder(5, 200))
        assertEquals(listOf(1, 2, 3, 4, 5), Locator.searchOrder(1, 200))
        assertEquals(listOf(3, 2, 1), Locator.searchOrder(3, 3, window = 4).sorted().reversed())
    }

    @Test fun pickSameName() {
        // AP 시즌19: '겐지' 가 세 명. 직전 점수와 가장 가까운 줄이 같은 사람이다.
        val rows = listOf(LbRow(300, "겐지", 11200), LbRow(1500, "겐지", 8900), LbRow(4100, "겐지", 8020))
        assertEquals(1500, Locator.pick(rows, 8950)?.rank)
        assertEquals(300, Locator.pick(rows, null)?.rank)
        assertNull(Locator.pick(emptyList(), 9000))
    }

    // ---------------------------------------------------------------- 검색

    @Test fun hangul() {
        assertTrue(Hangul.matches("드레스타가스", "ㄷㄹㅅ"))
        assertTrue(Hangul.matches("A. F. 케이", "af"))
        assertTrue(Hangul.matches("BeterBabbit", "babb"))
        assertFalse(Hangul.matches("이터누스", "ㄷㄹ"))
        assertTrue(Hangul.matches("아무거나", ""))
    }

    // ---------------------------------------------------------------- 메타

    @Test fun heroMeta() {
        // Firestone 샘플은 약관상 저장소에 올리지 않는다. 없으면 건너뛴다 (tools/probe_endpoints.py 로 다시 받는다).
        org.junit.Assume.assumeTrue(File("src/test/resources/firestone_heroes_trim.json").exists())
        val f = AppJson.decodeFromString(FsHeroFile.serializer(), res("firestone_heroes_trim.json"))
        val m = MetaRepository.buildHeroMeta(f, 100, MetaPeriod.LAST_PATCH, cards)
        assertEquals(12, m.rows.size)
        assertTrue(m.rows.all { it.card != null })
        assertTrue(m.rows.zipWithNext().all { (a, b) -> a.avg <= b.avg })
        m.rows.forEach { r ->
            assertEquals(8, r.dist.size)
            assertEquals(100.0, r.dist.sum(), 0.5)
            r.pickRate?.let { assertTrue(it in 0.0..1.0) }
        }
        assertTrue(m.mean in 3.0..5.0)
        assertNotNull(m.updatedAt)
    }

    @Test fun tiers() {
        assertEquals("S", MetaRepository.tierOf(-0.6))
        assertEquals("A", MetaRepository.tierOf(-0.3))
        assertEquals("B", MetaRepository.tierOf(0.0))
        assertEquals("C", MetaRepository.tierOf(0.2))
        assertEquals("D", MetaRepository.tierOf(0.5))
    }

    @Test fun compMeta() {
        org.junit.Assume.assumeTrue(File("src/test/resources/firestone_comps_trim.json").exists())
        val f = AppJson.decodeFromString(FsCompFile.serializer(), res("firestone_comps_trim.json"))
        val s = AppJson.decodeFromString(ListSerializer(FsStrategy.serializer()), res("firestone_strategies.json"))
        val m = MetaRepository.buildCompMeta(f, s, 100, cards)
        assertEquals(6, m.rows.size)
        m.rows.forEach { r ->
            assertTrue(r.firstRate in 0.0..1.0)
            assertTrue(r.top4Rate >= r.firstRate)
            assertTrue(r.name.isNotBlank())
        }
        assertTrue("공략이 있는 조합은 핵심 카드가 한국어 도감과 이어진다", m.rows.any { it.core.isNotEmpty() })
        assertEquals("악마 · 자해" to "demon", MetaRepository.compName("demon_self_damage", "Demon Self Damage"))
        assertEquals("용족 · 턴 종료" to "dragon", MetaRepository.compName("dragon_end_of_turn", "#N/A"))
    }

    // ---------------------------------------------------------------- 내 기록

    @Test fun myStats() {
        val e = listOf(
            MatchEntry(id = 1, playerId = "me", board = "AP-solo", before = 9000, after = 9120, heroId = 57944, placement = 2),
            MatchEntry(id = 2, playerId = "me", board = "AP-solo", before = 9120, after = 9010, heroId = 57944, placement = 6),
            MatchEntry(id = 3, playerId = "me", board = "AP-solo", before = 9010, after = 9200, heroId = 134502, placement = 1),
            MatchEntry(id = 4, playerId = "me", board = "AP-solo", before = 9200, after = 9150, auto = true),
        )
        val s = MatchStore.stats(e)
        assertEquals(4, s.games)
        assertEquals(3, s.withPlacement)
        assertEquals(3.0, s.avgPlacement!!, 1e-9)
        assertEquals(2.0 / 3, s.top4Rate!!, 1e-9)
        assertEquals(150, s.deltaSum)
        assertEquals(57944, s.byHero.first().heroId)
        assertTrue(e[3].needsInput)
    }
}
