package com.trydent.denotify

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.trydent.denotify.core.LogEntry
import com.trydent.denotify.core.RuleStore

/**
 * Android 15+ redacts one-time codes in notifications sent to listeners that lack
 * RECEIVE_SENSITIVE_NOTIFICATIONS (a role permission, also an app op that root or adb can allow).
 */
object CodeAccess {
    private const val OP = "android:receive_sensitive_notifications"
    const val COMMAND = "appops set com.trydent.denotify RECEIVE_SENSITIVE_NOTIFICATIONS allow"

    fun allowed(ctx: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 35) return true
        if (ctx.checkSelfPermission("android.permission.RECEIVE_SENSITIVE_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED) return true
        return try {
            ctx.getSystemService(android.app.AppOpsManager::class.java)
                .unsafeCheckOpNoThrow(OP, android.os.Process.myUid(), ctx.packageName) == android.app.AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) { true }  // op unknown on this build: nothing is redacted
    }
}

/**
 * Auto-paste for 2FA codes.
 *
 * The accessibility service is off almost all the time. When a code is copied, [arm] adds it to
 * Settings.Secure.enabled_accessibility_services (DeNotify holds WRITE_SECURE_SETTINGS, granted with root),
 * the service watches for focus on a field that looks like a code field, pastes once, and turns
 * itself off again. It also turns off after [WINDOW_MS] if nothing was pasted.
 */
object AutoPaste {
    const val WINDOW_MS = 2 * 60 * 1000L
    private const val TAG = "DeNotify"
    private val handler = Handler(Looper.getMainLooper())
    private var appCtx: Context? = null
    private val disarmRunnable = Runnable { appCtx?.let { disarm(it, "timed out") } }

    @Volatile var code: String? = null; private set
    @Volatile var expiresAt: Long = 0; private set
    @Volatile var sourcePkg: String? = null; private set

    fun active() = code != null && System.currentTimeMillis() < expiresAt

    fun canToggle(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun component(ctx: Context) = ComponentName(ctx, PasteService::class.java).flattenToString()

    fun arm(ctx: Context, newCode: String, fromPkg: String) {
        if (!RuleStore.autoPaste || !canToggle(ctx)) return
        appCtx = ctx.applicationContext
        code = newCode; sourcePkg = fromPkg
        expiresAt = System.currentTimeMillis() + WINDOW_MS
        handler.removeCallbacks(disarmRunnable)
        handler.postDelayed(disarmRunnable, WINDOW_MS)
        val live = PasteService.instance
        if (live != null) { live.tryFocused(); return }
        setEnabled(ctx, true)
    }

    fun disarm(ctx: Context, why: String) {
        handler.removeCallbacks(disarmRunnable)
        if (code != null) Log.i(TAG, "auto-paste off: $why")
        code = null; expiresAt = 0
        setEnabled(ctx, false)
    }

    /** Called at app start: if a previous process died while armed, make sure the service is off. */
    fun cleanupStale(ctx: Context) {
        if (!canToggle(ctx)) return
        val cur = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        if (component(ctx) in cur.split(':')) setEnabled(ctx, false)
    }

    private fun setEnabled(ctx: Context, on: Boolean) {
        if (!canToggle(ctx)) return
        val cr = ctx.contentResolver
        val me = component(ctx)
        val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val list = cur.split(':').filter { it.isNotBlank() }.toMutableList()
        val has = me in list
        if (on == has) return
        if (on) list += me else list.remove(me)
        runCatching {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.joinToString(":"))
            if (on) Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }.onFailure { Log.w(TAG, "toggle a11y failed", it) }
    }
}

class PasteService : AccessibilityService() {
    private val keywords = listOf(
        "code", "otp", "verif", "one-time", "one time", "passcode", "pin", "2fa", "mfa", "token",
        "security", "authenticat", "sms", "digit",
    )
    private var rejected: AccessibilityNodeInfo? = null
    private var rejectedAt = 0L
    private val skipPkgs = setOf("com.android.systemui", "com.google.android.inputmethod.latin")

    override fun onServiceConnected() {
        instance = this
        if (!AutoPaste.active()) { AutoPaste.disarm(this, "connected with no code"); return }
        tryFocused()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!AutoPaste.active()) { AutoPaste.disarm(this, "expired"); return }
        val src = event.source
        if (src != null && src.isEditable && src.isFocused) { tryNode(src); return }
        tryFocused()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun tryFocused() {
        val root = rootInActiveWindow ?: return
        val f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        if (f.isEditable) tryNode(f)
    }

