package com.hsbg.tracker.ui.codex

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.hsbg.tracker.Routes
import com.hsbg.tracker.data.Card
import com.hsbg.tracker.data.CardIndex
import com.hsbg.tracker.data.CardRepository
import com.hsbg.tracker.data.CardStat
import com.hsbg.tracker.data.CardType
import com.hsbg.tracker.data.CardsState
import com.hsbg.tracker.data.MetaRepository
import com.hsbg.tracker.ui.components.CardImage
import com.hsbg.tracker.ui.components.ChoiceChips
import com.hsbg.tracker.ui.components.ErrorBox
import com.hsbg.tracker.ui.components.HsCard
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.LoadingBox
import com.hsbg.tracker.ui.components.SectionTitle
import com.hsbg.tracker.ui.components.StatCell
import com.hsbg.tracker.ui.components.cardText
import com.hsbg.tracker.ui.components.fmtAvg
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.theme.Hs

/** 상세 화면 공용 상단 줄 (뒤로 + 제목). 메타 상세도 쓴다. */
@Composable
internal fun DetailTopBar(title: String, onBack: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().background(Hs.Bg).padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로", tint = Hs.Text) }
        Text(
            title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
internal fun LabelValue(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = Hs.Muted, fontSize = 13.sp, modifier = Modifier.width(72.dp))
        Text(value, color = Hs.Text, fontSize = 13.sp)
    }
}

@Composable
fun CardDetailScreen(nav: NavHostController, dbfId: Int) {
    val ctx = LocalContext.current
    val repo = remember { CardRepository.get(ctx) }
    val state by repo.state.collectAsState()
    LaunchedEffect(Unit) { repo.load() }
    Column(Modifier.fillMaxSize()) {
        val index = (state as? CardsState.Ready)?.index
        val card = index?.byId?.get(dbfId)
        DetailTopBar(card?.name ?: "카드", onBack = { nav.popBackStack() })
        when {
            state is CardsState.Loading -> LoadingBox()
            state is CardsState.Failed -> ErrorBox((state as CardsState.Failed).message)
            card == null -> ErrorBox("카드를 찾지 못했어요 (#$dbfId)")
            else -> CardDetailBody(nav, card, index)
        }
    }
}

@Composable
private fun CardDetailBody(nav: NavHostController, card: Card, index: CardIndex) {
    val type = card.cardType
    var golden by rememberSaveable(card.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        val big = if (golden) card.imageGold ?: card.image else card.image ?: card.cropImage
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            CardImage(
                big,
                Modifier.fillMaxWidth(if (card.image != null) 0.72f else 1f).heightIn(max = 380.dp),
                contentScale = ContentScale.Fit,
                description = card.name,
            )
        }
        if (card.imageGold != null) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                ChoiceChips(listOf(false to "일반", true to "황금"), golden, { golden = it })
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(card.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            listOfNotNull(
                type?.label,
                card.tier?.let { "${it}등급" },
                card.tribes.takeIf { it.isNotEmpty() }?.joinToString(", ") { index.tribeName(it) },
            ).joinToString(" · "),
            color = Hs.Muted, fontSize = 13.sp,
        )
        Spacer(Modifier.height(10.dp))

        val stats = buildList {
            card.attack?.let { add("$it" to "공격력") }
            card.health?.let { add("$it" to if (type == CardType.HERO) "생명력" else "생명력") }
            card.armor?.takeIf { it > 0 }?.let { add("$it" to "방어도") }
            card.cost?.takeIf { type != CardType.MINION && type != CardType.HERO }?.let { add("$it" to "비용") }
        }
        if (stats.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                stats.forEach { (v, l) -> StatCell(v, l) }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (card.text.isNotBlank()) {
            HsCard { Text(cardText(card.text), color = Hs.Muted, fontSize = 15.sp, lineHeight = 22.sp) }
        }

        card.golden?.let { g ->
            SectionTitle("황금 버전")
            HsCard {
                Column {
                    if (g.attack != null || g.health != null) {
                        Text("${g.attack ?: "-"} / ${g.health ?: "-"}", fontWeight = FontWeight.Bold, color = Hs.Gold)
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(cardText(g.text.orEmpty().ifBlank { "본문 없음" }), color = Hs.Muted, fontSize = 14.sp)
                }
            }
        }
        card.heroPower?.let { hp ->
            SectionTitle("영웅 능력")
            HsCard {
                Column {
                    Text(
                        listOfNotNull(hp.name, hp.cost?.let { "비용 $it" }).joinToString(" · "),
                        fontWeight = FontWeight.Bold, color = Hs.Gold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(cardText(hp.text.orEmpty()), color = Hs.Muted, fontSize = 14.sp)
                }
            }
        }
        card.buddy?.let { b ->
            SectionTitle("동료")
            HsCard {
                Column {
                    Text(
                        listOfNotNull(b.name, b.tier?.let { "${it}등급" }).joinToString(" · "),
                        fontWeight = FontWeight.Bold, color = Hs.Text,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(cardText(b.text.orEmpty()), color = Hs.Muted, fontSize = 14.sp)
                }
            }
        }

        SectionTitle("정보")
        LabelValue("모드", when { card.solos && card.duos -> "1인 · 듀오"; card.solos -> "1인 전용"; card.duos -> "듀오 전용"; else -> "알 수 없음" })
        card.inPool?.let { LabelValue("선술집 풀", if (it) "등장" else "생성 전용 (상점에 안 나옴)") }
        card.cardId?.let { LabelValue("카드 ID", "$it · #${card.id}") }

        if (type == CardType.HERO && card.cardId != null) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { nav.navigate(Routes.hero(card.cardId)) }, modifier = Modifier.fillMaxWidth()) {
                Text("메타에서 보기")
            }
        } else if (card.cardId != null) {
            CardStatSection(card)
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun CardStatSection(card: Card) {
    val ctx = LocalContext.current
    var stat by remember(card.id) { mutableStateOf<CardStat?>(null) }
    var loading by remember(card.id) { mutableStateOf(true) }
    var error by remember(card.id) { mutableStateOf<String?>(null) }
    var attempt by remember(card.id) { mutableStateOf(0) }
    LaunchedEffect(card.id, attempt) {
        loading = true
        error = null
        runCatching { MetaRepository.get(ctx).cardStats(100) }
            .onSuccess { m -> stat = card.cardId?.let { m[it] } }
            .onFailure { error = "통계를 받지 못했어요" }
        loading = false
    }
    SectionTitle("Firestone 통계")
    when {
        loading -> InfoLine("불러오는 중 (처음 한 번만 약 220 KB)")
        error != null -> ErrorBox(error!!, onRetry = { attempt++ })
        stat == null || stat!!.played == 0 -> InfoLine("통계 없음 (이번 패치에 기록이 없어요)")
        else -> {
            val s = stat!!
            val diff = s.impact
            HsCard {
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        StatCell(fmtAvg(s.avg), "플레이한 판 평균 등수", valueColor = Hs.Gold)
                        StatCell(fmtAvg(s.avgOther), "안 한 판")
                        StatCell(
                            (if (diff > 0) "+" else "") + "%.2f".format(diff), "차이",
                            valueColor = if (diff < 0) Hs.Up else Hs.Down,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    InfoLine("플레이 ${fmtInt(s.played)}회 · 이번 패치 · 전체 MMR · 등수는 낮을수록 좋아요")
                }
            }
        }
    }
}
