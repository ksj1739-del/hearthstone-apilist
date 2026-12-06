package com.hsbg.tracker.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hsbg.tracker.data.Card
import com.hsbg.tracker.data.CardIndex
import com.hsbg.tracker.data.MatchEntry
import com.hsbg.tracker.ui.components.CardImage
import com.hsbg.tracker.ui.components.ChoiceChips
import com.hsbg.tracker.ui.components.DeltaText
import com.hsbg.tracker.ui.components.HeroPortrait
import com.hsbg.tracker.ui.components.HsCard
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.LineChart
import com.hsbg.tracker.ui.components.SectionTitle
import com.hsbg.tracker.ui.components.fmtAvg
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.components.relTime
import com.hsbg.tracker.ui.match.findMinion
import com.hsbg.tracker.ui.match.renderUrl
import com.hsbg.tracker.ui.theme.Hs

// ---------------------------------------------------------------- 계산

/** HDT 가 남긴 판별 MMR (시간순). */
fun mmrSeries(entries: List<MatchEntry>): List<Pair<Long, Int>> =
    entries.filter { it.after != null }.sortedBy { it.time }.map { it.time to it.after!! }

/** 시즌 초기화(점수가 2,500 넘게 한 번에 떨어짐) 뒤부터. 전장은 시즌마다 MMR 이 0 근처로 돌아간다. */
fun currentSeason(series: List<Pair<Long, Int>>): List<Pair<Long, Int>> {
    val i = series.indices.drop(1).lastOrNull { series[it - 1].second - series[it].second > 2500 } ?: 0
    return series.drop(i)
}

/** 화면 제목줄 오른쪽 새로고침 버튼. 도는 중이면 스피너. */
@Composable
fun RefreshButton(busy: Boolean, onClick: () -> Unit) {
    if (busy) CircularProgressIndicator(Modifier.size(20.dp).padding(2.dp), strokeWidth = 2.dp, color = Hs.Gold)
    else IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.Refresh, "새로고침", tint = Hs.Gold) }
}

// ---------------------------------------------------------------- 방금 판