    private fun tryNode(node: AccessibilityNodeInfo) {
        val code = AutoPaste.code ?: return
        val pkg = node.packageName?.toString() ?: return
        if (pkg == packageName || pkg in skipPkgs) return
        if (!isEmpty(node)) return
        // Content-change events come often; don't re-examine the same rejected field over and over.
        val now = System.currentTimeMillis()
        if (node == rejected && now - rejectedAt < 1500) return
        val split = splitBoxes(node)
        if (split == null && !looksLikeCodeField(node)) { rejected = node; rejectedAt = now; return }

        // Make sure the clipboard still holds the code, then paste.
        DeNotifyListener.copyToClipboard(this, code)
        var ok = false
        if (split != null) {
            ok = node.performAction(AccessibilityNodeInfo.ACTION_PASTE) && filled(split.first(), code.take(1))
            if (!ok || !split.all { !isEmpty(it) }) {
                // Fill box by box.
                ok = split.size >= code.length && code.withIndex().all { (i, c) -> setText(split[i], c.toString()) }
            }
        } else {
            ok = node.performAction(AccessibilityNodeInfo.ACTION_PASTE) && filled(node, code)
            if (!ok) ok = setText(node, code)
        }
        if (!ok) return
        val label = DeNotifyListener.appLabel(this, pkg)
        RuleStore.addLog(LogEntry(System.currentTimeMillis(), "Auto-paste", pkg, "Code $code", "paste", "pasted into $label"))
        DeNotifyListener.postCodeNotification(this, code, DeNotifyListener.appLabel(this, AutoPaste.sourcePkg ?: pkg), pastedInto = label)
        AutoPaste.disarm(this, "pasted into $pkg")
    }

    private fun isEmpty(n: AccessibilityNodeInfo): Boolean {
        val t = n.text?.toString().orEmpty()
        if (t.isBlank()) return true
        if (n.isShowingHintText) return true
        return n.hintText?.toString() == t
    }

    private fun filled(n: AccessibilityNodeInfo, expect: String): Boolean {
        n.refresh()
        return n.text?.toString()?.filter { it.isLetterOrDigit() }?.contains(expect) == true && !n.isShowingHintText
    }

    private fun setText(n: AccessibilityNodeInfo, s: String): Boolean {
        val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, s) }
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    private fun hasKeyword(s: CharSequence?): Boolean {
        val l = s?.toString()?.lowercase() ?: return false
        return keywords.any { k -> l.contains(k) } && !l.contains("password") && !l.contains("zip") && !l.contains("postal")
    }

