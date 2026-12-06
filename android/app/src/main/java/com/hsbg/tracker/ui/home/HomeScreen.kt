package com.hsbg.tracker.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.hsbg.tracker.PendingEntry
import com.hsbg.tracker.Routes
import com.hsbg.tracker.data.CardIndex
import com.hsbg.tracker.data.CardRepository
import com.hsbg.tracker.data.CardsState
import com.hsbg.tracker.data.LeaderboardRepository
import com.hsbg.tracker.data.LbSnapshot
import com.hsbg.tracker.data.MatchEntry
import com.hsbg.tracker.data.MatchStore
import com.hsbg.tracker.data.Sample
import com.hsbg.tracker.data.ScoreChecker
import com.hsbg.tracker.data.TrackStore
import com.hsbg.tracker.data.TrackedPlayer
import com.hsbg.tracker.ui.components.ChoiceChips
import com.hsbg.tracker.ui.components.DeltaText
import com.hsbg.tracker.ui.components.HeroPortrait
import com.hsbg.tracker.ui.components.HsCard
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.LineChart
import com.hsbg.tracker.ui.components.PlacementChip
import com.hsbg.tracker.ui.components.SectionTitle
import com.hsbg.tracker.ui.components.StatCell
import com.hsbg.tracker.ui.components.fmtAvg
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.components.fmtPct
import com.hsbg.tracker.ui.components.fmtSigned
import com.hsbg.tracker.ui.components.relTime
import com.hsbg.tracker.ui.theme.Hs
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CHART_FMT = DateTimeFormatter.ofPattern("M/d HH:mm").withZone(ZoneId.systemDefault())

/** 유닉스 초 -> "12/6 21:30" */
fun chartTime(t: Long): String = CHART_FMT.format(Instant.ofEpochSecond(t))

/** 오늘 0시 (기기 시간대) 유닉스 초 */
fun localMidnightSec(): Long = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toEpochSecond()

/** 오늘 점수 변화: 오늘 마지막 점수 - (자정 전 마지막 점수, 없으면 오늘 첫 점수). */
fun todayDelta(history: List<Sample>, season: Int): Int? {
    val h = history.filter { season == 0 || it.season == season }
    val mid = localMidnightSec()
    val today = h.filter { it.t >= mid }
    if (today.isEmpty()) return null
    val base = h.lastOrNull { it.t < mid } ?: today.first()
    return today.last().rating - base.rating
}

