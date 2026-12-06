package com.hsbg.tracker.ui.meta

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.hsbg.tracker.Routes
import com.hsbg.tracker.data.AppPrefs
import com.hsbg.tracker.data.CompMeta
import com.hsbg.tracker.data.CompMetaRow
import com.hsbg.tracker.data.Hangul
import com.hsbg.tracker.data.HeroMeta
import com.hsbg.tracker.data.HeroMetaRow
import com.hsbg.tracker.data.MMR_OPTIONS
import com.hsbg.tracker.data.MetaPeriod
import com.hsbg.tracker.data.MetaRepository
import com.hsbg.tracker.data.mmrLabel
import com.hsbg.tracker.ui.components.CardImage
import com.hsbg.tracker.ui.components.ChoiceChips
import com.hsbg.tracker.ui.components.ErrorBox
import com.hsbg.tracker.ui.components.HeroPortrait
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.LoadingBox
import com.hsbg.tracker.ui.components.PlacementBars
import com.hsbg.tracker.ui.components.TierBadge
import com.hsbg.tracker.ui.components.fmtAvg
import com.hsbg.tracker.ui.components.fmtInt
import com.hsbg.tracker.ui.components.fmtPct
import com.hsbg.tracker.ui.components.relTimeMs
import com.hsbg.tracker.ui.theme.Hs
import java.time.Instant

/** 메타 화면들이 함께 쓰는 로딩 상태. */
internal sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String) : Load<Nothing>
}

internal fun errMsg(e: Throwable): String =
    "통계를 받지 못했어요" + (e.message?.takeIf { it.isNotBlank() }?.let { "\n($it)" } ?: "")

internal fun updatedLabel(t: Instant?): String = t?.let { relTimeMs(it.toEpochMilli()) + " 갱신" } ?: "갱신 시각 모름"

private val HERO_SORTS = listOf(0 to "평균 등수", 1 to "픽률", 2 to "1위율", 3 to "판수")

@Composable
fun MetaScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val prefs = remember { AppPrefs.get(ctx) }
    val pv by prefs.version.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val mmr = remember(pv) { prefs.metaMmr }
    val period = remember(pv) { MetaPeriod.of(prefs.metaPeriod) }

    Column(Modifier.fillMaxSize()) {
        TabRow(
            selectedTabIndex = tab,
            containerColor = Hs.Bg,
            contentColor = Hs.Gold,
            indicator = { pos ->
                if (tab < pos.size) TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[tab]), color = Hs.Gold)
            },
        ) {
            listOf("영웅", "조합").forEachIndexed { i, l ->
                Tab(
                    selected = tab == i, onClick = { tab = i },
                    text = { Text(l, fontWeight = FontWeight.SemiBold) },
                    selectedContentColor = Hs.Gold, unselectedContentColor = Hs.Muted,
                )
            }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ChoiceChips(MMR_OPTIONS, mmr, { prefs.metaMmr = it })
            if (tab == 0) {
                ChoiceChips(MetaPeriod.entries.map { it to it.label }, period, { prefs.metaPeriod = it.key })
            } else {
                InfoLine("조합 통계는 이번 패치 기준만 있어요", Modifier.padding(vertical = 6.dp))
            }
        }
        if (tab == 0) HeroList(nav, mmr, period) else CompList(nav, mmr)
    }
}

// ---------------------------------------------------------------- 영웅

@Composable
private fun HeroList(nav: NavHostController, mmr: Int, period: MetaPeriod) {
    val ctx = LocalContext.current
    val repo = remember { MetaRepository.get(ctx) }
    var state by remember { mutableStateOf<Load<HeroMeta>>(Load.Loading) }
    var reload by remember { mutableIntStateOf(0) }
    var force by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(mmr, period, reload) {
        if (state !is Load.Ok || force || (state as Load.Ok).value.let { it.mmr != mmr || it.period != period }) state = Load.Loading
        state = runCatching { repo.heroes(mmr, period, force) }.fold({ Load.Ok(it) }, { Load.Err(errMsg(it)) })
        force = false
    }

    when (val s = state) {
        is Load.Loading -> LoadingBox("Firestone 영웅 통계 받는 중")
        is Load.Err -> ErrorBox(s.message, onRetry = { reload++ })
        is Load.Ok -> {
            val meta = s.value
            val rows = remember(meta, query, sort) {
                val base = meta.rows.filter { query.isBlank() || Hangul.matches(it.name, query) }
                when (sort) {
                    1 -> base.sortedByDescending { it.pickRate ?: -1.0 }
                    2 -> base.sortedByDescending { it.first }
                    3 -> base.sortedByDescending { it.games }
                    else -> base.sortedWith(compareBy<HeroMetaRow> { it.lowSample }.thenBy { it.avg })
                }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "head") {
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                InfoLine(
                                    listOfNotNull(
                                        "표본 ${fmtInt(meta.totalGames)}판",
                                        mmrLabel(meta.mmr) + (meta.mmrFloor?.let { " (MMR ${fmtInt(it)}+)" } ?: ""),
                                        meta.period.label,
                                        updatedLabel(meta.updatedAt),
                                        "Firestone",
                                    ).joinToString(" · "),
                                )
                                InfoLine("트래커 사용자 표본이라 평균이 4.5보다 낮아요 (이 표본 평균 ${fmtAvg(meta.mean)})")
                            }
                            IconButton(onClick = { force = true; reload++ }) {
                                Icon(Icons.Filled.Refresh, "새로고침", tint = Hs.Muted)
                            }
                        }
                        SearchField(query, { query = it }, "영웅 검색 (초성 가능)")
                        ChoiceChips(HERO_SORTS, sort, { sort = it })
                        Spacer(Modifier.height(4.dp))
                    }
                }
                if (rows.isEmpty()) {
                    item(key = "empty") { InfoLine("맞는 영웅이 없어요", Modifier.padding(24.dp)) }
                }
                items(rows, key = { it.cardId }) { r ->
                    HeroRow(r) { nav.navigate(Routes.hero(r.cardId)) }
                    HorizontalDivider(color = Hs.Line, thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        }
    }
}

