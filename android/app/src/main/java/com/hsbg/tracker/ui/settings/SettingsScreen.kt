package com.hsbg.tracker.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import com.hsbg.tracker.Routes
import com.hsbg.tracker.data.AppPrefs
import com.hsbg.tracker.data.CardRepository
import com.hsbg.tracker.data.CardType
import com.hsbg.tracker.data.CardsState
import com.hsbg.tracker.data.MetaRepository
import com.hsbg.tracker.data.TrackStore
import com.hsbg.tracker.ingame.LiveWatchService
import com.hsbg.tracker.ingame.hasUsageStatsPermission
import com.hsbg.tracker.ingame.isHearthstoneInstalled
import com.hsbg.tracker.ingame.usageAccessSettingsIntent
import com.hsbg.tracker.ui.components.ChoiceChips
import com.hsbg.tracker.ui.components.HsCard
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.SectionTitle
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.components.relTime
import com.hsbg.tracker.ui.components.relTimeMs
import com.hsbg.tracker.ui.theme.Hs
import com.hsbg.tracker.work.Notifier
import com.hsbg.tracker.work.ScoreWatchWorker
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val prefs = remember { AppPrefs.get(ctx) }
    val pv by prefs.version.collectAsState()
    val store = remember { TrackStore.get(ctx) }
    val players by store.players.collectAsState()
    val cardsRepo = remember { CardRepository.get(ctx) }
    val cardsState by cardsRepo.state.collectAsState()
    val scope = rememberCoroutineScope()

    // 사용 기록 접근·알림 권한은 설정 앱에서 돌아올 때 다시 본다.
    var usageOk by remember { mutableStateOf(hasUsageStatsPermission(ctx)) }
    var notifyOk by remember { mutableStateOf(Notifier.canNotify(ctx)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                usageOk = hasUsageStatsPermission(ctx)
                notifyOk = Notifier.canNotify(ctx)
                LiveWatchService.sync(ctx)
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifyOk = it }
    fun ensureNotify() {
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.canNotify(ctx)) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    var cardProgress by remember { mutableStateOf<String?>(null) }
    var cardResult by remember { mutableStateOf<String?>(null) }
    var feedText by remember { mutableStateOf(prefs.feedUrl) }
    val hsInstalled = remember { isHearthstoneInstalled(ctx) }
    @Suppress("UNUSED_VARIABLE") val tick = pv // prefs 가 바뀌면 다시 그린다

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("설정", style = MaterialTheme.typography.titleLarge)

        PcSection(nav)

        // ---- 내 배틀태그
        SectionTitle("내 배틀태그")
        val me = players.filter { it.isMe }
        HsCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (me.isEmpty()) InfoLine("아직 등록하지 않았어요.")
                me.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.display, fontWeight = FontWeight.SemiBold)
                            InfoLine(p.boardKey.label + " · " + (if (p.onBoard) "${fmtInt(p.rank)}위 ${fmtInt(p.rating)}점" else "리더보드 밖"))
                        }
                        IconButton(onClick = { scope.launch { store.remove(p.id) } }) {
                            Icon(Icons.Filled.Delete, "삭제", tint = Hs.Muted)
                        }
                    }
                }
                OutlinedButton(onClick = { nav.navigate(Routes.REGISTER) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (me.isEmpty()) "배틀태그 등록" else "다른 리더보드 추가")
                }
                if (me.isNotEmpty()) InfoLine("삭제하면 점수 그래프 기록도 지워져요. 판 기록은 남아요.")
            }
        }

        // ---- 점수 확인
        SectionTitle("점수 확인")
        HsCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("확인 주기", fontWeight = FontWeight.SemiBold)
                ChoiceChips(
                    listOf(0 to "끔", 15 to "15분", 30 to "30분", 60 to "60분"),
                    prefs.watchIntervalMin,
                    { prefs.watchIntervalMin = it; ScoreWatchWorker.schedule(ctx) },
                )
                InfoLine("PC에서 하스스톤을 해도 이 주기로 점수 변화를 잡아 판으로 기록해요. 한 번에 보통 20~60 KB.")
                InfoLine("마지막 확인: ${relTime(prefs.lastCheckAt)}" + prefs.lastCheckMessage.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty())
                ToggleRow("점수가 바뀌면 알림", prefs.notifyScore) {
                    prefs.notifyScore = it
                    if (it) ensureNotify()
                }
                ToggleRow("즐겨찾기 점수 변화도 알림", prefs.notifyFavorites, enabled = prefs.notifyScore) {
                    prefs.notifyFavorites = it
                    if (it) ensureNotify()
                }
                if (prefs.notifyScore && !notifyOk) {
                    OutlinedButton(onClick = { ensureNotify() }, modifier = Modifier.fillMaxWidth()) { Text("알림 권한 허용") }
                }
                ToggleRow("모바일 데이터에서도 전체 리더보드 받기", prefs.fullScanOnMetered) { prefs.fullScanOnMetered = it }
                InfoLine("내 위치를 근처 페이지에서 못 찾을 때만 전체를 받아요. 시즌 말 최대 약 3 MB.")
            }
        }

        // ---- 실시간 감지
        SectionTitle("폰에서 하스스톤 할 때")
        HsCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ToggleRow("실시간 감지", prefs.liveWatch, enabled = usageOk || prefs.liveWatch) {
                    prefs.liveWatch = it
                    LiveWatchService.sync(ctx)
                    if (it) ensureNotify()
                }
                InfoLine("하스스톤을 닫거나 판 도중 6분마다 내 점수를 바로 확인해요. PC에서 하면 위의 주기 확인으로 충분해요.")
                if (!usageOk) {
                    InfoLine("하스스톤이 켜졌는지 알려면 '사용 기록 접근' 권한이 필요해요.")
                    OutlinedButton(onClick = { ctx.startActivity(usageAccessSettingsIntent()) }, modifier = Modifier.fillMaxWidth()) {
                        Text("사용 기록 접근 허용하러 가기")
                    }
                } else {
                    InfoLine("사용 기록 접근: 허용됨")
                }
                InfoLine(if (hsInstalled) "이 폰에 하스스톤이 설치돼 있어요." else "이 폰에서 하스스톤을 찾지 못했어요.")
            }
        }

        // ---- 데이터
        SectionTitle("데이터")
        HsCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val idx = (cardsState as? CardsState.Ready)?.index
                Text("카드 도감", fontWeight = FontWeight.SemiBold)
                if (idx != null) {
                    val f = idx.file
                    InfoLine(
                        "${fmtInt(f.cards.size)}장 · " +
                            listOf(CardType.HERO, CardType.MINION, CardType.TRINKET).joinToString(" · ") { t -> "${t.label} ${f.counts[t.key] ?: 0}" },
                    )
                    InfoLine(
                        "만든 때: " + (idx.generatedAt?.let { relTime(it.epochSecond) } ?: f.generatedAt) +
                            " · " + (if (f.generatedBy == "app") "앱에서 직접 갱신" else "앱에 들어 있던 스냅샷"),
                    )
                } else {
                    InfoLine("불러오는 중")
                }
                InfoLine("자동 갱신: 일주일마다 와이파이에서" + (prefs.lastCardRefresh.takeIf { it > 0 }?.let { " · 마지막 ${relTimeMs(it)}" }.orEmpty()))
                Button(
                    onClick = {
                        cardProgress = "시작"
                        cardResult = null
                        scope.launch {
                            val r = cardsRepo.refresh { cardProgress = it }
                            cardProgress = null
                            cardResult = r.fold(
                                { prefs.lastCardRefresh = System.currentTimeMillis(); "갱신 완료: ${fmtInt(it.file.cards.size)}장" },
                                { "갱신 실패: ${it.message}" },
                            )
                        }
                    },
                    enabled = cardProgress == null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(cardProgress?.let { "도감 갱신 중: $it" } ?: "도감 지금 갱신") }
                cardResult?.let { InfoLine(it) }

                Spacer(Modifier.height(4.dp))
                Text("메타 통계 (Firestone)", fontWeight = FontWeight.SemiBold)
                val metaTime = remember(pv) { MetaRepository.get(ctx).cacheTime("heroes-100-last-patch.json") }
                InfoLine("마지막으로 받은 때: " + (if (metaTime > 0) relTimeMs(metaTime) else "아직 없음") + " · 6시간마다 새로 받아요")

                Spacer(Modifier.height(4.dp))
                Text("수집기 피드 주소 (선택)", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = feedText, onValueChange = { feedText = it },
                    placeholder = { Text("https://raw.githubusercontent.com/<계정>/<저장소>/main/data/") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { prefs.feedUrl = feedText }, enabled = feedText.trim() != prefs.feedUrl) { Text("저장") }
                    if (prefs.feedUrl.isNotEmpty()) OutlinedButton(onClick = { feedText = ""; prefs.feedUrl = "" }) { Text("지우기") }
                }
                InfoLine("비워 두면 앱이 블리자드에서 직접 받아요. 저장소의 수집기를 GitHub Actions로 돌릴 때만 넣으면, 즐겨찾기하지 않은 사람의 점수 이력까지 볼 수 있어요.")
            }
        }

        // ---- 출처
        SectionTitle("출처")
        HsCard {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                InfoLine("카드·리더보드: 하스스톤 공식 사이트 (hearthstone.blizzard.com)")
                InfoLine("카드 ID·영웅 능력·황금 버전: HearthstoneJSON")
                InfoLine("메타 통계: Firestone (개인·비상업 이용)")
                InfoLine("블리자드 엔터테인먼트가 보증하거나 후원하는 앱이 아니에요. 카드 데이터와 이미지의 저작권은 블리자드에 있어요.")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp, color = if (enabled) Hs.Text else Hs.Faint)
        Switch(
            checked = checked, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(checkedThumbColor = Hs.Bg, checkedTrackColor = Hs.Gold),
        )
    }
}