/** 도감 인덱스를 화면에서 쓰기 위한 공용 헬퍼. */
@Composable
fun rememberCardIndex(): CardIndex? {
    val ctx = LocalContext.current
    val repo = remember { CardRepository.get(ctx) }
    val st by repo.state.collectAsState()
    LaunchedEffect(Unit) { repo.load() }
    return (st as? CardsState.Ready)?.index
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val store = remember { TrackStore.get(ctx) }
    val players by store.players.collectAsState()
    val me = players.filter { it.isMe }
    if (me.isEmpty()) {
        val all by MatchStore.get(ctx).entries.collectAsState()
        Welcome(nav, players.filter { !it.isMe }, all, rememberCardIndex())
        return
    }
    var selId by rememberSaveable { mutableStateOf(me.first().id) }
    val p = me.firstOrNull { it.id == selId } ?: me.first()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var refreshing by remember { mutableStateOf(false) }
    val hv by store.historyVersion.collectAsState()
    val history by produceState(emptyList<Sample>(), p.id, hv) { value = store.history(p.id) }
    val matchStore = remember { MatchStore.get(ctx) }
    val entries by matchStore.entries.collectAsState()
    val mine = entries.filter { it.playerId == p.id }
    val cards = rememberCardIndex()
    val favorites = players.filter { !it.isMe }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val s = runCatching { ScoreChecker.check(ctx, onlyMe = false, manual = true) }
            refreshing = false
            snack.showSnackbar(s.getOrNull()?.message ?: ("확인 실패: " + (s.exceptionOrNull()?.message ?: "")))
        }
    }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refresh() }, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("내 기록", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        if (refreshing) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Hs.Gold)
                        } else {
                            IconButton(onClick = { refresh() }) { Icon(Icons.Filled.Refresh, "새로고침", tint = Hs.Gold) }
                        }
                    }
                    if (me.size > 1) {
                        ChoiceChips(me.map { it.id to it.boardKey.label }, p.id, { selId = it }, Modifier.padding(vertical = 6.dp))
                    }
                }
                item { ProfileCard(p, history, mine) }
                mine.firstOrNull()?.let { latest ->
                    item(key = "latest") { LatestMatchCard(latest, cards) { openMatch(nav, latest) } }
                }
                item { RecentPlacementStrip(mine) }
                item {
                    // 리더보드에 있으면 공식 점수 이력, 없으면 HDT 가 남긴 판별 MMR
                    if (p.onBoard || history.size >= 3) HistorySection(p, history, refreshing) { refresh() }
                    else MmrSection(mine, refreshing) { refresh() }
                }
                item { StatsSection(mine, cards) }
                item { TribeStatsSection(mine, cards) }
                item {
                    SectionTitle("최근 판", trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RefreshButton(refreshing) { refresh() }
                            Spacer(Modifier.width(6.dp))
                            OutlinedButton(
                                onClick = { PendingEntry.matchId.value = -1L },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Icon(Icons.Filled.Add, null, Modifier.size(14.dp))
                                Text("직접 기록", fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    })
                    val prefs = remember { com.hsbg.tracker.data.AppPrefs.get(ctx) }
                    val pv by prefs.version.collectAsState()
                    @Suppress("UNUSED_VARIABLE") val tick = pv
                    if (prefs.lastPcMessage.isNotEmpty()) {
                        InfoLine(
                            (if (prefs.lastPcSync > 0) "${relTime(prefs.lastPcSync)} · " else "") + prefs.lastPcMessage,
                            Modifier.padding(bottom = 4.dp),
                        )
                    }
                    if (mine.isEmpty()) {
                        InfoLine("PC 에이전트가 올린 판이나 점수 변화가 여기에 쌓여요. 위 새로고침을 눌러 보세요.")
                    }
                }
                items(mine.take(50), key = { it.id }) { e -> MatchRow(e, cards) { openMatch(nav, e) } }
                item {
                    SectionTitle("즐겨찾기")
                    if (favorites.isEmpty()) InfoLine("순위 탭에서 별을 누르면 친구 점수도 함께 추적해요.")
                }
                items(favorites, key = { it.id }) { f -> FavoriteRow(f) { nav.navigate(Routes.player(f.id)) } }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun Welcome(nav: NavHostController, favorites: List<TrackedPlayer>, entries: List<MatchEntry>, cards: CardIndex?) {
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("전장 기록", style = MaterialTheme.typography.headlineLarge, color = Hs.Gold) }
        item {
            HsCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("배틀태그를 등록하면 이런 걸 해 드려요", style = MaterialTheme.typography.titleMedium)
                    Bullet("공식 리더보드에서 내 순위와 점수를 찾아 계속 추적해요")
                    Bullet("판이 끝나 점수가 바뀌면 변화를 자동으로 기록해요")
                    Bullet("영웅과 등수를 한 번 눌러 남기면 내 영웅별 성적을 모아 보여 줘요")
                    Bullet("PC 에이전트를 켜면 판마다 최종 보드·로비·종족까지 자동으로 남겨요 (설정 > PC 연동)")
                    InfoLine("리더보드에 없는 점수대여도 등록할 수 있어요. 그때는 PC 로그나 직접 기록으로 판이 쌓여요.")
                    Button(onClick = { nav.navigate(Routes.REGISTER) }, modifier = Modifier.fillMaxWidth()) { Text("배틀태그 등록") }
                }
            }
        }
        if (entries.isNotEmpty()) {
            item { SectionTitle("최근 판 (PC)") }
            items(entries.take(50), key = { it.id }) { e -> MatchRow(e, cards) { openMatch(nav, e) } }
        }
        if (favorites.isNotEmpty()) {
            item { SectionTitle("즐겨찾기") }
            items(favorites, key = { it.id }) { f -> FavoriteRow(f) { nav.navigate(Routes.player(f.id)) } }
        }
    }
}

/** PC 로그가 붙은 판은 상세(보드·로비)로, 아니면 영웅·등수 입력 시트로. */
fun openMatch(nav: NavHostController, e: MatchEntry) {
    if (e.pc != null) nav.navigate(Routes.match(e.id)) else PendingEntry.matchId.value = e.id
}

@Composable
private fun Bullet(text: String) {
    Row {
        Text("·", color = Hs.Gold, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 8.dp))
        Text(text, color = Hs.Text, fontSize = 14.sp)
    }
}

