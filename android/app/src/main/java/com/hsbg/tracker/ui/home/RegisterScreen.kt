package com.hsbg.tracker.ui.home

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.hsbg.tracker.data.Board
import com.hsbg.tracker.data.LbRow
import com.hsbg.tracker.data.LbSnapshot
import com.hsbg.tracker.data.LeaderboardRepository
import com.hsbg.tracker.data.Mode
import com.hsbg.tracker.data.Sample
import com.hsbg.tracker.data.TrackStore
import com.hsbg.tracker.data.TrackedPlayer
import com.hsbg.tracker.data.nowSec
import com.hsbg.tracker.ui.components.ChoiceChips
import com.hsbg.tracker.ui.components.ErrorBox
import com.hsbg.tracker.ui.components.HsCard
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.theme.Hs
import com.hsbg.tracker.work.Notifier
import kotlinx.coroutines.launch

/** "이름#1234" -> ("이름", "1234"). 태그가 없으면 null. */
fun splitBattleTag(input: String): Pair<String, String?> {
    val s = input.trim()
    val i = s.lastIndexOf('#')
    if (i <= 0) return s to null
    val tag = s.substring(i + 1).trim().takeIf { it.isNotEmpty() }
    return s.substring(0, i).trim() to tag
}

private sealed interface Lookup {
    data object Idle : Lookup
    data class Loading(val done: Int, val total: Int) : Lookup
    data class Done(val snap: LbSnapshot, val matches: List<LbRow>) : Lookup
    data class Error(val message: String) : Lookup
}

/** 리더보드 스냅샷을 쓰되, 없거나 오래됐으면(1시간) 다시 받는다. */
suspend fun loadFreshSnapshot(
    repo: LeaderboardRepository,
    board: Board,
    maxAgeSec: Long = 3600,
    onProgress: (Int, Int) -> Unit,
): LbSnapshot {
    val cached = repo.cached(board)
    if (cached != null && nowSec() - cached.fetchedAt < maxAgeSec) return cached
    return repo.refresh(board, onProgress = onProgress).getOrElse { e -> cached ?: throw e }
}

