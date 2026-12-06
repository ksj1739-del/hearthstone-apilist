package com.hsbg.tracker.ui.leaderboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.hsbg.tracker.Routes
import com.hsbg.tracker.data.AppPrefs
import com.hsbg.tracker.data.Board
import com.hsbg.tracker.data.LbRow
import com.hsbg.tracker.data.LbSnapshot
import com.hsbg.tracker.data.LeaderboardRepository
import com.hsbg.tracker.data.TrackStore
import com.hsbg.tracker.data.TrackedPlayer
import com.hsbg.tracker.data.nowSec
import com.hsbg.tracker.ui.components.ChoiceChips
import com.hsbg.tracker.ui.components.EmptyState
import com.hsbg.tracker.ui.components.ErrorBox
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.components.relTime
import com.hsbg.tracker.ui.theme.Hs
import kotlinx.coroutines.launch

private sealed interface LbItem {
    val key: String
    data class RowItem(val row: LbRow) : LbItem { override val key get() = "r${row.rank}" }
    data class Cut(val rank: Int) : LbItem { override val key get() = "c$rank" }
}

private val CUTS = listOf(100, 500, 1000)

/** 즐겨찾기 토글. 추적 중이면 지우고, 아니면 리더보드 줄로 새로 만든다. */
suspend fun toggleFavorite(store: TrackStore, board: Board, row: LbRow, snap: LbSnapshot?) {
    val existing = store.find(board, row.name)
    if (existing != null) {
        if (!existing.isMe) store.remove(existing.id)
        return
    }
    val now = nowSec()
    store.upsert(
        TrackedPlayer(
            name = row.name, board = board.id, isMe = false,
            seasonId = snap?.seasonId ?: 0, season = snap?.season,
            rank = row.rank, rating = row.rating, seasonHigh = row.rating, onBoard = true,
            checkedAt = now, addedAt = now,
        ),
    )
}

