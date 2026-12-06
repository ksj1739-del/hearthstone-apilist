package com.hsbg.tracker.ui.codex

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.hsbg.tracker.Routes
import com.hsbg.tracker.data.Card
import com.hsbg.tracker.data.CardIndex
import com.hsbg.tracker.data.CardRepository
import com.hsbg.tracker.data.CardType
import com.hsbg.tracker.data.CardsState
import com.hsbg.tracker.data.Hangul
import com.hsbg.tracker.ui.components.CardImage
import com.hsbg.tracker.ui.components.ChoiceChips
import com.hsbg.tracker.ui.components.ErrorBox
import com.hsbg.tracker.ui.components.InfoLine
import com.hsbg.tracker.ui.components.LoadingBox
import com.hsbg.tracker.ui.components.TavernTierPip
import com.hsbg.tracker.ui.theme.Hs

/** 모드 필터: 0 전체, 1 1인, 2 듀오 */
private val MODE_OPTIONS = listOf(0 to "전체", 1 to "1인", 2 to "듀오")

private val TAG_RE = Regex("<[^>]+>")

@Composable
fun CodexScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val repo = remember { CardRepository.get(ctx) }
    val state by repo.state.collectAsState()
    LaunchedEffect(Unit) { repo.load() }
    when (val s = state) {
        is CardsState.Loading -> LoadingBox("도감 불러오는 중")
        is CardsState.Failed -> ErrorBox(s.message)
        is CardsState.Ready -> CodexContent(nav, s.index)
    }
}

@Composable
private fun CodexContent(nav: NavHostController, index: CardIndex) {
    var query by rememberSaveable { mutableStateOf("") }
    var typeKey by rememberSaveable { mutableStateOf(CardType.MINION.key) }
    var tier by rememberSaveable { mutableIntStateOf(0) }
    var tribe by rememberSaveable { mutableIntStateOf(0) }
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val type = CardType.of(typeKey) ?: CardType.MINION

    val counts = remember(index) { CardType.entries.associateWith { t -> index.ofType(t).size } }
    val ofType = remember(index, type) { index.ofType(type) }
    val tribesHere = remember(index, ofType) {
        ofType.flatMap { it.tribes }.distinct().filter { it in index.tribeById }.sortedBy { index.tribeName(it) }
    }
    val result = remember(ofType, query, tier, tribe, mode) {
        ofType.filter { c ->
            (query.isBlank() || Hangul.matches(c.name, query) || Hangul.normalize(c.text.replace(TAG_RE, "")).contains(Hangul.normalize(query))) &&
                (tier == 0 || c.tier == tier) &&
                (tribe == 0 || tribe in c.tribes) &&
                (mode == 0 || (mode == 1 && c.solos) || (mode == 2 && c.duos))
        }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            singleLine = true,
            placeholder = { Text("카드 이름·본문 검색 (초성 가능)") },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = Hs.Muted) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "지우기") }
            },
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Hs.Gold, unfocusedBorderColor = Hs.Line),
        )
        val selectedIdx = CardType.entries.indexOf(type)
        ScrollableTabRow(
            selectedTabIndex = selectedIdx,
            containerColor = Hs.Bg,
            contentColor = Hs.Gold,
            edgePadding = 8.dp,
            indicator = { pos ->
                if (selectedIdx < pos.size) {
                    TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(pos[selectedIdx]), color = Hs.Gold)
                }
            },
        ) {
            CardType.entries.forEachIndexed { i, t ->
                Tab(
                    selected = i == selectedIdx,
                    onClick = { typeKey = t.key; tier = 0; tribe = 0 },
                    text = { Text("${t.label} ${counts[t] ?: 0}", fontSize = 13.sp) },
                    selectedContentColor = Hs.Gold,
                    unselectedContentColor = Hs.Muted,
                )
            }
        }
        Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Spacer(Modifier.height(6.dp))
            if (type == CardType.MINION) {
                ChoiceChips(listOf(0 to "전체 등급") + (1..7).map { it to "${it}등급" }, tier, { tier = it })
            }
            if (tribesHere.isNotEmpty()) {
                ChoiceChips(listOf(0 to "모든 종족") + tribesHere.map { it to index.tribeName(it) }, tribe, { tribe = it })
            }
            ChoiceChips(MODE_OPTIONS, mode, { mode = it })
            InfoLine("${result.size}장", Modifier.padding(vertical = 4.dp))
        }
        if (result.isEmpty()) {
            Text(
                "조건에 맞는 카드가 없어요",
                color = Hs.Muted, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(32.dp),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(110.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(result, key = { it.id }) { c -> CardTile(c) { nav.navigate(Routes.card(c.id)) } }
            }
        }
    }
}

@Composable
internal fun CardTile(c: Card, onClick: () -> Unit) {
    val full = c.image != null && (c.type == CardType.MINION.key || c.type == CardType.HERO.key)
    Column(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            CardImage(
                url = if (full) c.image else c.thumb,
                modifier = Modifier.fillMaxWidth().aspectRatio(if (full) 0.75f else 1.2f)
                    .clip(RoundedCornerShape(6.dp)).background(Hs.Surface),
                contentScale = if (full) ContentScale.Fit else ContentScale.Crop,
                description = c.name,
            )
            if (c.type == CardType.MINION.key && !full) {
                TavernTierPip(c.tier, Modifier.align(Alignment.TopStart).padding(2.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (c.type == CardType.MINION.key && full) {
                Text(
                    "${c.tier ?: "-"}등급 · ${c.name}", fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, color = Hs.Text,
                )
            } else {
                Text(
                    c.name, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, color = Hs.Text,
                )
            }
        }
    }
}
