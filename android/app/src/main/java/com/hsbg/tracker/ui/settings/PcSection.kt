package com.hsbg.tracker.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.navigation.NavHostController
import com.hsbg.tracker.Routes
import com.hsbg.tracker.data.AppPrefs
import com.hsbg.tracker.data.PcSync
import com.hsbg.tracker.data.TrackStore
import com.hsbg.tracker.ui.components.HsCard
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.SectionTitle
import com.hsbg.tracker.ui.components.relTime
import com.hsbg.tracker.ui.theme.Hs
import kotlinx.coroutines.launch

/**
 * PC 연동: pc_agent/hs_bg_agent.py 가 하스스톤 로그로 만든 판 기록(영웅·등수·최종 보드·로비)을 받는다.
 * 같은 와이파이에서만 닿는다. 집 밖에서는 조용히 실패하고, 돌아오면 다음 확인 때 받는다.
 */
@Composable
fun PcSection(nav: NavHostController) {
    val ctx = LocalContext.current
    val prefs = remember { AppPrefs.get(ctx) }
    val pv by prefs.version.collectAsState()
    val players by TrackStore.get(ctx).players.collectAsState()
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(prefs.pcUrl) }
    var busy by remember { mutableStateOf(false) }
    @Suppress("UNUSED_VARIABLE") val tick = pv

    SectionTitle("PC 연동 (판 기록)")
    HsCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InfoLine(
                "PC 에이전트가 하스스톤 로그와 HDT 기록으로 판마다 영웅·등수·MMR·최종 보드·로비를 남겨요. " +
                    "등록한 배틀태그에 #숫자가 있으면 GitHub 에 올라간 기록을 어디서든 받아요. " +
                    "아래 주소는 같은 와이파이에서 더 빨리 받고 상대 이름까지 보고 싶을 때만 넣으세요 (선택).",
            )
            OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true,
                label = { Text("PC 연동 주소") }, placeholder = { Text("http://192.168.0.10:8765") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    enabled = !busy && text.isNotBlank(),
                    onClick = {
                        prefs.pcUrl = text
                        busy = true
                        scope.launch { PcSync.sync(ctx); busy = false }
                    },
                ) { Text("저장하고 받기") }
                if (prefs.pcUrl.isNotEmpty()) OutlinedButton(onClick = { text = ""; prefs.pcUrl = "" }) { Text("끄기") }
                if (busy) CircularProgressIndicator(strokeWidth = 2.dp, color = Hs.Gold)
            }
            if (prefs.lastPcMessage.isNotEmpty()) {
                val ok = !prefs.lastPcMessage.startsWith("연결 실패")
                Text(
                    prefs.lastPcMessage + if (ok && prefs.lastPcSync > 0) " · ${relTime(prefs.lastPcSync)}" else "",
                    color = if (ok) Hs.Text else Hs.Down, fontSize = 13.sp,
                )
            }
            // PC 로그에서 본 배틀태그 중 아직 '나'로 등록 안 한 것
            val mine = players.filter { it.isMe }.map { it.name.lowercase() }.toSet()
            val seen = prefs.pcPlayers.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val unregistered = seen.filter { PcSync.nameOf(it).lowercase() !in mine }
            if (unregistered.isNotEmpty()) {
                Text("PC 에서 본 배틀태그", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                unregistered.forEach { tag ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tag, Modifier.weight(1f), fontSize = 14.sp)
                        OutlinedButton(onClick = { nav.navigate(Routes.REGISTER) }) { Text("등록") }
                    }
                }
                InfoLine("등록한 배틀태그의 판만 '내 기록'에 모여요. 아무도 등록하지 않으면 모든 판을 보여 줘요.")
            }
        }
    }
}
