package com.ledgerlog.finance.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ledgerlog.finance.data.local.CategoryEntity
import com.ledgerlog.finance.domain.FireSimulationResult
import com.ledgerlog.finance.domain.LedgerEngine
import com.ledgerlog.finance.domain.MonthlyCashflowPoint
import com.ledgerlog.finance.domain.NetWorthPoint
import com.ledgerlog.finance.ui.localizedName
import com.ledgerlog.finance.ui.theme.LedgerColors

@Composable
fun NetWorthLineChart(
    points: List<NetWorthPoint>,
    baseCurrency: String,
    privacyMaskEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    if (points.size < 2) return
    val minVal = points.minOf { it.netWorthBaseMinor }
    val maxVal = points.maxOf { it.netWorthBaseMinor }
    val span = (maxVal - minVal).coerceAtLeast(10_000L)
    val padLow = minVal - (span / 6L)
    val padHigh = maxVal + (span / 6L)
    val effectiveSpan = (padHigh - padLow).coerceAtLeast(1L).toFloat()

    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val mutedText = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = LedgerEngine.formatMinor(maxVal, baseCurrency, masked = privacyMaskEnabled, compact = true),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = LedgerColors.RoseBright
            )
            Text(
                text = LedgerEngine.formatMinor(minVal, baseCurrency, masked = privacyMaskEnabled, compact = true),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = mutedText
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
        ) {
            val w = size.width
            val h = size.height
            val stepX = w / (points.size - 1).coerceAtLeast(1)

            // Subtle horizontal guide lines
            for (g in 0..2) {
                val gy = h * (g / 2f)
                drawLine(
                    color = gridColor,
                    start = Offset(0f, gy),
                    end = Offset(w, gy),
                    strokeWidth = 1.dp.toPx()
                )
            }

            val linePath = Path()
            val fillPath = Path()
            val coords = ArrayList<Offset>(points.size)

            points.forEachIndexed { idx, pt ->
                val x = idx * stepX
                val normY = ((pt.netWorthBaseMinor - padLow).toFloat() / effectiveSpan).coerceIn(0f, 1f)
                val y = h - normY * (h - 12.dp.toPx()) - 6.dp.toPx()
                coords.add(Offset(x, y))
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(w, h)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        LedgerColors.VaultRose.copy(alpha = 0.34f),
                        Color.Transparent
                    )
                )
            )
            drawPath(
                path = linePath,
                color = LedgerColors.VaultRose,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            for (c in coords) {
                drawCircle(color = LedgerColors.VaultRose, radius = 4.dp.toPx(), center = c)
                drawCircle(color = Color.Black, radius = 1.8.dp.toPx(), center = c)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            points.forEach { pt ->
                Text(
                    text = pt.label,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = mutedText
                )
            }
        }
    }
}

@Composable
fun MonthlyCashflowBarChart(
    points: List<MonthlyCashflowPoint>,
    incomeLabel: String,
    expenseLabel: String,
    modifier: Modifier = Modifier
) {
    if (points.isEmpty()) return
    val maxMinor = points.maxOf { maxOf(it.incomeBaseMinor, it.expenseBaseMinor) }.coerceAtLeast(10_000L)
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val mutedText = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ChartLegendDot(color = LedgerColors.Emerald, label = incomeLabel)
            ChartLegendDot(color = LedgerColors.VaultRose, label = expenseLabel)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(130.dp)
        ) {
            val w = size.width
            val h = size.height
            drawLine(
                color = gridColor,
                start = Offset(0f, h),
                end = Offset(w, h),
                strokeWidth = 1.dp.toPx()
            )
            val groupW = w / points.size.coerceAtLeast(1)
            val barW = (groupW * 0.30f).coerceIn(6.dp.toPx(), 18.dp.toPx())
            val gap = 3.dp.toPx()

            points.forEachIndexed { idx, pt ->
                val centerX = idx * groupW + groupW / 2f
                val incH = ((pt.incomeBaseMinor.toFloat() / maxMinor.toFloat()) * (h - 6.dp.toPx())).coerceAtLeast(0f)
                val expH = ((pt.expenseBaseMinor.toFloat() / maxMinor.toFloat()) * (h - 6.dp.toPx())).coerceAtLeast(0f)

                if (incH > 1f) {
                    drawRoundRect(
                        color = LedgerColors.Emerald,
                        topLeft = Offset(centerX - barW - gap / 2f, h - incH),
                        size = Size(barW, incH),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    )
                }
                if (expH > 1f) {
                    drawRoundRect(
                        color = LedgerColors.VaultRose,
                        topLeft = Offset(centerX + gap / 2f, h - expH),
                        size = Size(barW, expH),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            points.forEach { pt ->
                Text(
                    text = pt.label,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = mutedText
                )
            }
        }
    }
}

@Composable
fun CategoryBreakdownBars(
    items: List<Pair<CategoryEntity, Long>>,
    baseCurrency: String,
    isLatvian: Boolean,
    privacyMaskEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return
    val topItems = items.take(6)
    val totalSpend = topItems.sumOf { it.second }.coerceAtLeast(1L)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        topItems.forEach { (cat, spendMinor) ->
            val frac = (spendMinor.toFloat() / totalSpend.toFloat()).coerceIn(0.02f, 1f)
            val barColor = LedgerColors.parseHex(cat.colorHex)
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(barColor)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = cat.localizedName(isLatvian),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Text(
                        text = LedgerEngine.formatMinor(spendMinor, baseCurrency, masked = privacyMaskEnabled),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(frac)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(barColor)
                    )
                }
            }
        }
    }
}

