package com.hsbg.tracker.ui.meta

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.hsbg.tracker.Routes
import com.hsbg.tracker.data.AppPrefs
import com.hsbg.tracker.data.Card
import com.hsbg.tracker.data.CardRepository
import com.hsbg.tracker.data.HeroMeta
import com.hsbg.tracker.data.MatchStore
import com.hsbg.tracker.data.MetaPeriod
import com.hsbg.tracker.data.MetaRepository
import com.hsbg.tracker.data.TribeImpact
import com.hsbg.tracker.data.mmrLabel
import com.hsbg.tracker.ui.codex.DetailTopBar
import com.hsbg.tracker.ui.components.ErrorBox
import com.hsbg.tracker.ui.components.HeroPortrait
import com.hsbg.tracker.ui.components.HsCard
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.LineChart
import com.hsbg.tracker.ui.components.LoadingBox
import com.hsbg.tracker.ui.components.PlacementBars
import com.hsbg.tracker.ui.components.SectionTitle
import com.hsbg.tracker.ui.components.StatCell
import com.hsbg.tracker.ui.components.TierBadge
import com.hsbg.tracker.ui.components.cardText
import com.hsbg.tracker.ui.components.fmtAvg
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.components.fmtPct
import com.hsbg.tracker.ui.theme.Hs

