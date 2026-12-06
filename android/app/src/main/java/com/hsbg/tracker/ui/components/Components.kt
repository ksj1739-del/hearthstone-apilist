package com.hsbg.tracker.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.hsbg.tracker.ui.theme.Hs
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

// ---------------------------------------------------------------- 포맷

private val NF = NumberFormat.getIntegerInstance(Locale.KOREA)
fun fmtInt(v: Int?): String = v?.let { NF.format(it) } ?: "—"
fun fmtAvg(v: Double?): String = v?.let { "%.2f".format(it) } ?: "—"
/** 0.452 → "45.2%" */
fun fmtPct(v: Double?): String = v?.let { "%.1f%%".format(it * 100) } ?: "—"
fun fmtSigned(v: Int?): String = when { v == null -> "—"; v > 0 -> "+${fmtInt(v)}"; else -> fmtInt(v) }

/** 유닉스 초 → "방금", "3분 전", "2시간 전", "3일 전" */
fun relTime(epochSec: Long): String {
    if (epochSec <= 0) return "없음"
    val d = System.currentTimeMillis() / 1000 - epochSec
    return when {
        d < 60 -> "방금"
        d < 3600 -> "${d / 60}분 전"
        d < 86400 -> "${d / 3600}시간 전"
        else -> "${d / 86400}일 전"
    }
}

fun relTimeMs(epochMs: Long) = relTime(epochMs / 1000)

/** 카드 본문의 <b>, <i> 를 굵게/기울임으로. 다른 태그는 지운다. */
fun cardText(html: String): AnnotatedString = buildAnnotatedString {
    var bold = 0
    var italic = 0
    val re = Regex("<(/?)([bi])>|<[^>]+>")
    var last = 0
    fun flush(s: String) {
        if (s.isEmpty()) return
        val start = length
        append(s)
        if (bold > 0) addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Hs.Text), start, length)
        if (italic > 0) addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
    }
    for (m in re.findAll(html)) {
        flush(html.substring(last, m.range.first))
        val close = m.groupValues[1] == "/"
        when (m.groupValues[2]) {
            "b" -> bold = max(0, bold + if (close) -1 else 1)
            "i" -> italic = max(0, italic + if (close) -1 else 1)
        }
        last = m.range.last + 1
    }
    flush(html.substring(last).replace("&nbsp;", " "))
}

// ---------------------------------------------------------------- 기본 블록

@Composable
fun CardImage(url: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Fit, description: String? = null) {
    if (url.isNullOrBlank()) {
        Box(modifier.background(Hs.Surface2, RoundedCornerShape(6.dp)))
    } else {
        // 로딩 중·실패를 빈 칸이 아니라 어두운 판으로 보여 준다.
        val ph = androidx.compose.ui.graphics.painter.ColorPainter(Hs.Surface2)
        AsyncImage(
            model = url, contentDescription = description, modifier = modifier, contentScale = contentScale,
            placeholder = ph, error = ph,
        )
    }
}

/** 영웅 초상: 잘린 그림을 둥글게. */
@Composable
fun HeroPortrait(url: String?, size: Dp = 44.dp, modifier: Modifier = Modifier) {
    CardImage(
        url, modifier.size(size).clip(RoundedCornerShape(size / 4)).background(Hs.Surface2),
        contentScale = ContentScale.Crop,
    )
}

