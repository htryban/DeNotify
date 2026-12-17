package com.trydent.denotify

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SubscriptionManager
import com.trydent.denotify.core.*

/**
 * SMS replies: sees incoming SMS without being the default SMS app; Messages still gets them (the SMS is not
 * consumed). Formerly Page Ack's receiver.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        // A crash here would kill the process and the notification listener with it.
        try { handle(c, intent) } catch (t: Throwable) { android.util.Log.e("DeNotify", "sms reply", t) }
    }

    private fun handle(c: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (parts.isNullOrEmpty()) return
        val from = parts[0].displayOriginatingAddress ?: return
        val body = parts.mapNotNull { it?.displayMessageBody }.joinToString("")
        val subId = intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.getDefaultSmsSubscriptionId())
        val sid = ReplyLimits.senderId(from)

        for (rule in RuleStore.replies.value) {
            if (!rule.enabled || rule.source != ReplySource.SMS || !ReplyMatcher.fromMatches(rule, from)) continue
            if (rule.from.isNotEmpty()) ReplyEngine.lastSmsAt = System.currentTimeMillis()
            val hit = ReplyMatcher.match(rule, body, from)
            if (hit == null) {
                if (ReplyMatcher.clearMatches(rule, body) && ReplyState.lastAnswered(rule.id, sid) != null) {
                    // Messages posts its notification for this text in a moment; the listener clears it then.
                    ReplyClear.open(rule.id)
                    ReplyEngine.log(c, rule.name, c.packageName, body, "reply confirmed")
                    DeNotifyListener.instance?.clearReplyThreads()
                }
                continue
            }
            if (ReplyEngine.fire(c, rule, hit, Incoming(from, from, body, subId))) break
        }
    }
}

/** The SMS send result: records success or posts the failure. */
class SentReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val p = ReplyEngine.decode(intent.getStringExtra("p")) ?: return
        if (resultCode == Activity.RESULT_OK) ReplyEngine.sentOk(c, p, null)
        else ReplyEngine.fail(c, p, "result code $resultCode", null)
    }
}