@Composable
fun LeaderboardScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val prefs = remember { AppPrefs.get(ctx) }
    val repo = remember { LeaderboardRepository.get(ctx) }
    val store = remember { TrackStore.get(ctx) }
    val scope = rememberCoroutineScope()
    val players by store.players.collectAsState()
    val snaps by repo.snapshots.collectAsState()

    var boardId by rememberSaveable { mutableStateOf(prefs.lastBoard) }
    val board = Board.parse(boardId) ?: Board.DEFAULT
    /** null = 현재 시즌 */
    var seasonSel by rememberSaveable(boardId) { mutableStateOf<Int?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loaded by remember(boardId, seasonSel) { mutableStateOf(false) }

    val current = snaps["${board.id}-current"]
    val snap = if (seasonSel == null) current else snaps["${board.id}-s$seasonSel"]

    fun refresh(force: Boolean) {
        if (progress != null) return
        error = null
        progress = 0 to 0
        scope.launch {
            val r = repo.refresh(board, seasonSel, preferFeed = !force) { d, t -> progress = d to t }
            r.exceptionOrNull()?.let { error = it.message ?: "리더보드를 받지 못했어요" }
            progress = null
        }
    }

    LaunchedEffect(boardId, seasonSel) {
        prefs.lastBoard = boardId
        val c = repo.cached(board, seasonSel)
        loaded = true
        // 처음 열면 자동으로 받는다 (시즌 초반은 몇 페이지뿐). 현재 시즌은 30분 넘었으면 다시.
        if (c == null || (seasonSel == null && nowSec() - c.fetchedAt > 30 * 60)) refresh(false)
    }

    val mine = players.filter { it.board == board.id }
    val meNames = mine.filter { it.isMe }.map { it.name.lowercase() }.toSet()
    val favNames = mine.filter { !it.isMe }.map { it.name.lowercase() }.toSet()

    val items: List<LbItem> = remember(snap, query) {
        val s = snap ?: return@remember emptyList()
        if (query.isNotBlank()) s.search(query).map { LbItem.RowItem(it) }
        else buildList {
            s.rows.forEach { r ->
                add(LbItem.RowItem(r))
                if (r.rank in CUTS && r.rank < s.rows.size) add(LbItem.Cut(r.rank))
            }
        }
    }
    val listState = rememberLazyListState()
    val myIndex = items.indexOfFirst { it is LbItem.RowItem && it.row.name.lowercase() in meNames }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("순위", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { refresh(true) }, enabled = progress == null) {
                        Icon(Icons.Filled.Refresh, "새로고침", tint = if (progress == null) Hs.Gold else Hs.Faint)
                    }
                }
                ChoiceChips(Board.ALL.map { it.id to it.label }, boardId, { boardId = it; query = "" })
                val sid = current?.seasonId
                if (sid != null && sid > 1) {
                    val opts = buildList<Pair<Int?, String>> {
                        add(null to (current.season ?: "현재 시즌"))
                        for (d in 1..3) if (sid - d > 0) {
                            val name = current.seasonNames[sid - d] ?: snaps["${board.id}-s${sid - d}"]?.season
                            add((sid - d) to (name ?: "지난 시즌 -$d"))
                        }
                    }
                    ChoiceChips(opts, seasonSel, { seasonSel = it }, Modifier.padding(top = 2.dp))
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    placeholder = { Text("이름 검색 (초성 가능)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                progress?.let { (d, t) ->
                    Spacer(Modifier.height(8.dp))
                    if (t > 0) LinearProgressIndicator(progress = { d.toFloat() / t }, Modifier.fillMaxWidth(), color = Hs.Gold)
                    else LinearProgressIndicator(Modifier.fillMaxWidth(), color = Hs.Gold)
                    InfoLine(if (t > 0) "리더보드 받는 중 $d/$t 페이지" else "리더보드 받는 중", Modifier.padding(top = 4.dp))
                }
                snap?.let { s ->
                    InfoLine(
                        listOfNotNull(
                            s.season, "${fmtInt(s.totalSize)}명", s.cutoff?.let { "컷 ${fmtInt(it)}점" },
                            relTime(s.fetchedAt), if (s.source == "feed") "피드" else "직접 받음",
                        ).joinToString(" · "),
                        Modifier.padding(vertical = 6.dp),
                    )
                }
                error?.let { ErrorBox(it, onRetry = { refresh(true) }) }
            }
            when {
                snap == null && progress == null && loaded && error == null ->
                    EmptyState("아직 받은 리더보드가 없어요", action = "받기" to { refresh(true) })
                snap != null && items.isEmpty() ->
                    EmptyState(if (query.isBlank()) "리더보드가 비어 있어요" else "'$query' 를 찾지 못했어요",
                        if (query.isBlank()) "시즌 초반에는 아직 아무도 없을 수 있어요." else "리더보드에는 상위권만 나와요.")
                else -> LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(items, key = { it.key }) { item ->
                        when (item) {
                            is LbItem.Cut -> CutDivider(item.rank)
                            is LbItem.RowItem -> {
                                val lname = item.row.name.lowercase()
                                val tracked = mine.firstOrNull { it.name.equals(item.row.name, true) }
                                LbRowView(
                                    row = item.row,
                                    isMe = lname in meNames,
                                    isFav = lname in favNames,
                                    onStar = { scope.launch { toggleFavorite(store, board, item.row, snap) } },
                                    onClick = {
                                        nav.navigate(if (tracked != null) Routes.player(tracked.id) else Routes.lbPlayer(board.id, item.row.name))
                                    },
                                )
                            }
                        }
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
        }
        if (myIndex >= 0) {
            ExtendedFloatingActionButton(
                onClick = { scope.launch { listState.animateScrollToItem((myIndex - 3).coerceAtLeast(0)) } },
                icon = { Icon(Icons.Filled.MyLocation, null) },
                text = { Text("내 위치로") },
                containerColor = Hs.Gold, contentColor = Hs.Bg,
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
    }
}

@Composable
private fun CutDivider(rank: Int) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), color = Hs.GoldDim)
        Text("  ${fmtInt(rank)}위 컷  ", fontSize = 11.sp, color = Hs.GoldDim)
        HorizontalDivider(Modifier.weight(1f), color = Hs.GoldDim)
    }
}

@Composable
private fun LbRowView(row: LbRow, isMe: Boolean, isFav: Boolean, onStar: () -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (isMe) Hs.Gold.copy(alpha = 0.14f) else Hs.Bg)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(fmtInt(row.rank), fontSize = 14.sp, color = if (row.rank <= 3) Hs.Gold else Hs.Muted, modifier = Modifier.width(56.dp))
        Text(
            row.name.ifEmpty { "(이름 없음)" },
            fontSize = 15.sp,
            fontWeight = if (isMe) FontWeight.Bold else FontWeight.Normal,
            color = if (isMe) Hs.Gold else Hs.Text,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        Text(fmtInt(row.rating), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Hs.Text)
        if (isMe) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Text("나", color = Hs.Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        } else {
            IconButton(onClick = onStar, enabled = row.name.isNotEmpty()) {
                Icon(if (isFav) Icons.Filled.Star else Icons.Outlined.StarOutline, if (isFav) "즐겨찾기 해제" else "즐겨찾기",
                    tint = if (isFav) Hs.Gold else Hs.Faint)
            }
        }
    }
}