@Composable
fun MonteCarloFanChart(
    result: FireSimulationResult,
    baseCurrency: String,
    privacyMaskEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val bands = result.yearlyBands
    if (bands.size < 2) return

    val maxMinor = maxOf(
        result.fiNumberMinor,
        bands.maxOf { it.p90Minor },
        100_000L
    )
    val maxVal = maxMinor.toFloat() * 1.08f
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val mutedText = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ChartLegendDot(color = LedgerColors.VaultRose, label = "P50")
                ChartLegendDot(color = LedgerColors.VaultRose.copy(alpha = 0.35f), label = "P10–P90")
                ChartLegendDot(color = LedgerColors.Emerald, label = "FI")
            }
            Text(
                text = "P90 ${LedgerEngine.formatMinor(result.terminalP90Minor, baseCurrency, masked = privacyMaskEnabled, compact = true)}",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = LedgerColors.RoseBright
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(175.dp)
        ) {
            val w = size.width
            val h = size.height
            val n = (bands.size - 1).coerceAtLeast(1)

            fun xFor(idx: Int) = (idx.toFloat() / n.toFloat()) * w
            fun yFor(minor: Long) = h - ((minor.toFloat() / maxVal).coerceIn(0f, 1f) * (h - 8.dp.toPx())) - 4.dp.toPx()

            // Horizontal reference lines
            for (g in 0..2) {
                val gy = h * (g / 2f)
                drawLine(color = gridColor, start = Offset(0f, gy), end = Offset(w, gy), strokeWidth = 1.dp.toPx())
            }

            // P10–P90 outer fan polygon
            val outer = Path()
            bands.forEachIndexed { idx, b ->
                val x = xFor(idx)
                val y = yFor(b.p90Minor)
                if (idx == 0) outer.moveTo(x, y) else outer.lineTo(x, y)
            }
            for (idx in bands.lastIndex downTo 0) {
                outer.lineTo(xFor(idx), yFor(bands[idx].p10Minor))
            }
            outer.close()
            drawPath(path = outer, color = LedgerColors.VaultRose.copy(alpha = 0.18f))

            // P25–P75 inner band polygon
            val inner = Path()
            bands.forEachIndexed { idx, b ->
                val x = xFor(idx)
                val y = yFor(b.p75Minor)
                if (idx == 0) inner.moveTo(x, y) else inner.lineTo(x, y)
            }
            for (idx in bands.lastIndex downTo 0) {
                inner.lineTo(xFor(idx), yFor(bands[idx].p25Minor))
            }
            inner.close()
            drawPath(path = inner, color = LedgerColors.VaultRose.copy(alpha = 0.34f))

            // FI Target dashed emerald horizontal line
            val fiY = yFor(result.fiNumberMinor)
            drawLine(
                color = LedgerColors.Emerald,
                start = Offset(0f, fiY),
                end = Offset(w, fiY),
                strokeWidth = 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
            )

            // P50 median curve
            val p50 = Path()
            bands.forEachIndexed { idx, b ->
                val x = xFor(idx)
                val y = yFor(b.p50Minor)
                if (idx == 0) p50.moveTo(x, y) else p50.lineTo(x, y)
            }
            drawPath(
                path = p50,
                color = LedgerColors.VaultRose,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        val hYrs = result.params.horizonYears
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf(0, hYrs / 3, (hYrs * 2) / 3, hYrs).forEach { yr ->
                Text(
                    text = "Y$yr",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = mutedText
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "P10 ${LedgerEngine.formatMinor(result.terminalP10Minor, baseCurrency, masked = privacyMaskEnabled, compact = true)}",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = mutedText
            )
            Text(
                text = "P50 ${LedgerEngine.formatMinor(result.terminalP50Minor, baseCurrency, masked = privacyMaskEnabled, compact = true)}",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = LedgerColors.VaultRose
            )
            Text(
                text = "P90 ${LedgerEngine.formatMinor(result.terminalP90Minor, baseCurrency, masked = privacyMaskEnabled, compact = true)}",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = LedgerColors.Emerald
            )
        }
    }
}

@Composable
private fun ChartLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
