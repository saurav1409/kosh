package app.kosh.capture

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.kosh.KoshApp
import app.kosh.data.Repo
import app.kosh.data.Source
import kotlinx.coroutines.launch

/** Picks up bank SMS the moment they arrive. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return
        val sender = parts[0].displayOriginatingAddress
        val body = parts.joinToString("") { it.displayMessageBody ?: "" }
        val ts = parts[0].timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()
        if (!AlertParser.isAlertSender(sender)) return
        val parsed = AlertParser.parse(sender, body)
        if (parsed == null && !AlertParser.looksMissed(sender, body)) return

        val app = context.applicationContext as KoshApp
        val pending = goAsync()
        app.scope.launch {
            try {
                if (parsed != null) app.repo.ingest(parsed, ts, Source.SMS, body)
                else app.repo.noteMissed(sender, body, ts, Source.SMS)
                app.afterCapture()
            } finally {
                pending.finish()
            }
        }
    }
}

/** Reads the SMS inbox for alerts that arrived before the app was installed (or while it was off). */
object SmsScanner {
    /** Returns (messages looked at, transactions added). */
    suspend fun scan(context: Context, repo: Repo, sinceMillis: Long): Pair<Int, Int> {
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
                val parsed = AlertParser.parse(sender, body)
                if (parsed == null) {
                    if (AlertParser.looksMissed(sender, body)) repo.noteMissed(sender, body, ts, Source.SMS)
                    continue
                }
                if (repo.ingest(parsed, ts, Source.SMS, body)) added++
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
        if (pkg == Telephony.Sms.getDefaultSmsPackage(this)) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (text.isBlank()) return

        val body = "$title. $text"
        val app = applicationContext as KoshApp
        val parsed = AlertParser.parse(title, body)
        if (parsed == null) {
            // Notifications come from anyone, so only keep an unreadable one if it names a bank.
            if (AlertParser.mentionsBank(body) && AlertParser.looksMissed(title, body)) {
                app.scope.launch { app.repo.noteMissed(title, body, sbn.postTime, Source.NOTIFICATION) }
            }
            return
        }
        // Notifications come from anyone, so insist on something that ties it to a bank account.
        if (parsed.last4 == null && parsed.refNo == null && parsed.bank == null) return

        app.scope.launch {
            app.repo.ingest(parsed, sbn.postTime, Source.NOTIFICATION, body)
            app.afterCapture()
        }
    }
}