    private fun looksLikeCodeField(n: AccessibilityNodeInfo): Boolean {
        val it = n.inputType
        val cls = it and InputType.TYPE_MASK_CLASS
        val variation = it and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_URI)) return false
        if (cls == InputType.TYPE_CLASS_PHONE) return false
        // Explicit signals on the field itself.
        if (hasKeyword(n.hintText) || hasKeyword(n.viewIdResourceName) || hasKeyword(n.contentDescription)) return true
        n.extras?.getCharSequence("AccessibilityNodeInfo.hint")?.let { if (hasKeyword(it)) return true }
        val max = n.maxTextLength
        val numeric = cls == InputType.TYPE_CLASS_NUMBER
        if (numeric && max in 4..8) return true
        // Otherwise a numeric (or short) field on a screen that talks about a code.
        if (numeric || max in 4..8) return screenMentionsCode(n)
        // Jetpack Compose and some web fields report no input type or length at all. Accept a plain field only when
        // nothing about it says it is for something else, and the screen isn't a chat: a lone empty message box on a
        // screen whose conversation mentions "code" looked exactly like a code prompt before.
        if (cls == 0 || cls == InputType.TYPE_CLASS_TEXT) {
            if (pkg(n) in chatApps) return false
            if (n.isMultiLine || it and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) return false
            if (otherPurpose(n.hintText) || otherPurpose(n.contentDescription) || otherPurpose(n.viewIdResourceName)) return false
            if (otherPurpose(n.extras?.getCharSequence("AccessibilityNodeInfo.hint"))) return false
            val root = rootInActiveWindow ?: return false
            val scan = WindowScan().also { s -> s.walk(root, 0) }
            if (scan.chat || scan.password || scan.emptyFields > 1) return false
            // The code request should sit by the field; anywhere in the window is enough only on a sparse screen.
            return screenMentionsCode(n) || (scan.codeWords && scan.texts <= 25)
        }
        return false
    }

    private fun pkg(n: AccessibilityNodeInfo) = n.packageName?.toString().orEmpty()

    /** Chat and assistant apps: a plain text field there is a message box, never a code field. */
    private val chatApps = setOf(
        "com.anthropic.claude", "com.openai.chatgpt", "com.google.android.apps.bard", "com.microsoft.copilot",
        "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.whatsapp", "com.whatsapp.w4b",
        "org.thoughtcrime.securesms", "org.telegram.messenger", "com.discord", "com.Slack", "com.groupme.android",
        "com.facebook.orca", "com.instagram.android", "com.snapchat.android", "com.google.android.apps.dynamite",
        "com.microsoft.teams", "com.reddit.frontpage", "com.twitter.android",
    )

    private val otherWords = Regex(
        """(?i)\b(search|message|messages|reply|chat|ask|write|type|prompt|say|help|name|e-?mail|address|phone|password|""" +
            """comment|note|url|promo|coupon|caption|post|send)\b""",
    )

    private fun otherPurpose(s: CharSequence?): Boolean = s != null && otherWords.containsMatchIn(s)

    /** One bounded pass over the window: does it ask for a code, how many empty fields, any password field. */
    private inner class WindowScan {
        var codeWords = false; var emptyFields = 0; var password = false; var seen = 0
        /** A Send / voice-message button: the field is a chat composer. */
        var chat = false
        /** Non-empty text nodes; OTP screens are sparse, conversations aren't. */
        var texts = 0
        fun walk(n: AccessibilityNodeInfo, d: Int) {
            if (d > 25 || seen > 600) return
            seen++
            if (n.isEditable) {
                if (isEmpty(n)) emptyFields++
                if (n.isPassword) password = true
            } else {
                if (!n.text.isNullOrBlank()) texts++
                if (!chat && n.isClickable && (chatButton.matches(n.contentDescription ?: "") || chatButton.matches(n.text ?: ""))) chat = true
                if (!codeWords && (strongCodeText(n.text) || strongCodeText(n.contentDescription))) codeWords = true
            }
            for (i in 0 until minOf(n.childCount, 60)) n.getChild(i)?.let { walk(it, d + 1) }
        }
    }

    private val chatButton = Regex("""(?i)\s*(send|send message|send reply|voice message|record voice message|dictate|voice mode|start voice)\s*""")

    private fun strongCodeText(s: CharSequence?): Boolean {
        val l = s?.toString()?.lowercase() ?: return false
        if (l.length > 300) return false
        return listOf("code", "verif", "one-time", "one time", "passcode", "otp", "2fa", "authenticat").any { l.contains(it) } &&
            !l.contains("promo") && !l.contains("zip") && !l.contains("coupon")
    }

    /** Looks at the field's nearby text (parents up to 3 levels) for code-related words. */
    private fun screenMentionsCode(n: AccessibilityNodeInfo): Boolean {
        var p: AccessibilityNodeInfo? = n.parent
        var depth = 0
        while (p != null && depth < 3) {
            if (subtreeHasKeyword(p, 0)) return true
            p = p.parent; depth++
        }
        return false
    }

    private fun subtreeHasKeyword(n: AccessibilityNodeInfo, d: Int): Boolean {
        if (d > 4) return false
        if (!n.isEditable && (hasKeyword(n.text) || hasKeyword(n.contentDescription))) return true
        for (i in 0 until minOf(n.childCount, 30)) {
            val c = n.getChild(i) ?: continue
            if (subtreeHasKeyword(c, d + 1)) return true
        }
        return false
    }

    /**
     * Split code boxes: 4-8 editable siblings that are either single-character fields, or (for web pages,
     * which don't report maxlength) same-size boxes in one row on a screen that mentions a code.
     * Returns the boxes from [n] onward, in order, or null.
     */
    private fun splitBoxes(n: AccessibilityNodeInfo): List<AccessibilityNodeInfo>? {
        val parent = n.parent ?: return null
        if (parent.childCount !in 4..12) return null
        val boxes = (0 until parent.childCount).mapNotNull { parent.getChild(it) }.filter { it.isEditable }
        if (boxes.size !in 4..8) return null
        val single = boxes.all { it.maxTextLength == 1 }
        if (!single) {
            val r = boxes.map { android.graphics.Rect().also { rc -> it.getBoundsInScreen(rc) } }
            val w = r.map { it.width() }
            val sameRow = r.all { kotlin.math.abs(it.top - r[0].top) < 12 }
            val sameSize = w.min() > 0 && w.max() <= w.min() * 5 / 4
            val narrow = w.max() * 3 <= resources.displayMetrics.widthPixels
            if (!(sameRow && sameSize && narrow && screenMentionsCode(n))) return null
        }
        val sorted = boxes.sortedBy { android.graphics.Rect().also { rc -> it.getBoundsInScreen(rc) }.left }
        val start = sorted.indexOfFirst { it == n }
        if (start < 0) return null
        return sorted.drop(start)
    }

    companion object {
        @Volatile var instance: PasteService? = null
    }
}
