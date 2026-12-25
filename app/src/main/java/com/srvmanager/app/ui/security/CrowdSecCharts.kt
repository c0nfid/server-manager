package com.srvmanager.app.ui.security

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.srvmanager.app.crowdsec.CountEntry
import com.srvmanager.app.crowdsec.NftDrops
import com.srvmanager.app.crowdsec.TimelinePoint
import com.srvmanager.app.ui.common.SectionCard
import com.srvmanager.app.ui.common.formatBytes
import com.srvmanager.app.ui.theme.StatusColors

/** Столбчатый график атак (Canvas) в стиле MonitorScreen. */
@Composable
fun AttackBarChart(
    points: List<TimelinePoint>,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    if (points.isEmpty()) {
        Text("Нет данных за выбранный период", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val peak = (points.maxOfOrNull { it.count } ?: 0).coerceAtLeast(1)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(92.dp)) {
            val count = points.size
            val gap = if (count > 24) 2.dp.toPx() else 3.dp.toPx()
            val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
            val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            points.forEachIndexed { idx, pt ->
                val x = idx * (barWidth + gap)
                // Фоновая подложка столбца
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(x, 0f),
                    size = Size(barWidth, size.height),
                    cornerRadius = corner,
                )
                if (pt.count > 0) {
                    val h = (pt.count.toFloat() / peak * size.height).coerceAtLeast(4.dp.toPx())
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, size.height - h),
                        size = Size(barWidth, h),
                        cornerRadius = corner,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(points.first().label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(points[points.size / 2].label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${points.last().label} · пик $peak", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Горизонтальные полосы распределения (топ сценариев / стран). */
@Composable
fun BreakdownBars(
    entries: List<CountEntry>,
    labelFormatter: (String) -> String = { it },
    barColor: Color = MaterialTheme.colorScheme.primary,
) {
    if (entries.isEmpty()) {
        Text("Нет данных", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val max = (entries.maxOfOrNull { it.count } ?: 1).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        entries.forEach { entry ->
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        labelFormatter(entry.label),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(entry.count.toString(), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(3.dp))
                LinearProgressIndicator(
                    progress = { (entry.count.toFloat() / max).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = barColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    strokeCap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
fun NftDropsSummaryCard(
    localPkts: Long,
    localBytes: Long,
    capiPkts: Long,
    capiBytes: Long,
    processedPkts: Long,
    processedBytes: Long,
    title: String = "Дропы nftables",
) {
    SectionCard(title = title, icon = Icons.Filled.Block) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile("Локальные баны", formatCount(localPkts), formatBytes(localBytes), StatusColors.bad, Modifier.weight(1f))
            MetricTile("CAPI блоклист", formatCount(capiPkts), formatBytes(capiBytes), StatusColors.warn, Modifier.weight(1f))
            MetricTile("Обработано", formatCount(processedPkts), formatBytes(processedBytes), MaterialTheme.colorScheme.primary, Modifier.weight(1f))
        }
    }
}

@Composable
fun NftDropsCard(drops: NftDrops) {
    NftDropsSummaryCard(
        localPkts = drops.totalLocalPkts,
        localBytes = drops.totalLocalBytes,
        capiPkts = drops.totalCapiPkts,
        capiBytes = drops.totalCapiBytes,
        processedPkts = drops.totalProcessedPkts,
        processedBytes = drops.totalProcessedBytes,
        title = "Счётчики nftables (IPv4 + IPv6)",
    )
}

@Composable
fun MetricTile(label: String, primary: String, secondary: String, accent: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(primary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = accent, maxLines = 1)
        if (secondary.isNotBlank()) {
            Text(secondary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

fun formatCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.ROOT, "%.1fM", n / 1_000_000.0)
    n >= 10_000 -> String.format(java.util.Locale.ROOT, "%.1fK", n / 1_000.0)
    else -> n.toString()
}