@Composable
internal fun SearchField(value: String, onChange: (String) -> Unit, hint: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        singleLine = true,
        placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Filled.Search, null, tint = Hs.Muted) },
        trailingIcon = { if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, "지우기") } },
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Hs.Gold, unfocusedBorderColor = Hs.Line),
    )
}

@Composable
private fun HeroRow(r: HeroMetaRow, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp)
            .alpha(if (r.lowSample) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TierBadge(r.tier)
        Spacer(Modifier.width(8.dp))
        HeroPortrait(r.card?.portrait, 44.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(r.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    "${fmtInt(r.games)}판",
                    r.pickRate?.let { "픽 ${fmtPct(it)}" },
                    "1위 ${"%.1f".format(r.first)}%",
                    if (r.lowSample) "표본 적음" else null,
                ).joinToString(" · "),
                fontSize = 11.sp, color = Hs.Muted, maxLines = 1,
            )
        }
        Spacer(Modifier.width(6.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(fmtAvg(r.avg), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Hs.Text)
            PlacementBars(r.dist, Modifier.width(96.dp), height = 18.dp)
        }
    }
}

// ---------------------------------------------------------------- 조합

@Composable
private fun CompList(nav: NavHostController, mmr: Int) {
    val ctx = LocalContext.current
    val repo = remember { MetaRepository.get(ctx) }
    var state by remember { mutableStateOf<Load<CompMeta>>(Load.Loading) }
    var reload by remember { mutableIntStateOf(0) }
    var force by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(mmr, reload) {
        if (state !is Load.Ok || force || (state as Load.Ok).value.mmr != mmr) state = Load.Loading
        state = runCatching { repo.comps(mmr, force) }.fold({ Load.Ok(it) }, { Load.Err(errMsg(it)) })
        force = false
    }

    when (val s = state) {
        is Load.Loading -> LoadingBox("Firestone 조합 통계 받는 중")
        is Load.Err -> ErrorBox(s.message, onRetry = { reload++ })
        is Load.Ok -> {
            val meta = s.value
            val rows = remember(meta, query) {
                meta.rows.filter { query.isBlank() || Hangul.matches(it.name, query) || it.core.any { c -> Hangul.matches(c.name, query) } }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "head") {
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            InfoLine(
                                "표본 ${fmtInt(meta.totalGames)}판 · ${mmrLabel(meta.mmr)} · 이번 패치 · ${updatedLabel(meta.updatedAt)} · Firestone",
                                Modifier.weight(1f),
                            )
                            IconButton(onClick = { force = true; reload++ }) {
                                Icon(Icons.Filled.Refresh, "새로고침", tint = Hs.Muted)
                            }
                        }
                        SearchField(query, { query = it }, "조합·핵심 카드 검색")
                    }
                }
                if (rows.isEmpty()) {
                    item(key = "empty") { InfoLine("맞는 조합이 없어요", Modifier.padding(24.dp)) }
                }
                items(rows, key = { it.id }) { r ->
                    CompRow(r) { nav.navigate(Routes.comp(r.id)) }
                    HorizontalDivider(color = Hs.Line, thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun CompRow(r: CompMetaRow, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp)
            .alpha(if (r.games < MetaRepository.MIN_GAMES) 0.5f else 1f),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            r.power?.let { TierBadge(it, size = 24.dp); Spacer(Modifier.width(8.dp)) }
            Column(Modifier.weight(1f)) {
                Text(r.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        r.difficulty?.let { "난이도 $it" },
                        "${fmtInt(r.games)}판",
                        "1위 ${fmtPct(r.firstRate)}",
                        "4등 안 ${fmtPct(r.top4Rate)}",
                    ).joinToString(" · "),
                    fontSize = 11.sp, color = Hs.Muted, maxLines = 1,
                )
            }
            Text(fmtAvg(r.avg), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        if (r.core.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                r.core.take(4).forEach { c ->
                    CardImage(
                        c.cropImage ?: c.image,
                        Modifier.size(width = 56.dp, height = 40.dp).clip(RoundedCornerShape(6.dp)),
                        contentScale = ContentScale.Crop,
                        description = c.name,
                    )
                }
                if (r.core.size > 4) Text("+${r.core.size - 4}", color = Hs.Muted, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterVertically))
            }
        }
    }
}