/** 홈 맨 위: 가장 최근 판 하나 (페르소나 1순위). 보드가 있으면 하수인 7칸을 작게. */
@Composable
fun LatestMatchCard(e: MatchEntry, cards: CardIndex?, onClick: () -> Unit) {
    val g = e.pc
    val hero = e.heroId?.let { cards?.byId?.get(it) } ?: g?.hero?.takeIf { it.isNotBlank() }?.let { cards?.findByCardId(it) }
    val raceName = remember(cards) { cards?.tribeById?.values?.associate { it.race to it.name }.orEmpty() }
    HsCard(Modifier.padding(top = 8.dp), onClick = onClick) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("방금 판", fontSize = 12.sp, color = Hs.Gold, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(6.dp))
                Text(relTime(e.time), fontSize = 12.sp, color = Hs.Muted, maxLines = 1)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeroPortrait(g?.hero?.takeIf { it.isNotBlank() }?.let { Card.artUrl(it) } ?: hero?.portrait, 56.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(hero?.name ?: "영웅 미입력", fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    InfoLine(
                        listOfNotNull(
                            g?.rounds?.takeIf { it > 0 }?.let { "${it}라운드" },
                            g?.tavernTier?.let { "${it}단계" },
                            e.after?.let { "MMR ${fmtInt(it)}" },
                        ).joinToString(" · ").ifEmpty { "기록" },
                    )
                    if (!g?.tribes.isNullOrEmpty()) {
                        Text(
                            g!!.tribes.joinToString(" · ") { raceName[it] ?: it.lowercase() },
                            fontSize = 12.sp, color = Hs.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        e.placement?.let { "${it}등" } ?: "?", fontSize = 30.sp, fontWeight = FontWeight.Bold,
                        color = e.placement?.let { Hs.placeColor(it) } ?: Hs.Faint, maxLines = 1,
                    )
                    if (e.delta != null) DeltaText(e.delta, fontSize = 14.sp)
                }
            }
            if (!g?.board.isNullOrEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    g!!.board.take(7).forEach { m ->
                        val c = cards?.findMinion(m.cardId)
                        CardImage(
                            c?.cropImage ?: renderUrl(m.cardId),
                            Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(6.dp))
                                .then(if (m.golden || m.cardId.endsWith("_G")) Modifier.border(1.5.dp, Hs.Gold, RoundedCornerShape(6.dp)) else Modifier),
                            ContentScale.Crop,
                        )
                    }
                    repeat(7 - g.board.size.coerceAtMost(7)) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 최근 N판 등수 줄

/** 롤체 전적 앱처럼 최근 등수를 한 줄로. 1등 금색, 2~4등 초록, 5~8등 빨강. */
@Composable
fun RecentPlacementStrip(entries: List<MatchEntry>, n: Int = 10) {
    val recent = entries.filter { it.placement != null }.sortedByDescending { it.time }.take(n)
    if (recent.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("최근", fontSize = 12.sp, color = Hs.Muted, modifier = Modifier.padding(end = 4.dp))
        recent.forEach { e ->
            val p = e.placement!!
            Box(
                Modifier.size(26.dp).background(Hs.placeColor(p).copy(alpha = 0.18f), RoundedCornerShape(6.dp))
                    .border(1.dp, Hs.placeColor(p), RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) { Text("$p", color = Hs.placeColor(p), fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1) }
        }
        Spacer(Modifier.width(6.dp))
        Text("평균 ${fmtAvg(recent.map { it.placement!! }.average())}", fontSize = 12.sp, color = Hs.Text, maxLines = 1)
    }
}

// ---------------------------------------------------------------- MMR 그래프 (리더보드 밖)

@Composable
fun MmrSection(entries: List<MatchEntry>, busy: Boolean, onRefresh: () -> Unit) {
    val all = remember(entries) { mmrSeries(entries) }
    var whole by rememberSaveable { mutableStateOf(false) }
    val pts = if (whole) all else currentSeason(all)
    SectionTitle("MMR 그래프", trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChoiceChips(listOf(false to "이번 시즌", true to "전체"), whole, { whole = it })
            RefreshButton(busy, onRefresh)
        }
    })
    if (pts.size >= 2) {
        val t0 = pts.first().first
        LineChart(
            points = pts.map { (it.first - t0).toFloat() to it.second.toFloat() },
            modifier = Modifier.fillMaxWidth().height(170.dp),
            yLabel = { fmtInt(it.toInt()) },
            xLabel = { chartTime(t0 + it.toLong()) },
        )
        val first = pts.first().second; val last = pts.last().second
        InfoLine("${pts.size}판 · ${fmtInt(first)} → ${fmtInt(last)} (${if (last >= first) "+" else ""}${fmtInt(last - first)}) · 시즌 최고 ${fmtInt(pts.maxOf { it.second })}",
            Modifier.padding(top = 4.dp))
    } else {
        HsCard { InfoLine("PC 에서 Hearthstone Deck Tracker 가 남긴 판별 MMR 로 그려요. 새로고침하면 받아와요.") }
    }
}

// ---------------------------------------------------------------- 종족별 내 성적

/** 로비에 그 종족이 있을 때 내 평균 등수 (3판 이상인 종족만). 페르소나 10번. */
@Composable
fun TribeStatsSection(entries: List<MatchEntry>, cards: CardIndex?) {
    val raceName = remember(cards) { cards?.tribeById?.values?.associate { it.race to it.name }.orEmpty() }
    val rows = remember(entries) {
        val placed = entries.filter { it.placement != null && !it.pc?.tribes.isNullOrEmpty() }
        val overall = placed.map { it.placement!! }.average()
        placed.flatMap { e -> e.pc!!.tribes.map { it to e.placement!! } }
            .groupBy({ it.first }, { it.second })
            .filter { it.value.size >= 3 }
            .map { (race, ps) -> Triple(race, ps.size, ps.average() - overall) }
            .sortedBy { it.third }
    }
    if (rows.isEmpty()) return
    SectionTitle("로비 종족별 내 성적")
    HsCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { (race, n, diff) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(raceName[race] ?: race.lowercase(), Modifier.weight(1f), fontSize = 14.sp, maxLines = 1)
                    Text("${n}판", fontSize = 12.sp, color = Hs.Muted)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        (if (diff > 0) "+" else "") + "%.2f등".format(diff), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        color = if (diff < 0) Hs.Up else Hs.Down, maxLines = 1,
                    )
                }
            }
            InfoLine("내 전체 평균 대비. 마이너스가 더 잘한 거예요. 판이 적으면 흔들려요.")
        }
    }
}