@Composable
private fun ProfileCard(p: TrackedPlayer, history: List<Sample>, mine: List<MatchEntry> = emptyList()) {
    val ctx = LocalContext.current
    val snap by produceState<LbSnapshot?>(null, p.board) { value = LeaderboardRepository.get(ctx).cached(p.boardKey) }
    // 리더보드 밖이면 HDT 가 남긴 마지막 판의 MMR 을 보여 준다
    val season = remember(mine) { currentSeason(mmrSeries(mine)) }
    val mmr = season.lastOrNull()?.second
    val shown = if (p.onBoard) p.rating else mmr ?: p.rating
    HsCard(Modifier.padding(top = 8.dp)) {
        Column {
            Text(p.display, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            InfoLine(listOfNotNull(p.boardKey.label, p.season).joinToString(" · "))
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(fmtInt(shown), fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Hs.Gold, maxLines = 1)
                Spacer(Modifier.width(6.dp))
                Text(if (!p.onBoard && mmr != null) "MMR" else "점", color = Hs.Muted, modifier = Modifier.padding(bottom = 7.dp))
                Spacer(Modifier.weight(1f))
                // 오늘 변화: 점수가 달린 판 기록의 합이 기준, 없으면 이력으로.
                val allMatches by com.hsbg.tracker.data.MatchStore.get(ctx).entries.collectAsState()
                val mid = localMidnightSec()
                val todayMatches = allMatches.filter { it.playerId == p.id && it.time >= mid && it.delta != null }
                val td = if (todayMatches.isNotEmpty()) todayMatches.sumOf { it.delta!! } else todayDelta(history, p.seasonId)
                Column(horizontalAlignment = Alignment.End) {
                    DeltaText(td, fontSize = 18.sp)
                    Text("오늘", fontSize = 11.sp, color = Hs.Muted)
                }
            }
            Text(
                if (p.onBoard && p.rank != null) "${fmtInt(p.rank)}위"
                else "리더보드 밖" + (snap?.cutoff?.let { " · 컷 ${fmtInt(it)}점" } ?: "") + if (mmr != null) " · PC 기록 기준" else "",
                fontSize = 14.sp, color = if (p.onBoard) Hs.Text else Hs.Muted, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                val high = if (p.onBoard) p.seasonHigh else season.maxOfOrNull { it.second } ?: p.seasonHigh
                val lastGame = mine.maxOfOrNull { it.time } ?: 0L
                StatCell(fmtInt(high), "시즌 최고", Modifier.weight(1f))
                StatCell(relTime(maxOf(p.changedAt, lastGame)), "마지막 판", Modifier.weight(1f))
                StatCell(relTime(p.checkedAt), "마지막 확인", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HistorySection(p: TrackedPlayer, history: List<Sample>, busy: Boolean = false, onRefresh: () -> Unit = {}) {
    var byRank by rememberSaveable { mutableStateOf(false) }
    val h = history.filter { p.seasonId == 0 || it.season == p.seasonId }
    SectionTitle("점수 그래프", trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChoiceChips(listOf(false to "점수", true to "순위"), byRank, { byRank = it })
            RefreshButton(busy, onRefresh)
        }
    })
    HistoryChart(h, byRank)
    InfoLine("리더보드를 확인할 때마다 한 점씩 쌓여요.", Modifier.padding(top = 4.dp))
}

/** 점수(또는 순위) 이력 그래프. 플레이어 화면과 함께 쓴다. */
@Composable
fun HistoryChart(h: List<Sample>, byRank: Boolean, modifier: Modifier = Modifier) {
    val t0 = h.firstOrNull()?.t ?: 0L
    LineChart(
        points = h.map { (it.t - t0).toFloat() to (if (byRank) it.rank else it.rating).toFloat() },
        modifier = modifier.fillMaxWidth().height(180.dp),
        invertY = byRank,
        yLabel = { if (byRank) "${fmtInt(it.toInt())}위" else fmtInt(it.toInt()) },
        xLabel = { chartTime(t0 + it.toLong()) },
    )
}

@Composable
private fun StatsSection(mine: List<MatchEntry>, cards: CardIndex?) {
    val stats = remember(mine) { MatchStore.stats(mine) }
    val mid = localMidnightSec()
    val today = mine.filter { it.time >= mid }.sumOf { it.games }
    SectionTitle("내 통계")
    HsCard {
        Column {
            // 평균·TOP4·우승률은 등수가 있는 판만으로 계산한다 (분석가 페르소나: 표본 수를 함께)
            Row(Modifier.fillMaxWidth()) {
                StatCell(fmtInt(stats.withPlacement), "등수 있는 판", Modifier.weight(1f))
                StatCell(fmtAvg(stats.avgPlacement), "평균 등수", Modifier.weight(1f))
                StatCell(fmtPct(stats.top4Rate), "TOP4", Modifier.weight(1f))
                StatCell(fmtPct(stats.winRate), "1위율", Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                // 점수 합계는 시즌을 넘어 더하면 의미가 없다. 이번 시즌 MMR 변화(HDT)를 우선한다.
                val season = remember(mine) { currentSeason(mmrSeries(mine)) }
                val seasonDelta = if (season.size >= 2) season.last().second - (mine.filter { it.after != null && it.time >= season.first().first }
                    .minByOrNull { it.time }?.before ?: season.first().second) else null
                val shownDelta = seasonDelta ?: stats.deltaSum.takeIf { mine.any { it.delta != null } }
                if (shownDelta != null) {
                    StatCell(
                        fmtSigned(shownDelta), if (seasonDelta != null) "이번 시즌 MMR" else "점수 합계", Modifier.weight(1f),
                        valueColor = if (shownDelta > 0) Hs.Up else if (shownDelta < 0) Hs.Down else Hs.Text,
                    )
                }
                StatCell(fmtInt(today), "오늘 판", Modifier.weight(1f))
                StatCell(fmtInt(stats.games), "전체 판", Modifier.weight(1f))
            }
            if (stats.byHero.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("많이 고른 영웅", fontSize = 13.sp, color = Hs.Muted)
                stats.byHero.take(5).forEach { r ->
                    val c = cards?.byId?.get(r.heroId)
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        HeroPortrait(c?.portrait, 36.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(c?.name ?: "#${r.heroId}", Modifier.weight(1f), fontSize = 14.sp)
                        Text("${r.games}판", color = Hs.Muted, fontSize = 13.sp)
                        Spacer(Modifier.width(12.dp))
                        Text("평균 ${fmtAvg(r.avgPlacement)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else if (stats.games > 0) {
                Spacer(Modifier.height(8.dp))
                InfoLine("판을 눌러 영웅과 등수를 남기면 평균 등수가 계산돼요.")
            }
        }
    }
}

@Composable
fun MatchRow(e: MatchEntry, cards: CardIndex?, onClick: () -> Unit = { PendingEntry.matchId.value = e.id }) {
    val hero = e.heroId?.let { cards?.byId?.get(it) }
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .background(Hs.Surface, shape)
            .then(if (e.askInput) Modifier.border(BorderStroke(1.dp, Hs.Gold.copy(alpha = 0.6f)), shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 등수 색 띠 (op.gg 페르소나): 1등 금색, 2~4등 초록, 5~8등 빨강
        Box(
            Modifier.width(4.dp).height(40.dp)
                .background(e.placement?.let { Hs.placeColor(it) } ?: Hs.Line, RoundedCornerShape(2.dp)),
        )
        Spacer(Modifier.width(8.dp))
        if (hero != null) {
            HeroPortrait(hero.portrait, 40.dp)
        } else {
            Box(
                Modifier.size(40.dp).border(1.dp, Hs.Gold.copy(alpha = 0.6f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) { Text("영웅\n입력", fontSize = 9.sp, color = Hs.Gold, lineHeight = 10.sp) }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                hero?.name ?: when { e.pc?.hdtOnly == true -> "영웅 기록 없음"; e.auto -> "자동 기록"; else -> "직접 기록" },
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            val range = if (e.before != null && e.after != null) "${fmtInt(e.before)} → ${fmtInt(e.after)}" else null
            InfoLine(listOfNotNull(relTime(e.time), range, if (e.games > 1) "${e.games}판" else null).joinToString(" · "), maxLines = 1)
            e.pc?.let { g ->
                val raceName = cards?.tribeById?.values?.associate { it.race to it.name }.orEmpty()
                InfoLine(listOfNotNull(
                    "${g.rounds}라운드".takeIf { g.rounds > 0 },
                    g.tribes.joinToString("·") { raceName[it] ?: it.lowercase() }.ifBlank { null },
                ).joinToString(" · "), maxLines = 1)
            }
        }
        if (e.delta != null) {
            DeltaText(e.delta)
            Spacer(Modifier.width(10.dp))
        }
        PlacementChip(e.placement)
    }
}

@Composable
fun FavoriteRow(f: TrackedPlayer, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Hs.Surface, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Star, null, tint = Hs.Gold, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            InfoLine("${f.boardKey.label} · 변화 ${relTime(f.changedAt)}")
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(fmtInt(f.rating), fontWeight = FontWeight.Bold, color = Hs.Gold)
            Text(if (f.onBoard && f.rank != null) "${fmtInt(f.rank)}위" else "리더보드 밖", fontSize = 12.sp, color = Hs.Muted)
        }
    }
}