@Composable
fun TierBadge(tier: String, modifier: Modifier = Modifier, size: Dp = 28.dp) {
    Box(
        modifier.size(size).background(Hs.tierColor(tier).copy(alpha = 0.18f), RoundedCornerShape(6.dp))
            .border(1.dp, Hs.tierColor(tier), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) { Text(tier, color = Hs.tierColor(tier), fontWeight = FontWeight.Bold, fontSize = (size.value * 0.5f).sp) }
}

@Composable
fun TavernTierPip(tier: Int?, modifier: Modifier = Modifier) {
    if (tier == null) return
    Box(
        modifier.size(22.dp).background(Hs.tavernTierColor(tier), RoundedCornerShape(11.dp)),
        contentAlignment = Alignment.Center,
    ) { Text("$tier", color = Color(0xFF1A1410), fontWeight = FontWeight.Bold, fontSize = 12.sp) }
}

@Composable
fun DeltaText(delta: Int?, modifier: Modifier = Modifier, fontSize: androidx.compose.ui.unit.TextUnit = 14.sp) {
    val c = when { delta == null || delta == 0 -> Hs.Muted; delta > 0 -> Hs.Up; else -> Hs.Down }
    Text(fmtSigned(delta), color = c, fontWeight = FontWeight.SemiBold, fontSize = fontSize, modifier = modifier)
}

@Composable
fun PlacementChip(place: Int?, modifier: Modifier = Modifier) {
    val c = place?.let { Hs.placeColor(it) } ?: Hs.Faint
    Box(
        modifier.size(30.dp).border(1.5.dp, c, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) { Text(place?.let { "${it}등" } ?: "?", color = c, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
}

/** 1~8등 분포 막대 8개 (값 합 100). 작게 쓰면 목록, 크게 쓰면 상세. */
@Composable
fun PlacementBars(dist: List<Double>, modifier: Modifier = Modifier, height: Dp = 22.dp, showLabels: Boolean = false) {
    val maxV = (dist.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
    Column(modifier) {
        Row(Modifier.height(height), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            dist.forEachIndexed { i, v ->
                Box(
                    Modifier.weight(1f).fillMaxHeight((v / maxV).toFloat().coerceIn(0.04f, 1f))
                        .background(Hs.placeColor(i + 1), RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)),
                )
            }
        }
        if (showLabels) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                dist.forEachIndexed { i, v ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${i + 1}", fontSize = 10.sp, color = Hs.Muted)
                        Text("%.0f".format(v), fontSize = 10.sp, color = Hs.Faint)
                    }
                }
            }
        }
    }
}

/** 단순 꺾은선 그래프. [points] 는 (x, y). y 축은 자동 범위, [invertY] 면 위가 작은 값(순위). */
@Composable
fun LineChart(
    points: List<Pair<Float, Float>>,
    modifier: Modifier = Modifier,
    color: Color = Hs.Gold,
    invertY: Boolean = false,
    baseline: Float? = null,
    yLabel: (Float) -> String = { "%.0f".format(it) },
    xLabel: ((Float) -> String)? = null,
) {
    if (points.size < 2) {
        Box(modifier.background(Hs.Surface, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            Text("기록이 쌓이면 그래프가 보여요", color = Hs.Faint, fontSize = 12.sp)
        }
        return
    }
    val minX = points.minOf { it.first }; val maxX = points.maxOf { it.first }
    var minY = points.minOf { it.second }; var maxY = points.maxOf { it.second }
    baseline?.let { minY = min(minY, it); maxY = max(maxY, it) }
    if (maxY - minY < 1e-3f) { minY -= 1f; maxY += 1f }
    val pad = (maxY - minY) * 0.08f
    minY -= pad; maxY += pad
    Column(modifier) {
        Row(Modifier.weight(1f)) {
            Column(Modifier.width(44.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                Text(yLabel(if (invertY) minY else maxY), fontSize = 10.sp, color = Hs.Faint)
                Text(yLabel(if (invertY) maxY else minY), fontSize = 10.sp, color = Hs.Faint)
            }
            Canvas(Modifier.weight(1f).fillMaxHeight()) {
                fun px(x: Float) = if (maxX == minX) size.width / 2 else (x - minX) / (maxX - minX) * size.width
                fun py(y: Float): Float {
                    val t = (y - minY) / (maxY - minY)
                    return if (invertY) t * size.height else (1 - t) * size.height
                }
                baseline?.let {
                    drawLine(Hs.Line, Offset(0f, py(it)), Offset(size.width, py(it)), strokeWidth = 2f)
                }
                val path = Path()
                points.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(px(x), py(y)) else path.lineTo(px(x), py(y)) }
                drawPath(path, color, style = Stroke(width = 4f))
                val (lx, ly) = points.last()
                drawCircle(color, 7f, Offset(px(lx), py(ly)))
            }
        }
        if (xLabel != null) {
            Row(Modifier.fillMaxWidth().padding(start = 44.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(xLabel(minX), fontSize = 10.sp, color = Hs.Faint)
                Text(xLabel(maxX), fontSize = 10.sp, color = Hs.Faint)
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = Hs.Text, modifier = Modifier.weight(1f), maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        trailing?.invoke()
    }
}

/** 목록 위 기준·표본 줄 (HSReplay 벤치마킹: 기준과 표본을 숨기지 않는다). */
@Composable
fun InfoLine(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    Text(text, color = Hs.Muted, fontSize = 12.sp, modifier = modifier, maxLines = maxLines,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

@Composable
fun HsCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).let { if (onClick != null) it.clickable(onClick = onClick) else it },
        color = Hs.Surface,
        shape = RoundedCornerShape(12.dp),
    ) { Box(Modifier.padding(14.dp)) { content() } }
}

@Composable
fun EmptyState(title: String, body: String? = null, modifier: Modifier = Modifier, action: Pair<String, () -> Unit>? = null) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        body?.let { Spacer(Modifier.height(6.dp)); Text(it, color = Hs.Muted, fontSize = 13.sp, textAlign = TextAlign.Center) }
        action?.let { (label, f) -> Spacer(Modifier.height(16.dp)); Button(onClick = f) { Text(label) } }
    }
}

@Composable
fun LoadingBox(text: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = Hs.Gold)
        text?.let { Spacer(Modifier.height(10.dp)); Text(it, color = Hs.Muted, fontSize = 13.sp) }
    }
}

@Composable
fun ErrorBox(message: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = Hs.Down, fontSize = 13.sp, textAlign = TextAlign.Center)
        onRetry?.let { Spacer(Modifier.height(10.dp)); OutlinedButton(onClick = it) { Text("다시 시도") } }
    }
}

/** 가로 스크롤 선택 칩 줄. */
@Composable
fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (v, label) ->
            FilterChip(
                selected = v == selected,
                onClick = { onSelect(v) },
                label = { Text(label, fontSize = 13.sp, maxLines = 1, softWrap = false) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Hs.Gold.copy(alpha = 0.2f), selectedLabelColor = Hs.Gold,
                ),
            )
        }
    }
}

/** 큰 숫자 + 작은 설명 한 칸. */
@Composable
fun StatCell(value: String, label: String, modifier: Modifier = Modifier, valueColor: Color = Hs.Text) {
    Column(modifier) {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = valueColor, maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text(label, fontSize = 11.sp, color = Hs.Muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
