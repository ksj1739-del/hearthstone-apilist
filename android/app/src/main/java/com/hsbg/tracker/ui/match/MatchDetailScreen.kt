package com.hsbg.tracker.ui.match

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.hsbg.tracker.PendingEntry
import com.hsbg.tracker.Routes
import com.hsbg.tracker.data.Card
import com.hsbg.tracker.data.CardIndex
import com.hsbg.tracker.data.MatchStore
import com.hsbg.tracker.data.PcMinion
import com.hsbg.tracker.ui.components.CardImage
import com.hsbg.tracker.ui.components.DeltaText
import com.hsbg.tracker.ui.components.EmptyState
import com.hsbg.tracker.ui.components.HeroPortrait
import com.hsbg.tracker.ui.components.HsCard
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.SectionTitle
import com.hsbg.tracker.ui.components.StatCell
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.home.rememberCardIndex
import com.hsbg.tracker.ui.theme.Hs
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DATE = DateTimeFormatter.ofPattern("M월 d일 (E) HH:mm").withZone(ZoneId.systemDefault())

/** 보드 하수인 id 는 황금이면 `_G` 가 붙는다 (예: BG37_304_G). */
fun CardIndex.findMinion(cardId: String): Card? =
    findByCardId(cardId) ?: findByCardId(cardId.removeSuffix("_G")) ?: findByCardId(cardId.removeSuffix("t"))

