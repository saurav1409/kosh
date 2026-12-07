package app.kosh.capture

import android.Manifest
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import app.kosh.KoshApp
import app.kosh.data.Source
import kotlinx.coroutines.launch

/** Picks up bank SMS the moment they arrive, routing each alert to its matching currency workspace. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return
        val sender = parts[0].displayOriginatingAddress
        val body = parts.joinToString("") { it.displayMessageBody ?: "" }
        val ts = parts[0].timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()
        if (!AlertParser.isAlertSender(sender)) return

        val app = context.applicationContext as KoshApp
        val currencies = app.allCurrencies.value
        val parsed = AlertParser.parse(sender, body, currencies)
        if (parsed == null && !AlertParser.looksMissed(sender, body, currencies)) return

        val targetCurrency = parsed?.currency ?: AlertParser.detectCurrency(body, currencies)
        val pending = goAsync()
        app.scope.launch {
            try {
                val repo = app.repoFor(targetCurrency)
                if (parsed != null) repo.ingest(parsed, ts, Source.SMS, body)
                else repo.noteMissed(sender, body, ts, Source.SMS)
                app.afterCapture(targetCurrency)
            } finally {
                pending.finish()
            }
        }
    }
}

/** Reads the SMS inbox for alerts that arrived before the app was installed (or while it was off). */
object SmsScanner {
    /** Lightweight catch-up scan for SMS across all configured currencies that arrived during Doze/deep sleep. */
    suspend fun catchUp(context: Context, hours: Long = 48): Int {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return 0
        val since = System.currentTimeMillis() - hours * 3_600_000L
        return runCatching { scan(context, since).second }.getOrDefault(0)
    }

    /** Returns (messages looked at, transactions added) across all currency workspaces. */
    suspend fun scan(context: Context, sinceMillis: Long): Pair<Int, Int> {
        val app = context.applicationContext as KoshApp
        val currencies = app.allCurrencies.value
        var seen = 0
        var added = 0
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} >= ?",
            arrayOf(sinceMillis.toString()),
            "${Telephony.Sms.DATE} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val sender = c.getString(0)
                val body = c.getString(1) ?: continue
                val ts = c.getLong(2)
                seen++
                if (!AlertParser.isAlertSender(sender)) continue
                val parsed = AlertParser.parse(sender, body, currencies)
                if (parsed == null) {
                    if (AlertParser.looksMissed(sender, body, currencies)) {
                        val cur = AlertParser.detectCurrency(body, currencies)
                        app.repoFor(cur).noteMissed(sender, body, ts, Source.SMS)
                    }
                    continue
                }
                if (app.repoFor(parsed.currency).ingest(parsed, ts, Source.SMS, body)) added++
            }
        }
        return seen to added
    }
}

/**
 * Sees notifications from other apps, which is how bank e-mail alerts (via the mail app's
 * notification) and banking / UPI app alerts are captured without any mailbox login.
 */
class NotifListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        // The SMS app's notification repeats a message SmsReceiver already handled.
        val hasSmsPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        if (pkg == Telephony.Sms.getDefaultSmsPackage(this) || (hasSmsPermission && pkg in SMS_PACKAGES)) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val short = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = when {
            big.isBlank() -> short
            short.isBlank() || big.contains(short, ignoreCase = true) -> big
            else -> "$short. $big"
        }
        if (text.isBlank()) return

        val body = "$title. $text"
        val app = applicationContext as KoshApp
        val currencies = app.allCurrencies.value
        val parsed = AlertParser.parse(title, body, currencies)
        if (parsed == null) {
            // Notifications come from anyone, so only keep an unreadable one if it names a bank.
            if (AlertParser.mentionsBank(body) && AlertParser.looksMissed(title, body, currencies)) {
                val cur = AlertParser.detectCurrency(body, currencies)
                app.scope.launch { app.repoFor(cur).noteMissed(title, body, sbn.postTime, Source.NOTIFICATION) }
            }
            return
        }
        // Notifications come from anyone, so insist on something that ties it to a bank account.
        if (parsed.last4 == null && parsed.refNo == null && parsed.bank == null) return

        app.scope.launch {
            app.repoFor(parsed.currency).ingest(parsed, sbn.postTime, Source.NOTIFICATION, body)
            app.afterCapture(parsed.currency)
        }
    }

    companion object {
        /** Common SMS inbox apps whose notifications repeat messages SmsReceiver already captures. */
        private val SMS_PACKAGES = setOf(
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.android.mms",
            "com.oneplus.mms",
            "com.miui.mms",
        )
    }
}