@Composable
fun RegisterScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { LeaderboardRepository.get(ctx) }
    val store = remember { TrackStore.get(ctx) }
    var input by remember { mutableStateOf("") }
    var board by remember { mutableStateOf(Board.DEFAULT) }
    var alsoDuo by remember { mutableStateOf(false) }
    var lookup by remember { mutableStateOf<Lookup>(Lookup.Idle) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        nav.popBackStack()
    }

    fun finish() {
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.canNotify(ctx)) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            nav.popBackStack()
        }
    }

    fun search() {
        val (name, _) = splitBattleTag(input)
        if (name.isBlank()) return
        lookup = Lookup.Loading(0, 0)
        scope.launch {
            lookup = runCatching {
                val snap = loadFreshSnapshot(repo, board) { d, t -> lookup = Lookup.Loading(d, t) }
                Lookup.Done(snap, snap.exact(name))
            }.getOrElse { Lookup.Error(it.message ?: "리더보드를 받지 못했어요") }
        }
    }

    /** 나로 등록한다. [row] 가 null 이면 리더보드 밖. */
    suspend fun registerOne(b: Board, name: String, tag: String?, row: LbRow?, snap: LbSnapshot?) {
        val existing = store.players.value.firstOrNull { it.isMe && it.board == b.id }
        val now = nowSec()
        val p = TrackedPlayer(
            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
            name = row?.name ?: name,
            tag = tag,
            board = b.id,
            isMe = true,
            seasonId = snap?.seasonId ?: 0,
            season = snap?.season,
            rank = row?.rank,
            rating = row?.rating,
            seasonHigh = row?.rating,
            onBoard = row != null,
            checkedAt = now,
            changedAt = if (row != null) now else 0,
            addedAt = existing?.addedAt ?: now,
        )
        store.upsert(p)
        if (row != null && snap != null) store.appendHistory(p.id, Sample(now, row.rank, row.rating, snap.seasonId))
    }

    fun save(row: LbRow?, snap: LbSnapshot) {
        val (name, tag) = splitBattleTag(input)
        saving = true
        saveError = null
        scope.launch {
            runCatching {
                registerOne(board, name, tag, row, snap)
                if (alsoDuo && board.mode == Mode.SOLO) {
                    val duo = Board(board.region, Mode.DUO)
                    val dsnap = runCatching { loadFreshSnapshot(repo, duo) { _, _ -> } }.getOrNull()
                    val drow = dsnap?.exact(row?.name ?: name)?.maxByOrNull { it.rating }
                    registerOne(duo, name, tag, drow, dsnap)
                }
            }.onFailure { saveError = it.message ?: "저장하지 못했어요" }
            saving = false
            if (saveError == null) finish()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") }
            Text("배틀태그 등록", style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { input = it; if (lookup !is Lookup.Loading) lookup = Lookup.Idle },
            label = { Text("배틀태그") },
            placeholder = { Text("이름#1234") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
        )
        InfoLine("리더보드에는 #숫자가 없어서 이름으로 찾아요. #숫자는 표시용으로만 저장해요.", Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(12.dp))
        Text("리더보드", fontSize = 13.sp, color = Hs.Muted)
        ChoiceChips(Board.ALL.map { it to it.label }, board, { board = it; lookup = Lookup.Idle }, Modifier.padding(top = 4.dp))
        if (board.mode == Mode.SOLO) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { alsoDuo = !alsoDuo }) {
                Checkbox(alsoDuo, { alsoDuo = it }, colors = CheckboxDefaults.colors(checkedColor = Hs.Gold))
                Text("듀오도 함께 등록", fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { search() },
            enabled = splitBattleTag(input).first.isNotBlank() && lookup !is Lookup.Loading,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("찾기") }

        Spacer(Modifier.height(16.dp))
        when (val l = lookup) {
            Lookup.Idle -> InfoLine("한국은 아시아 리더보드에 포함돼요.")
            is Lookup.Loading -> Column {
                if (l.total > 0) {
                    LinearProgressIndicator(progress = { l.done.toFloat() / l.total }, modifier = Modifier.fillMaxWidth(), color = Hs.Gold)
                    InfoLine("리더보드 받는 중 ${l.done}/${l.total} 페이지", Modifier.padding(top = 6.dp))
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Hs.Gold)
                    InfoLine("리더보드 받는 중", Modifier.padding(top = 6.dp))
                }
            }
            is Lookup.Error -> ErrorBox(l.message, onRetry = { search() })
            is Lookup.Done -> ResultSection(l, saving, onPick = { save(it, l.snap) }, onOffBoard = { save(null, l.snap) })
        }
        saveError?.let { ErrorBox(it) }
    }
}

@Composable
private fun ResultSection(l: Lookup.Done, saving: Boolean, onPick: (LbRow) -> Unit, onOffBoard: () -> Unit) {
    val snap = l.snap
    val info = listOfNotNull(snap.season, "${fmtInt(snap.totalSize)}명", snap.cutoff?.let { "컷 ${fmtInt(it)}점" }).joinToString(" · ")
    when (l.matches.size) {
        0 -> HsCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("리더보드에 없어요", style = MaterialTheme.typography.titleMedium)
                InfoLine("현재 ${info}. 리더보드에는 상위권만 나와요.")
                InfoLine("그래도 등록하면 판을 직접 기록할 수 있고, 나중에 리더보드에 오르면 자동으로 찾아요.")
                OutlinedButton(onClick = onOffBoard, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("그래도 등록") }
            }
        }
        1 -> HsCard {
            val r = l.matches.first()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("찾았어요", color = Hs.Muted, fontSize = 13.sp)
                CandidateLine(r)
                InfoLine(info)
                Button(onClick = { onPick(r) }, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("이 사람이 나예요") }
            }
        }
        else -> HsCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("같은 이름이 ${l.matches.size}명 있어요", style = MaterialTheme.typography.titleMedium)
                InfoLine("리더보드에는 #숫자가 없어서 구분이 안 돼요. 내 점수와 순위를 보고 골라 주세요. 이후에는 점수가 이어지는 쪽을 따라가요.")
                l.matches.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().background(Hs.Surface2, RoundedCornerShape(8.dp))
                            .clickable(enabled = !saving) { onPick(r) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { CandidateLine(r) }
                }
            }
        }
    }
}

@Composable
private fun CandidateLine(r: LbRow) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("${fmtInt(r.rank)}위", fontSize = 15.sp, color = Hs.Muted, modifier = Modifier.width(72.dp))
        Text(r.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text("${fmtInt(r.rating)}점", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Hs.Gold)
    }
}
