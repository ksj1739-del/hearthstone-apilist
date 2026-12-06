package com.hsbg.tracker.ui.meta

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.hsbg.tracker.Routes
import com.hsbg.tracker.data.AppPrefs
import com.hsbg.tracker.data.Card
import com.hsbg.tracker.data.CompMeta
import com.hsbg.tracker.data.CompMetaRow
import com.hsbg.tracker.data.MetaRepository
import com.hsbg.tracker.data.mmrLabel
import com.hsbg.tracker.ui.codex.DetailTopBar
import com.hsbg.tracker.ui.components.CardImage
import com.hsbg.tracker.ui.components.ErrorBox
import com.hsbg.tracker.ui.components.HeroPortrait
import com.hsbg.tracker.ui.components.HsCard
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.LoadingBox
import com.hsbg.tracker.ui.components.SectionTitle
import com.hsbg.tracker.ui.components.StatCell
import com.hsbg.tracker.ui.components.TavernTierPip
import com.hsbg.tracker.ui.components.TierBadge
import com.hsbg.tracker.ui.components.fmtAvg
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.components.fmtPct
import com.hsbg.tracker.ui.theme.Hs

@Composable
fun CompDetailScreen(nav: NavHostController, id: String) {
    val ctx = LocalContext.current
    val prefs = remember { AppPrefs.get(ctx) }
    val pv by prefs.version.collectAsState()
    val mmr = remember(pv) { prefs.metaMmr }
    val repo = remember { MetaRepository.get(ctx) }
    var state by remember { mutableStateOf<Load<CompMeta>>(Load.Loading) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(mmr, reload) {
        state = Load.Loading
        state = runCatching { repo.comps(mmr) }.fold({ Load.Ok(it) }, { Load.Err(errMsg(it)) })
    }
    val row = (state as? Load.Ok)?.value?.rows?.firstOrNull { it.id == id }
    Column(Modifier.fillMaxSize()) {
        DetailTopBar(row?.name ?: "조합", onBack = { nav.popBackStack() })
        when (val s = state) {
            is Load.Loading -> LoadingBox()
            is Load.Err -> ErrorBox(s.message, onRetry = { reload++ })
            is Load.Ok -> if (row == null) ErrorBox("이 조합 기록을 찾지 못했어요") else CompBody(nav, s.value, row)
        }
    }
}

@Composable
private fun CompBody(nav: NavHostController, meta: CompMeta, r: CompMetaRow) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(r.name, style = MaterialTheme.typography.titleLarge)
                InfoLine(
                    listOfNotNull(
                        r.difficulty?.let { "난이도 $it" },
                        "${mmrLabel(meta.mmr)} · 이번 패치 · ${updatedLabel(meta.updatedAt)}",
                    ).joinToString(" · "),
                )
            }
            r.power?.let { TierBadge(it, size = 40.dp) }
        }
        HsCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StatCell(fmtAvg(r.avg), "평균 등수", valueColor = Hs.Gold)
                StatCell(fmtPct(r.firstRate), "1위율")
                StatCell(fmtPct(r.top4Rate), "4등 안")
                StatCell(fmtInt(r.games), "판수")
            }
        }
        if (r.power != null) InfoLine("등급(${r.power})은 전문가 평가, 수치는 Firestone 집계예요", Modifier.padding(top = 6.dp))

        CardRow("핵심 카드", r.core, nav)
        CardRow("추가 카드", r.addon, nav)
        CardRow("순환 카드", r.cycle, nav)
        CardRow("시간왜곡", r.timewarp, nav)
        if (r.core.isEmpty() && r.addon.isEmpty()) {
            SectionTitle("카드")
            InfoLine("이 조합은 아직 공략 카드 목록이 없어요")
        }

        if (r.tips.isNotEmpty()) {
            SectionTitle("공략")
            r.tips.forEach { t ->
                HsCard(Modifier.padding(bottom = 8.dp)) {
                    Column {
                        Text(t.tip, color = Hs.Text, fontSize = 14.sp, lineHeight = 20.sp)
                        if (t.whenToCommit.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text("확정 시점: ${t.whenToCommit}", color = Hs.Gold, fontSize = 13.sp)
                        }
                        if (t.author.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            InfoLine("작성 ${t.author} (영어 원문)")
                        }
                    }
                }
            }
        }

        if (r.heroes.isNotEmpty()) {
            SectionTitle("이 조합에서 성적 좋은 영웅")
            HsCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    r.heroes.forEach { (card, h) ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .clickable { nav.navigate(Routes.hero(h.heroCardId)) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HeroPortrait(card?.portrait, 36.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(card?.name ?: h.heroCardId, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${fmtInt(h.dataPoints)}판", color = Hs.Faint, fontSize = 11.sp)
                            Spacer(Modifier.width(10.dp))
                            Text(fmtAvg(h.averagePlacement), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            InfoLine("30판 이상인 영웅만, 평균 등수 순", Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun CardRow(title: String, cards: List<Card>, nav: NavHostController) {
    if (cards.isEmpty()) return
    SectionTitle(title)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.forEach { c ->
            Column(
                Modifier.width(84.dp).clip(RoundedCornerShape(8.dp)).clickable { nav.navigate(Routes.card(c.id)) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row {
                    CardImage(
                        c.cropImage ?: c.image,
                        Modifier.width(84.dp).height(62.dp).clip(RoundedCornerShape(6.dp)),
                        contentScale = ContentScale.Crop,
                        description = c.name,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (c.tier != null) { TavernTierPip(c.tier); Spacer(Modifier.width(3.dp)) }
                    Text(c.name, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
