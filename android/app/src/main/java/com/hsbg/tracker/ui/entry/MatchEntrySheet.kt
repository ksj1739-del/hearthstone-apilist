package com.hsbg.tracker.ui.entry

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hsbg.tracker.data.Board
import com.hsbg.tracker.data.Card
import com.hsbg.tracker.data.Hangul
import com.hsbg.tracker.data.MatchEntry
import com.hsbg.tracker.data.MatchStore
import com.hsbg.tracker.data.TrackStore
import com.hsbg.tracker.data.nowSec
import com.hsbg.tracker.ui.components.ChoiceChips
import com.hsbg.tracker.ui.components.DeltaText
import com.hsbg.tracker.ui.components.HeroPortrait
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.components.relTime
import com.hsbg.tracker.ui.home.rememberCardIndex
import com.hsbg.tracker.ui.theme.Hs
import kotlinx.coroutines.launch

/**
 * 판 기록 시트. [matchId] 가 있으면 자동 기록에 영웅·등수를 채우고, 없으면 새 판을 직접 기록한다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatchEntrySheet(matchId: Long?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val matches = remember { MatchStore.get(ctx) }
    val store = remember { TrackStore.get(ctx) }
    val entries by matches.entries.collectAsState()
    val players by store.players.collectAsState()
    val cards = rememberCardIndex()
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val existing: MatchEntry? = matchId?.let { id -> entries.firstOrNull { it.id == id } }
    val meList = players.filter { it.isMe }

    var playerId by remember(existing) { mutableStateOf(existing?.playerId ?: meList.firstOrNull()?.id ?: "manual") }
    var heroId by remember(existing) { mutableStateOf(existing?.heroId) }
    var placement by remember(existing) { mutableStateOf(existing?.placement) }
    var games by remember(existing) { mutableIntStateOf(existing?.games ?: 1) }
    var note by remember(existing) { mutableStateOf(existing?.note.orEmpty()) }
    var beforeText by remember(existing) { mutableStateOf(existing?.before?.toString().orEmpty()) }
    var afterText by remember(existing) { mutableStateOf(existing?.after?.toString().orEmpty()) }
    var query by remember { mutableStateOf("") }
    var showAllHeroes by remember(existing) { mutableStateOf(existing?.heroId == null) }

    // 새 기록이면 이전 점수를 내 현재 점수로 채워 둔다.
    LaunchedEffect(playerId, existing) {
        if (existing == null && beforeText.isEmpty()) {
            players.firstOrNull { it.id == playerId }?.rating?.let { beforeText = it.toString() }
        }
    }

    val recentHeroIds = remember(entries) {
        entries.filter { it.playerId == playerId || meList.any { m -> m.id == it.playerId } }
            .mapNotNull { it.heroId }.distinct().take(8)
    }
    val heroes: List<Card> = remember(cards, query, recentHeroIds) {
        val all = cards?.heroes.orEmpty()
        val filtered = if (query.isBlank()) all else all.filter { Hangul.matches(it.name, query) }
        val recent = recentHeroIds.mapNotNull { id -> filtered.firstOrNull { it.id == id } }
        recent + filtered.filterNot { h -> recent.any { it.id == h.id } }
    }
    val selectedHero = heroId?.let { cards?.byId?.get(it) }

    fun save() {
        scope.launch {
            val before = beforeText.trim().toIntOrNull()
            val after = afterText.trim().toIntOrNull()
            val p = players.firstOrNull { it.id == playerId }
            if (existing != null) {
                matches.update(
                    existing.copy(
                        heroId = heroId, placement = placement, games = games.coerceIn(1, 5),
                        note = note.trim().ifEmpty { null },
                        before = if (existing.auto) existing.before else before,
                        after = if (existing.auto) existing.after else after,
                    ),
                )
            } else {
                matches.add(
                    MatchEntry(
                        playerId = playerId,
                        board = p?.board ?: Board.DEFAULT.id,
                        time = nowSec(),
                        before = before, after = after,
                        heroId = heroId, placement = placement, games = games.coerceIn(1, 5),
                        auto = false, note = note.trim().ifEmpty { null },
                        season = p?.seasonId ?: 0,
                    ),
                )
            }
            sheet.hide()
            onDismiss()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Hs.Surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (existing != null) "판 기록" else "판 직접 기록", style = MaterialTheme.typography.titleLarge)
            if (matchId != null && existing == null) {
                InfoLine("이 기록을 찾지 못했어요. 지워졌을 수 있어요. 새로 기록할 수 있어요.")
            }
            existing?.let { e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    InfoLine(relTime(e.time) + (if (e.before != null && e.after != null) " · ${fmtInt(e.before)} → ${fmtInt(e.after)}" else ""),
                        Modifier.weight(1f))
                    DeltaText(e.delta)
                }
            }
            if (existing == null && meList.size > 1) {
                ChoiceChips(meList.map { it.id to it.boardKey.label }, playerId, { playerId = it })
            }

            // ---- 영웅
            Text("영웅", fontWeight = FontWeight.SemiBold)
            if (selectedHero != null && !showAllHeroes) {
                Row(
                    Modifier.fillMaxWidth().background(Hs.Surface2, RoundedCornerShape(10.dp)).clickable { showAllHeroes = true }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HeroPortrait(selectedHero.portrait, 44.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(selectedHero.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text("바꾸기", color = Hs.Gold, fontSize = 13.sp)
                }
            } else {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    placeholder = { Text("영웅 이름 (초성 가능)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                if (cards == null) InfoLine("도감을 불러오는 중이에요.")
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(68.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(heroes, key = { it.id }) { h ->
                        val sel = h.id == heroId
                        Column(
                            Modifier.clip10()
                                .then(if (sel) Modifier.border(2.dp, Hs.Gold, RoundedCornerShape(10.dp)) else Modifier)
                                .clickable { heroId = h.id; showAllHeroes = false; query = "" }
                                .padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            HeroPortrait(h.portrait, 52.dp)
                            Text(h.name, fontSize = 10.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = 12.sp,
                                color = if (sel) Hs.Gold else Hs.Text)
                        }
                    }
                }
                if (recentHeroIds.isNotEmpty() && query.isBlank()) InfoLine("최근에 고른 영웅이 앞에 와요.")
            }

            // ---- 등수
            Text("등수", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                (1..8).forEach { n ->
                    val c = Hs.placeColor(n)
                    val sel = placement == n
                    Column(
                        Modifier.weight(1f).height(44.dp)
                            .background(if (sel) c else Color.Transparent, RoundedCornerShape(8.dp))
                            .border(1.5.dp, c, RoundedCornerShape(8.dp))
                            .clickable { placement = if (sel) null else n },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text("$n", fontWeight = FontWeight.Bold, color = if (sel) Hs.Bg else c, fontSize = 16.sp)
                    }
                }
            }

            // ---- 점수 (직접 기록일 때)
            if (existing == null || !existing.auto) {
                Text("점수 (선택)", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = beforeText, onValueChange = { beforeText = it.filter(Char::isDigit).take(6) },
                        label = { Text("이전 점수") }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    OutlinedTextField(
                        value = afterText, onValueChange = { afterText = it.filter(Char::isDigit).take(6) },
                        label = { Text("이후 점수") }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            }

            // ---- 판 수
            if (existing?.auto == true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("판 수", fontWeight = FontWeight.SemiBold)
                        InfoLine("확인 사이에 여러 판을 했으면 늘려 주세요.")
                    }
                    TextButton(onClick = { games = (games - 1).coerceAtLeast(1) }) { Text("−", fontSize = 20.sp) }
                    Text("$games", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { games = (games + 1).coerceAtMost(5) }) { Text("+", fontSize = 20.sp) }
                }
            }

            OutlinedTextField(
                value = note, onValueChange = { note = it.take(200) },
                label = { Text("메모 (선택)") }, modifier = Modifier.fillMaxWidth(), maxLines = 3,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (existing != null) {
                    OutlinedButton(
                        onClick = { scope.launch { matches.delete(existing.id); sheet.hide(); onDismiss() } },
                    ) { Text("삭제", color = Hs.Down) }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { scope.launch { sheet.hide(); onDismiss() } }) { Text("닫기") }
                Button(onClick = { save() }) { Text("저장") }
            }
        }
    }
}

private fun Modifier.clip10() = this.then(Modifier.background(Color.Transparent, RoundedCornerShape(10.dp)))
