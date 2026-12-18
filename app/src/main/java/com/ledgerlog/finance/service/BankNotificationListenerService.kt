package com.ledgerlog.finance.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ledgerlog.finance.LedgerLogApp
import com.ledgerlog.finance.domain.NotificationDraftParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Strictly opt-in on-device Bank Push Notification Listener (0 INTERNET, zero telemetry).
 *
 * Inactive unless:
 *  1) User explicitly enables Notification Access for LedgerLog in Android Settings, AND
 *  2) User explicitly enables on-device bank draft capture inside LedgerLog.
 *
 * Inspects ONLY strictly allowlisted banking/wallet packages (Swedbank, SEB, Luminor, Citadele,
 * Revolut, Wise, Google Wallet, N26, PayPal) and writes parsed drafts to local Room storage.
 */
class BankNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val pkg = posted.packageName ?: return
        if (!NotificationDraftParser.isSupportedBankPackage(pkg)) return

        val notif = posted.notification ?: return
        // Ignore Android group summaries and ongoing foreground-service notifications
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((notif.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val extras = notif.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val postTime = posted.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()

        val app = applicationContext as? LedgerLogApp ?: return
        serviceScope.launch {
            runCatching {
                val settings = app.container.settingsRepository.getSnapshot()
                if (!settings.notificationCaptureEnabled) return@launch
                val draft = NotificationDraftParser.parse(
                    packageName = pkg,
                    title = title,
                    text = text,
                    bigText = bigText,
                    timestampMs = postTime
                ) ?: return@launch
                app.container.repository.insertPendingDraft(draft)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    companion object {
        fun isNotificationAccessGranted(context: Context): Boolean {
            return runCatching {
                val flat = Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners"
                ) ?: return false
                val target = ComponentName(context, BankNotificationListenerService::class.java).flattenToString()
                val shortTarget = ComponentName(context, BankNotificationListenerService::class.java).flattenToShortString()
                flat.split(':').any { entry ->
                    entry.equals(target, ignoreCase = true) || entry.equals(shortTarget, ignoreCase = true)
                }
            }.getOrDefault(false)
        }
    }
}
