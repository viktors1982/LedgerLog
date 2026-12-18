package com.ledgerlog.finance.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import com.ledgerlog.finance.domain.FireSimulationResult
import com.ledgerlog.finance.domain.LedgerEngine
import com.ledgerlog.finance.domain.LedgerOverviewSnapshot
import com.ledgerlog.finance.domain.SubscriptionBloodhoundReport
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.Locale

/**
 * Renders a crisp 1080×1350 OLED Pure Black + Vault Rose (#F43F5E) Net Worth & FIRE Story Card PNG.
 * Strictly honors [privacyMaskEnabled] so users can safely share wealth & FIRE trajectory charts in public
 * with exact monetary figures replaced by clean `••••` masks!
 */
object WealthStoryCardRenderer {

    fun renderToFile(
        context: Context,
        overview: LedgerOverviewSnapshot,
        subscriptions: SubscriptionBloodhoundReport,
        fireResult: FireSimulationResult,
        privacyMaskEnabled: Boolean,
        dateIso: String = LocalDate.now().toString()
    ): File {
        val width = 1080
        val height = 1350
        val bmp = createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val cur = overview.baseCurrency
        fun fmt(minor: Long, showPlus: Boolean = false, compact: Boolean = false) =
            LedgerEngine.formatMinor(minor, cur, masked = privacyMaskEnabled, showPlusSign = showPlus, compact = compact)

        // Pure OLED black canvas with subtle Vault Rose ambient vignette
        canvas.drawColor(Color.BLACK)
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                intArrayOf("#19060D".toColorInt(), Color.BLACK, "#0C0307".toColorInt()),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val rose = "#F43F5E".toColorInt()
        val roseBright = "#FDA4AF".toColorInt()
        val emerald = "#10B981".toColorInt()
        val amber = "#F59E0B".toColorInt()
        val violet = "#A855F7".toColorInt()
        val muted = "#94A3B8".toColorInt()
        val cardFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = "#0E070A".toColorInt() }
        val cardStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#341420".toColorInt()
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }

        // Header
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = rose
            textSize = 34f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.14f
        }
        canvas.drawText("LEDGERLOG // WEALTH & FIRE BRIEF", 64f, 88f, brandPaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 23f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val maskNote = if (privacyMaskEnabled) "  ·  PRIVACY MASK ON" else "  ·  EXACT MINOR UNITS"
        canvas.drawText("$dateIso  ·  0 INTERNET$maskNote", 64f, 126f, subPaint)

        // Hero Net Worth Card
        val heroRect = RectF(64f, 158f, width - 64f, 430f)
        canvas.drawRoundRect(heroRect, 28f, 28f, cardFill)
        canvas.drawRoundRect(heroRect, 28f, 28f, cardStroke)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = roseBright
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.10f
        }
        canvas.drawText("NET WORTH ($cur)", 100f, 212f, labelPaint)

        val heroValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 68f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText(fmt(overview.netWorthBaseMinor), 100f, 294f, heroValuePaint)

        // Assets vs Liabilities proportion bar
        val totalSpan = (overview.totalAssetsBaseMinor + overview.totalLiabilitiesBaseMinor).coerceAtLeast(1L)
        val assetFrac = (overview.totalAssetsBaseMinor.toFloat() / totalSpan.toFloat()).coerceIn(0f, 1f)
        val barLeft = 100f
        val barRight = width - 100f
        val barY = 330f
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = "#3B131F".toColorInt() }
        canvas.drawRoundRect(RectF(barLeft, barY, barRight, barY + 18f), 9f, 9f, trackPaint)
        val assetBarW = (barRight - barLeft) * assetFrac
        if (assetBarW > 2f) {
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = emerald }
            canvas.drawRoundRect(RectF(barLeft, barY, barLeft + assetBarW, barY + 18f), 9f, 9f, fillPaint)
        }

        val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#CBD5E1".toColorInt()
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText(
            "ASSETS ${fmt(overview.totalAssetsBaseMinor)}   ·   LIABILITIES ${fmt(overview.totalLiabilitiesBaseMinor)}",
            100f,
            390f,
            detailPaint
        )

        // 2x2 KPI Telemetry Grid
        val gridW = (width - 128f - 24f) / 2f
        val gridH = 165f
        val cf = overview.currentMonthCashflow
        val yearsStr = fireResult.medianYearsToFi?.let { String.format(Locale.US, "%.1f yrs", it) }
            ?: ">${fireResult.params.horizonYears} yrs"

        val kpis = listOf(
            Triple(
                "SAVINGS RATE",
                String.format(Locale.US, "%.1f%%", cf.savingsRatePct),
                "Cashflow ${fmt(cf.netCashflowBaseMinor, showPlus = true)}" to emerald
            ),
            Triple(
                "FIRE SUCCESS (10K)",
                String.format(Locale.US, "%.1f%%", fireResult.successProbabilityPct),
                "Median to FI: $yearsStr" to rose
            ),
            Triple(
                "COAST-FIRE TARGET",
                fmt(fireResult.coastFireNumberMinor, compact = true),
                "FI Number ${fmt(fireResult.fiNumberMinor, compact = true)}" to violet
            ),
            Triple(
                "SUBSCRIPTION BURN",
                "${fmt(subscriptions.annualizedBurnBaseMinor, compact = true)}/yr",
                "${subscriptions.subscriptions.size} recurring · ${subscriptions.priceCreepAlerts.size} creep" to amber
            )
        )

        val kLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 21f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        val kValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 40f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val kFootPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 20f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        for (idx in kpis.indices) {
            val col = idx % 2
            val row = idx / 2
            val left = 64f + col * (gridW + 24f)
            val top = 462f + row * (gridH + 22f)
            val rect = RectF(left, top, left + gridW, top + gridH)
            canvas.drawRoundRect(rect, 22f, 22f, cardFill)
            canvas.drawRoundRect(rect, 22f, 22f, cardStroke)

            val (title, value, pair) = kpis[idx]
            kLabelPaint.color = pair.second
            canvas.drawText(title, left + 26f, top + 44f, kLabelPaint)
            canvas.drawText(value, left + 26f, top + 102f, kValPaint)
            canvas.drawText(pair.first.take(36), left + 26f, top + 140f, kFootPaint)
        }

        // Monte Carlo P10 / P50 / P90 Fan Chart Panel
        val chartPanel = RectF(64f, 856f, width - 64f, 1236f)
        canvas.drawRoundRect(chartPanel, 26f, 26f, cardFill)
        canvas.drawRoundRect(chartPanel, 26f, 26f, cardStroke)

        kLabelPaint.color = roseBright
        canvas.drawText(
            "MONTE CARLO FIRE TRAJECTORY (${fireResult.params.runs} RUNS · ${fireResult.params.horizonYears}Y)",
            92f,
            902f,
            kLabelPaint
        )
        canvas.drawText(
            "P10 ${fmt(fireResult.terminalP10Minor, compact = true)}  ·  P50 ${fmt(fireResult.terminalP50Minor, compact = true)}  ·  P90 ${fmt(fireResult.terminalP90Minor, compact = true)}",
            92f,
            936f,
            kFootPaint
        )

        drawMonteCarloFan(
            canvas = canvas,
            rect = RectF(100f, 966f, width - 100f, 1188f),
            fireResult = fireResult,
            roseColor = rose,
            emeraldColor = emerald
        )

        // Footer
        val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#64748B".toColorInt()
            textSize = 21f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText("Log Suite · LedgerLog v1.0.0 · Local-First Private Wealth Vault", 64f, 1300f, footPaint)

        val outDir = File(context.cacheDir, "cards").apply { mkdirs() }
        val file = File(outDir, "LedgerLog_Wealth_${dateIso}.png")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bmp.recycle()
        return file
    }

    private fun drawMonteCarloFan(
        canvas: Canvas,
        rect: RectF,
        fireResult: FireSimulationResult,
        roseColor: Int,
        emeraldColor: Int
    ) {
        val bands = fireResult.yearlyBands
        if (bands.size < 2) return
        val maxVal = maxOf(
            fireResult.fiNumberMinor.toFloat() * 1.15f,
            bands.maxOf { it.p90Minor }.toFloat() * 1.05f,
            100_000f
        )
        val n = (bands.size - 1).coerceAtLeast(1)

        fun xFor(i: Int) = rect.left + (i.toFloat() / n.toFloat()) * rect.width()
        fun yFor(minor: Long) = rect.bottom - (minor.toFloat() / maxVal).coerceIn(0f, 1f) * rect.height()

        // Baseline
        val axisLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#2C1620".toColorInt()
            strokeWidth = 2f
        }
        canvas.drawLine(rect.left, rect.bottom, rect.right, rect.bottom, axisLine)

        // P10–P90 outer shaded fan
        val outerPath = Path()
        bands.forEachIndexed { idx, b ->
            val x = xFor(idx)
            val y = yFor(b.p90Minor)
            if (idx == 0) outerPath.moveTo(x, y) else outerPath.lineTo(x, y)
        }
        for (idx in bands.lastIndex downTo 0) {
            outerPath.lineTo(xFor(idx), yFor(bands[idx].p10Minor))
        }
        outerPath.close()
        val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(45, 244, 63, 94)
            style = Paint.Style.FILL
        }
        canvas.drawPath(outerPath, outerPaint)

        // P25–P75 inner shaded band
        val innerPath = Path()
        bands.forEachIndexed { idx, b ->
            val x = xFor(idx)
            val y = yFor(b.p75Minor)
            if (idx == 0) innerPath.moveTo(x, y) else innerPath.lineTo(x, y)
        }
        for (idx in bands.lastIndex downTo 0) {
            innerPath.lineTo(xFor(idx), yFor(bands[idx].p25Minor))
        }
        innerPath.close()
        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(85, 244, 63, 94)
            style = Paint.Style.FILL
        }
        canvas.drawPath(innerPath, innerPaint)

        // FI Target dashed emerald horizontal line
        val fiY = yFor(fireResult.fiNumberMinor)
        val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = emeraldColor
            strokeWidth = 3f
            style = Paint.Style.STROKE
            pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
        }
        canvas.drawLine(rect.left, fiY, rect.right, fiY, dashPaint)

        // P50 Median bright Vault Rose line
        val p50Path = Path()
        bands.forEachIndexed { idx, b ->
            val x = xFor(idx)
            val y = yFor(b.p50Minor)
            if (idx == 0) p50Path.moveTo(x, y) else p50Path.lineTo(x, y)
        }
        val p50Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = roseColor
            strokeWidth = 5f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(p50Path, p50Paint)

        val axisLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#94A3B8".toColorInt()
            textSize = 18f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val horizon = fireResult.params.horizonYears
        for (yr in listOf(0, horizon / 3, (horizon * 2) / 3, horizon)) {
            val idx = yr.coerceIn(0, bands.lastIndex)
            val x = (xFor(idx) - 18f).coerceIn(rect.left, rect.right - 44f)
            canvas.drawText("Y$yr", x, rect.bottom + 26f, axisLabel)
        }
    }
}
