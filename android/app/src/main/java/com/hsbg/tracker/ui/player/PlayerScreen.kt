package com.hsbg.tracker.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.hsbg.tracker.data.Board
import com.hsbg.tracker.data.FeedClient
import com.hsbg.tracker.data.LbRow
import com.hsbg.tracker.data.LbSnapshot
import com.hsbg.tracker.data.LeaderboardRepository
import com.hsbg.tracker.data.Sample
import com.hsbg.tracker.data.ScoreChecker
import com.hsbg.tracker.data.TrackStore
import com.hsbg.tracker.data.TrackedPlayer
import com.hsbg.tracker.data.nowSec
import com.hsbg.tracker.ui.components.ChoiceChips
import com.hsbg.tracker.ui.components.HsCard
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.SectionTitle
import com.hsbg.tracker.ui.components.StatCell
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.components.relTime
import com.hsbg.tracker.ui.home.HistoryChart
import com.hsbg.tracker.ui.theme.Hs
import kotlinx.coroutines.launch
import kotlin.math.abs

private data class PastSeason(val seasonId: Int, val season: String?, val row: LbRow?, val error: String? = null)

@Composable
fun PlayerScreen(nav: NavHostController, id: String?, board: String?, name: String?) {
    val ctx = LocalContext.current
    val store = remember { TrackStore.get(ctx) }
    val repo = remember { LeaderboardRepository.get(ctx) }
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val players by store.players.collectAsState()
    val hv by store.historyVersion.collectAsState()

    val tracked: TrackedPlayer? = id?.let { i -> players.firstOrNull { it.id == i } }
        ?: if (board != null && name != null) Board.parse(board)?.let { b -> players.firstOrNull { it.board == b.id && it.name.equals(name, true) } } else null
    val b: Board = tracked?.boardKey ?: board?.let { Board.parse(it) } ?: Board.DEFAULT
    val pname: String = tracked?.name ?: name.orEmpty()

    val snap by produceState<LbSnapshot?>(null, b.id) { value = repo.cached(b) }
    val snapRow: LbRow? = remember(snap, pname, tracked?.rating) {
        val c = snap?.exact(pname).orEmpty()
        val r = tracked?.rating
        if (r == null) c.minByOrNull { it.rank } else c.minByOrNull { abs(it.rating - r) }
    }
    val seasonId = tracked?.seasonId?.takeIf { it != 0 } ?: snap?.seasonId ?: 0

    val local by produceState(emptyList<Sample>(), tracked?.id, hv) { value = tracked?.let { store.history(it.id) } ?: emptyList() }
    val feed by produceState(emptyList<Sample>(), b.id, pname, seasonId) {
        val fc = FeedClient.get(ctx)
        value = if (fc != null && seasonId != 0 && pname.isNotEmpty()) {
            runCatching {
                val series = fc.history(b, seasonId, pname)
                val target = tracked?.rating ?: snapRow?.rating
                (if (target == null) series.firstOrNull() else series.minByOrNull { s -> abs((s.lastOrNull()?.rating ?: 0) - target) }).orEmpty()
            }.getOrDefault(emptyList())
        } else emptyList()
    }
    val history = remember(local, feed, seasonId) {
        (local + feed).filter { seasonId == 0 || it.season == seasonId || it.season == 0 }
            .distinctBy { it.t }.sortedBy { it.t }
    }

    var checking by remember { mutableStateOf(false) }
    var past by remember { mutableStateOf<List<PastSeason>>(emptyList()) }
    var pastProgress by remember { mutableStateOf<String?>(null) }
    var byRank by rememberSaveable { mutableStateOf(false) }

    val rating = tracked?.rating ?: snapRow?.rating
    val rank = if (tracked != null) tracked.rank.takeIf { tracked.onBoard } else snapRow?.rank

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") }
                Column(Modifier.weight(1f)) {
                    Text(tracked?.display ?: pname, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    InfoLine(listOfNotNull(b.label, tracked?.season ?: snap?.season, if (tracked?.isMe == true) "나" else null).joinToString(" · "))
                }
                if (tracked?.isMe != true && pname.isNotEmpty()) {
                    val fav = tracked != null
                    IconButton(onClick = {
                        scope.launch {
                            if (tracked != null) store.remove(tracked.id)
                            else {
                                val now = nowSec()
                                store.upsert(
                                    TrackedPlayer(
                                        name = pname, board = b.id, isMe = false, seasonId = snap?.seasonId ?: 0, season = snap?.season,
                                        rank = snapRow?.rank, rating = snapRow?.rating, seasonHigh = snapRow?.rating,
                                        onBoard = snapRow != null, checkedAt = now, addedAt = now,
                                    ),
                                )
                            }
                        }
                    }) {
                        Icon(if (fav) Icons.Filled.Star else Icons.Outlined.StarOutline, if (fav) "즐겨찾기 해제" else "즐겨찾기",
                            tint = if (fav) Hs.Gold else Hs.Muted)
                    }
                }
            }

            HsCard(Modifier.padding(top = 8.dp)) {
                Column {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(fmtInt(rating), fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Hs.Gold)
                        Text(" 점", color = Hs.Muted, modifier = Modifier.padding(bottom = 6.dp))
                        Spacer(Modifier.weight(1f))
                        Text(rank?.let { "${fmtInt(it)}위" } ?: "리더보드 밖", fontSize = 18.sp,
                            color = if (rank != null) Hs.Text else Hs.Muted)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth()) {
                        StatCell(fmtInt(tracked?.seasonHigh ?: history.maxOfOrNull { it.rating }), "시즌 최고", Modifier.weight(1f))
                        StatCell(relTime(tracked?.changedAt ?: history.lastOrNull()?.t ?: 0), "마지막 변화", Modifier.weight(1f))
                        StatCell(relTime(tracked?.checkedAt ?: snap?.fetchedAt ?: 0), "확인", Modifier.weight(1f))
                    }
                    if (tracked != null) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                checking = true
                                scope.launch {
                                    val s = runCatching { ScoreChecker.check(ctx, manual = true, only = listOf(tracked.id)) }
                                    checking = false
                                    snack.showSnackbar(s.getOrNull()?.let { r ->
                                        if (r.notFound.isNotEmpty()) "리더보드에서 찾지 못했어요" else r.message
                                    } ?: "확인 실패: ${s.exceptionOrNull()?.message}")
                                }
                            },
                            enabled = !checking,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (checking) "확인 중" else "지금 확인") }
                    }
                }
            }

            SectionTitle("점수 그래프", trailing = {
                ChoiceChips(listOf(false to "점수", true to "순위"), byRank, { byRank = it })
            })
            if (history.size < 2) {
                HsCard {
                    Column {
                        Text("아직 기록이 없어요", fontWeight = FontWeight.SemiBold)
                        InfoLine(
                            if (tracked == null) "즐겨찾기하면 이때부터 점수 변화를 기록해요."
                            else "점수가 바뀔 때마다 한 점씩 쌓여요.",
                        )
                    }
                }
            } else {
                HistoryChart(history, byRank)
                InfoLine(
                    "${history.size}개 기록" + if (feed.isNotEmpty()) " · 피드 이력 포함" else "",
                    Modifier.padding(top = 4.dp),
                )
            }

            SectionTitle("지난 시즌")
            if (past.isEmpty() && pastProgress == null) {
                OutlinedButton(
                    onClick = {
                        val cur = snap?.seasonId ?: tracked?.seasonId?.takeIf { it != 0 }
                        if (cur == null || pname.isEmpty()) return@OutlinedButton
                        scope.launch {
                            val out = mutableListOf<PastSeason>()
                            for (d in 1..3) {
                                val sid = cur - d
                                if (sid <= 0) break
                                pastProgress = "${d}번째 지난 시즌 확인 중"
                                val r = runCatching {
                                    repo.cached(b, sid) ?: repo.refresh(b, sid) { done, total ->
                                        pastProgress = "${d}번째 지난 시즌 $done/$total 페이지"
                                    }.getOrThrow()
                                }
                                val s = r.getOrNull()
                                out += if (s == null) PastSeason(sid, null, null, r.exceptionOrNull()?.message ?: "받지 못했어요")
                                else PastSeason(sid, s.season, s.exact(pname).minByOrNull { it.rank })
                                past = out.toList()
                            }
                            pastProgress = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("지난 시즌 기록 찾기") }
                InfoLine("지난 3개 시즌의 최종 리더보드에서 같은 이름을 찾아요. 시즌당 최대 약 3 MB.", Modifier.padding(top = 4.dp))
            }
            pastProgress?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = Hs.Gold)
                InfoLine(it, Modifier.padding(top = 4.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                past.forEach { ps ->
                    HsCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(ps.season ?: "시즌 #${ps.seasonId}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            when {
                                ps.error != null -> Text(ps.error, color = Hs.Down, fontSize = 12.sp)
                                ps.row == null -> Text("없음", color = Hs.Muted)
                                else -> {
                                    Text("${fmtInt(ps.row.rank)}위", color = Hs.Text)
                                    Spacer(Modifier.width(12.dp))
                                    Text("${fmtInt(ps.row.rating)}점", color = Hs.Gold, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
            if (tracked == null && snapRow == null && snap != null) {
                Spacer(Modifier.height(12.dp))
                InfoLine("현재 리더보드에서 이 이름을 찾지 못했어요.")
            }
            Spacer(Modifier.height(24.dp))
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }
}