/** 도감에 없는 토큰·소환물도 그림이 보이도록 HearthstoneJSON 렌더 이미지로 대신한다. */
fun renderUrl(cardId: String) = "https://art.hearthstonejson.com/v1/render/latest/koKR/256x/$cardId.png"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MatchDetailScreen(nav: NavHostController, matchId: Long) {
    val ctx = LocalContext.current
    val entries by MatchStore.get(ctx).entries.collectAsState()
    val e = entries.firstOrNull { it.id == matchId }
    val cards = rememberCardIndex()
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("판 기록") },
            navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
            actions = {
                if (e != null) IconButton(onClick = { PendingEntry.matchId.value = e.id }) { Icon(Icons.Filled.Edit, "고치기") }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Hs.Bg),
        )
        if (e == null) {
            EmptyState("기록을 찾지 못했어요")
            return@Column
        }
        val g = e.pc
        val hero = e.heroId?.let { cards?.byId?.get(it) } ?: g?.hero?.let { cards?.findByCardId(it) }
        val raceName = remember(cards) { cards?.tribeById?.values?.associate { it.race to it.name }.orEmpty() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                HsCard { Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HeroPortrait(g?.hero?.let { Card.artUrl(it) } ?: hero?.portrait, 72.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(hero?.name ?: "영웅 미입력", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            InfoLine(DATE.format(Instant.ofEpochSecond(e.time)))
                            InfoLine(listOfNotNull(
                                g?.let { if (it.mode == "duo") "듀오" else "1인" },
                                g?.player,
                            ).joinToString(" · "))
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            val p = e.placement
                            Text(p?.let { "${it}등" } ?: "?", fontSize = 34.sp, fontWeight = FontWeight.Bold,
                                color = p?.let { Hs.placeColor(it) } ?: Hs.Faint)
                            if (e.delta != null) DeltaText(e.delta, fontSize = 16.sp)
                        }
                    }
                    if (g != null || e.before != null) {
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth()) {
                            StatCell(g?.rounds?.takeIf { it > 0 }?.let { "${it}" } ?: "—", "라운드", Modifier.weight(1f))
                            StatCell(g?.tavernTier?.let { "${it}단계" } ?: "—", "선술집", Modifier.weight(1f))
                            StatCell(
                                e.after?.let { fmtInt(it) } ?: "—",
                                e.delta?.let { "MMR (${if (it >= 0) "+" else ""}$it)" } ?: "MMR", Modifier.weight(1f),
                            )
                        }
                    }
                    // 메타 대비 (고수 지망생 페르소나): 이 영웅의 Firestone 평균 등수와 비교
                    val metaAvg by androidx.compose.runtime.produceState<Double?>(null, hero?.id) {
                        value = hero?.let { h ->
                            runCatching {
                                com.hsbg.tracker.data.MetaRepository.get(ctx)
                                    .heroes(100, com.hsbg.tracker.data.MetaPeriod.LAST_PATCH).rows.firstOrNull { it.card?.id == h.id }?.avg
                            }.getOrNull()
                        }
                    }
                    val p = e.placement
                    if (metaAvg != null && p != null) {
                        val diff = p - metaAvg!!
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "이 영웅 메타 평균 %.2f등 · 이 판 %s".format(
                                metaAvg, if (diff <= 0) "%.1f등 잘함".format(-diff) else "%.1f등 아쉬움".format(diff),
                            ),
                            fontSize = 13.sp, color = if (diff <= 0) Hs.Up else Hs.Down, maxLines = 1,
                        )
                    }
                } }
            }
            if (g == null) {
                item {
                    InfoLine(
                        "이 판은 리더보드 점수 변화로만 기록됐어요. PC 연동을 켜면 보드·로비까지 남아요.",
                        Modifier.padding(top = 12.dp),
                    )
                }
                return@LazyColumn
            }
            if (g.tribes.isNotEmpty()) {
                item { SectionTitle("로비 종족") }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        g.tribes.forEach { r ->
                            Text(
                                raceName[r] ?: r.lowercase(),
                                fontSize = 13.sp, color = Hs.Gold,
                                modifier = Modifier.background(Hs.Gold.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
            // 로비 결과를 보드보다 먼저 (op.gg 페르소나: 누가 몇 등인지부터 본다)
            if (g.lobby.isNotEmpty()) {
                item { SectionTitle("로비") }
                items(g.lobby.size) { i -> LobbyRow(g.lobby[i], cards) { nav.navigate(Routes.hero(g.lobby[i].hero.replace(Regex("_SKIN_.*$"), ""))) } }
            }
            if (g.hdtOnly) {
                item {
                    InfoLine("이 판은 HDT 기록(MMR·등수)만 있어요. 하스스톤 로그가 지워진 예전 판이라 보드·로비는 없어요.", Modifier.padding(vertical = 12.dp))
                }
                return@LazyColumn
            }
            item { SectionTitle("최종 보드", trailing = { InfoLine("마지막 전투 시작 때") }) }
            item {
                if (g.board.isEmpty()) InfoLine("보드 기록이 없어요")
                else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    g.board.forEach { m -> MinionTile(m, cards) { c -> nav.navigate(Routes.card(c.id)) } }
                }
            }
            if (g.trinkets.isNotEmpty()) {
                item { SectionTitle("장신구") }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        g.trinkets.forEach { t ->
                            val c = cards?.findByCardId(t)
                            Column(Modifier.width(96.dp).clickable(enabled = c != null) { c?.let { nav.navigate(Routes.card(it.id)) } }) {
                                CardImage(c?.cropImage ?: renderUrl(t), Modifier.size(96.dp, 72.dp).clip(RoundedCornerShape(8.dp)), ContentScale.Crop)
                                Text(c?.name ?: t, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            item {
                InfoLine(
                    "PC 하스스톤 로그에서 가져왔어요. MMR 은 Hearthstone Deck Tracker 기록에서 붙여요.",
                    Modifier.padding(vertical = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun LobbyRow(l: com.hsbg.tracker.data.PcLobby, cards: CardIndex?, onClick: () -> Unit) {
    val hc = cards?.findByCardId(l.hero)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp)
            .background(if (l.me) Hs.Gold.copy(alpha = 0.10f) else Hs.Surface, RoundedCornerShape(10.dp))
            .then(if (l.me) Modifier.border(1.dp, Hs.Gold.copy(alpha = 0.6f), RoundedCornerShape(10.dp)) else Modifier)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${l.place}", fontWeight = FontWeight.Bold, color = Hs.placeColor(l.place), modifier = Modifier.width(26.dp))
        HeroPortrait(Card.artUrl(l.hero), 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(hc?.name ?: l.hero, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            InfoLine(l.name ?: if (l.me) "나" else "이름 모름")
        }
        l.tier?.let { InfoLine("${it}단계") }
    }
}

@Composable
private fun MinionTile(m: PcMinion, cards: CardIndex?, onOpen: (Card) -> Unit) {
    val c = cards?.findMinion(m.cardId)
    val gold = m.golden || m.cardId.endsWith("_G")
    Column(
        Modifier.width(100.dp).clickable(enabled = c != null) { c?.let(onOpen) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            CardImage(
                (if (gold) c?.imageGold else null) ?: c?.image ?: renderUrl(m.cardId),
                Modifier.width(100.dp).aspectRatio(0.72f)
                    .then(if (gold) Modifier.border(2.dp, Hs.Gold, RoundedCornerShape(8.dp)) else Modifier),
            )
        }
        // 후반 보드는 네 자리(2118/2885)가 흔해 쉼표 없이 한 줄로
        Row(
            Modifier.padding(top = 2.dp).background(Color(0xCC000000), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${m.atk}", color = Hs.Gold, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
            Text("/", color = Hs.Muted, fontSize = 12.sp, maxLines = 1)
            Text("${m.health}", color = Hs.Down, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
        }
        Text(c?.name ?: m.cardId, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
