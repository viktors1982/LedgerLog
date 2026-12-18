package com.ledgerlog.finance.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.ledgerlog.finance.LedgerLogApp
import com.ledgerlog.finance.MainActivity
import com.ledgerlog.finance.domain.LedgerEngine
import com.ledgerlog.finance.util.AppLocaleManager
import java.time.LocalDate
import java.util.Locale

class LedgerLogGlanceWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? LedgerLogApp
        val isLv = AppLocaleManager.isLatvianActive(context)

        var netWorthLabel = if (isLv) "Tīrā vērtība" else "Net Worth"
        var netWorthValue = "€0.00"
        var savingsRateText = if (isLv) "Uzkrājums: 0.0%" else "Savings Rate: 0.0%"
        var pendingText = if (isLv) "0 melnraksti" else "0 drafts"
        var cashflowText = if (isLv) "Naudas plūsma: €0.00" else "Cashflow: €0.00"

        if (app != null) {
            runCatching {
                val repo = app.container.repository
                val settings = app.container.settingsRepository.getSnapshot()
                val accounts = repo.db.accountDao().getAll()
                val categories = repo.db.categoryDao().getAll()
                val txs = repo.db.transactionDao().getAllAsc()
                val fx = repo.db.fxRateDao().getAll()
                val pendingCount = repo.db.pendingDraftDao().countPending()

                val overview = LedgerEngine.buildOverview(
                    accounts = accounts,
                    categories = categories,
                    transactions = txs,
                    fxRatesList = fx,
                    baseCurrency = settings.baseCurrency,
                    today = LocalDate.now(),
                    monthsHistory = 1
                )

                val masked = settings.privacyMaskEnabled
                val cur = settings.baseCurrency
                netWorthLabel = if (isLv) "Tīrā vērtība ($cur)" else "Net Worth ($cur)"
                netWorthValue = LedgerEngine.formatMinor(overview.netWorthBaseMinor, cur, masked = masked)

                val rateFmt = String.format(Locale.US, "%.1f%%", overview.currentMonthCashflow.savingsRatePct)
                savingsRateText = if (isLv) "Uzkrājums: $rateFmt" else "Savings: $rateFmt"

                val cfFmt = LedgerEngine.formatMinor(
                    overview.currentMonthCashflow.netCashflowBaseMinor,
                    cur,
                    masked = masked,
                    showPlusSign = true
                )
                cashflowText = if (isLv) "Plūsma: $cfFmt" else "Cashflow: $cfFmt"

                pendingText = if (isLv) {
                    "$pendingCount melnraksti"
                } else {
                    "$pendingCount pending"
                }
            }
        }

        provideContent {
            LedgerWidgetContent(
                netWorthLabel = netWorthLabel,
                netWorthValue = netWorthValue,
                savingsRateText = savingsRateText,
                cashflowText = cashflowText,
                pendingText = pendingText
            )
        }
    }

    companion object {
        suspend fun refreshAll(context: Context) {
            LedgerLogGlanceWidget().updateAll(context)
        }
    }
}

@Composable
private fun LedgerWidgetContent(
    netWorthLabel: String,
    netWorthValue: String,
    savingsRateText: String,
    cashflowText: String,
    pendingText: String
) {
    val rose = ColorProvider(Color(0xFFF43F5E))
    val emerald = ColorProvider(Color(0xFF10B981))
    val amber = ColorProvider(Color(0xFFF59E0B))
    val white = ColorProvider(Color(0xFFFAF2F4))
    val muted = ColorProvider(Color(0xFF94A3B8))

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(Color(0xFF0A0407))
            .cornerRadius(20.dp)
            .padding(14.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "LedgerLog",
                style = TextStyle(color = rose, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Text(
                text = "0 INTERNET",
                style = TextStyle(color = muted, fontSize = 10.sp)
            )
        }
        Spacer(modifier = GlanceModifier.height(4.dp))
        Text(
            text = netWorthLabel,
            style = TextStyle(color = muted, fontSize = 11.sp)
        )
        Text(
            text = netWorthValue,
            style = TextStyle(color = white, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        )
        Spacer(modifier = GlanceModifier.height(6.dp))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            Text(
                text = savingsRateText,
                style = TextStyle(color = emerald, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Text(
                text = pendingText,
                style = TextStyle(color = amber, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            )
        }
        Spacer(modifier = GlanceModifier.height(2.dp))
        Text(
            text = cashflowText,
            style = TextStyle(color = muted, fontSize = 10.sp)
        )
    }
}

class LedgerLogWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LedgerLogGlanceWidget()
}