@Composable
fun HeroDetailScreen(nav: NavHostController, cardId: String) {
    val ctx = LocalContext.current
    val prefs = remember { AppPrefs.get(ctx) }
    val pv by prefs.version.collectAsState()
    val mmr = remember(pv) { prefs.metaMmr }
    val period = remember(pv) { MetaPeriod.of(prefs.metaPeriod) }
    val repo = remember { MetaRepository.get(ctx) }
    var state by remember { mutableStateOf<Load<HeroMeta>>(Load.Loading) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(mmr, period, reload) {
        state = Load.Loading
        state = runCatching { repo.heroes(mmr, period) }.fold({ Load.Ok(it) }, { Load.Err(errMsg(it)) })
    }
    val cards by CardRepository.get(ctx).state.collectAsState()
    val card = remember(cards, cardId) { CardRepository.get(ctx).index?.findByCardId(cardId) }

    Column(Modifier.fillMaxSize()) {
        DetailTopBar(card?.name ?: cardId, onBack = { nav.popBackStack() })
        when (val s = state) {
            is Load.Loading -> LoadingBox()
            is Load.Err -> ErrorBox(s.message, onRetry = { reload++ })
            is Load.Ok -> HeroBody(nav, s.value, cardId, card)
        }
    }
}

@Composable
private fun HeroBody(nav: NavHostController, meta: HeroMeta, cardId: String, card: Card?) {
    val row = meta.rows.firstOrNull { it.cardId == cardId }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            HeroPortrait((card ?: row?.card)?.portrait, 72.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(row?.name ?: card?.name ?: cardId, style = MaterialTheme.typography.titleLarge)
                InfoLine("${mmrLabel(meta.mmr)} · ${meta.period.label} · ${updatedLabel(meta.updatedAt)}")
            }
            row?.let { TierBadge(it.tier, size = 40.dp) }
        }
        if (row == null) {
            HsCard { Text("이 조건(${mmrLabel(meta.mmr)}, ${meta.period.label})에는 이 영웅 기록이 없어요", color = Hs.Muted) }
        } else {
            HsCard {
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        StatCell("${fmtAvg(row.avg)} ±${"%.2f".format(row.stdErr * 2)}", "평균 등수", valueColor = Hs.Gold)
                        StatCell(fmtPct(row.pickRate), "픽률")
                        StatCell("%.1f%%".format(row.top4), "4등 안")
                        StatCell(fmtInt(row.games), "판수")
                    }
                    Spacer(Modifier.height(8.dp))
                    InfoLine(
                        "같은 표본 평균 ${fmtAvg(meta.mean)} 대비 ${if (row.delta <= 0) "" else "+"}${"%.2f".format(row.delta)}등" +
                            if (row.lowSample) " · 표본 적음" else "",
                    )
                }
            }
            SectionTitle("등수 분포")
            HsCard { PlacementBars(row.dist, Modifier.fillMaxWidth(), height = 80.dp, showLabels = true) }

            if (row.combat.size >= 2) {
                SectionTitle("라운드별 전투 승률")
                HsCard {
                    LineChart(
                        row.combat.map { it.first.toFloat() to it.second.toFloat() },
                        Modifier.fillMaxWidth().height(160.dp),
                        baseline = 50f,
                        yLabel = { "%.0f%%".format(it) },
                        xLabel = { "${it.toInt()}턴" },
                    )
                }
            }
            if (row.warband.size >= 2) {
                SectionTitle("턴별 평균 스탯 (보드 공격력+생명력)")
                HsCard {
                    LineChart(
                        row.warband.map { it.first.toFloat() to it.second.toFloat() },
                        Modifier.fillMaxWidth().height(160.dp),
                        color = Hs.Up,
                        xLabel = { "${it.toInt()}턴" },
                    )
                }
            }
            if (row.tribes.isNotEmpty()) {
                SectionTitle("로비 종족별 영향")
                InfoLine("그 종족이 로비에 있을 때 평균 등수가 얼마나 달라지는지. 마이너스가 좋아요.")
                Spacer(Modifier.height(6.dp))
                HsCard {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val sorted = row.tribes
                        sorted.forEachIndexed { i, t ->
                            TribeLine(t, highlight = i < 3 || i >= sorted.size - 3)
                        }
                    }
                }
            }
        }

        card?.heroPower?.let { hp ->
            SectionTitle("영웅 능력")
            HsCard {
                Column {
                    Text(listOfNotNull(hp.name, hp.cost?.let { "비용 $it" }).joinToString(" · "), fontWeight = FontWeight.Bold, color = Hs.Gold)
                    Spacer(Modifier.height(4.dp))
                    Text(cardText(hp.text.orEmpty()), color = Hs.Muted, fontSize = 14.sp)
                }
            }
        }
        card?.buddy?.let { b ->
            SectionTitle("동료")
            HsCard {
                Column {
                    Text(listOfNotNull(b.name, b.tier?.let { "${it}등급" }).joinToString(" · "), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(cardText(b.text.orEmpty()), color = Hs.Muted, fontSize = 14.sp)
                }
            }
        }

        MyHeroRecord(card)

        card?.let { c ->
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { nav.navigate(Routes.card(c.id)) }, modifier = Modifier.fillMaxWidth()) { Text("도감에서 보기") }
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun TribeLine(t: TribeImpact, highlight: Boolean) {
    val c = when {
        t.impact < 0 -> Hs.Up
        t.impact > 0 -> Hs.Down
        else -> Hs.Muted
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            t.name, modifier = Modifier.weight(1f),
            color = if (highlight) Hs.Text else Hs.Muted,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
        )
        Text("평균 ${fmtAvg(t.avg)} · ${fmtInt(t.games)}판", color = Hs.Faint, fontSize = 11.sp)
        Spacer(Modifier.width(10.dp))
        Text(
            (if (t.impact > 0) "+" else if (t.impact < 0) "−" else "") + "%.2f등".format(kotlin.math.abs(t.impact)),
            color = if (highlight) c else c.copy(alpha = 0.6f),
            fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
            modifier = Modifier.width(64.dp),
        )
    }
}

@Composable
private fun MyHeroRecord(card: Card?) {
    val ctx = LocalContext.current
    val entries by MatchStore.get(ctx).entries.collectAsState()
    if (card == null) return
    val mine = remember(entries, card.id) { entries.filter { it.heroId == card.id } }
    SectionTitle("내 기록")
    HsCard {
        if (mine.isEmpty()) {
            Text("기록 없음. 판이 끝나고 영웅을 기록하면 여기 쌓여요.", color = Hs.Muted, fontSize = 13.sp)
        } else {
            val st = MatchStore.stats(mine)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StatCell("${mine.size}", "판")
                StatCell(fmtAvg(st.avgPlacement), "평균 등수", valueColor = Hs.Gold)
                StatCell(fmtPct(st.top4Rate), "4등 안")
                StatCell(
                    (if (st.deltaSum > 0) "+" else "") + fmtInt(st.deltaSum), "점수 합",
                    valueColor = if (st.deltaSum >= 0) Hs.Up else Hs.Down,
                )
            }
        }
    }
}
