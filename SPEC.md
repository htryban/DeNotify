# DeNotify — v0.1 spec

One lightweight notification-rules app (package `com.trydent.denotify`, app name **DeNotify**) that replaces
BuzzKill and Tidy Panel on this phone. Battery first: no foreground service, no wake locks, no polling, no per-notification
disk writes. Later phases fold in Page Ack (~/phone/page-ack) and auto-paste of 2FA codes; leave room for them but don't build them.

## Build setup
- Copy the Gradle setup from ~/phone/trydent-files: `gradlew`, `gradle/wrapper/*`, `gradle.properties` (keep the aapt2 override
  and resource-optimization lines), `settings.gradle.kts` (drop jitpack), `local.properties`, and the parts of `gradle/libs.versions.toml` you need
  (AGP 9.5.3, Kotlin 2.5.0, Compose BOM 2026.12.00, activity-compose, material3, icons-extended, lifecycle, kotlinx-serialization, coroutines).
  Same compileSdk/buildTools setup as trydent-files/app/build.gradle.kts. minSdk 33, targetSdk 36. Debug build only for now (default debug signing).
- The phone has ~3 GB free RAM: one Gradle build at a time; `./gradlew --no-daemon` is fine if the daemon is a problem. Read ~/phone/NOTES.md
  (search "aapt2", "setup-sdk") for the known on-phone build workarounds (tools/setup-sdk.sh in trydent-files patches the platform jar).
- Install ONLY for user 0: `cp app.apk` to /data/local/tmp (from the Android side the chroot is /data/local/debian), then
  `android "pm install -r --user 0 /data/local/tmp/DeNotify.apk"`. Grant listener access with
  `android "cmd notification allow_listener com.trydent.denotify/com.trydent.denotify.DeNotifyListener 0"`.
- Do NOT touch BuzzKill, Tidy Panel or Page Ack, their data or their listener access. No reboots.

## Look
- Material 3, dynamic color, clean like Trydent Files: copy/adapt `ui/theme/Color.kt` + `Theme.kt` from trydent-files.
- Rules shown BuzzKill-style as a readable sentence with tappable highlighted tokens, e.g.
  "When **YouTube, YouTube Morphe** posts a notification whose **title** contains **asmr** or **tingle**, **hide** it."
  Tapping a token edits that part (app picker, field picker, text list, action picker). Cards are clean Material cards, not BuzzKill's busy look.
- Three bottom-nav tabs: **Rules**, **Live** (active notifications), **Activity** (log). Settings via top-bar icon.

## Rule model (kotlinx-serialization JSON in filesDir/rules.json)
```
Rule(id, name?, enabled, packages: List<String> (empty = any app),
     field: TITLE | BODY | ANY, mode: CONTAINS | REGEX, patterns: List<String> (match if ANY pattern matches; CONTAINS is case-insensitive),
     action: DISMISS | HIDE | COPY_CODE, hits: Int, lastHitAt: Long)
```
- DISMISS and HIDE both mean "get it out of the shade": if the notification is clearable -> `cancelNotification(key)`;
  if it's ongoing/non-clearable -> `snoozeNotification(key, 365 days)`. When the app reposts it, onNotificationPosted fires again -> act again.
  (Keep both values; HIDE is shown as "hide", DISMISS as "dismiss", both behave like this.)
- COPY_CODE: never removes the notification. Extract a 2FA code, copy it to the clipboard (ClipData with
  `ClipDescription.EXTRA_IS_SENSITIVE`), post DeNotify's own low-importance notification "Code 123456 copied" (from <app>) with a
  "Copy again" action, auto-timeout 3 minutes. Remember the last code + time + source package in memory (phase-2 auto-paste will use it).
  Skip notifications from DeNotify itself and from sender/short code 342683 (PagerDuty pages, handled by Page Ack).
- Hit counters: update in memory, flush rules.json at most once per minute (and on onListenerDisconnected), never per notification.

## Listener (DeNotifyListener : NotificationListenerService)
- Keep a precomputed index: Set of packages that have enabled rules + flag "any-app rules exist". On post, if the package isn't in the
  index and there are no any-app rules, return immediately (no allocation beyond that).
- Text extraction: title = EXTRA_TITLE_BIG ?: EXTRA_TITLE; body = EXTRA_BIG_TEXT ?: EXTRA_TEXT, plus EXTRA_SUB_TEXT, EXTRA_TEXT_LINES,
  and for MessagingStyle the latest message text. ANY = title + "\n" + body.
- Also on onListenerConnected: apply rules to getActiveNotifications() once.
- Publish live state for the UI through an in-process StateFlow: active notifications (getActiveNotifications) and snoozed ones
  (getSnoozedNotifications), refreshed on posted/removed only while the Live tab is visible (UI sets a flag); otherwise don't build lists.
- onListenerDisconnected -> requestRebind(component).
- Log: in-memory ring of the last 200 actions (time, rule, app, title, action, result), written to filesDir/log.json debounced (<= once/min).

## Live tab
- List of current notifications grouped by app (icon, app label, title, body 2 lines, chips: ongoing, silent, channel name),
  plus a "Hidden by DeNotify" section for snoozed ones with an "Unhide" button (unsnooze = `snoozeNotification(key, 1)` or cancel the snooze via
  re-posting not possible -> use snooze 1 ms) .
- Each item shows which rule matches it ("Caught by: <rule>") or nothing.
- Tap an item -> bottom sheet "New rule from this": prefilled app = its package, field choice chips (Title / Body / Any), text field prefilled with
  the title (user edits it down to the part that matters), action chips (Hide / Dismiss / Copy code). Live check under the text field:
  "Matches this notification ✓/✗" and "Also matches N other active notifications". Save -> rule added and applied immediately.

## Rules tab
- Sentence cards with enable switch, hit count + last hit ("fired 37 times, last Dec 8"). FAB "New rule" -> same editor (full screen),
  app picker = searchable installed-app list (launcher + system apps toggle) with multi-select. Rules for apps not installed show a warning chip.
- Swipe or overflow menu: delete, duplicate. Same live-match preview in the editor.

## Activity tab
- The log ring, newest first. Clear button.

## Settings
- Notification access status + button (opens ACTION_NOTIFICATION_LISTENER_SETTINGS), "DeNotify paused" master switch, export/import rules JSON.

## Seed rules (written on first run when rules.json doesn't exist)
| Name | packages | field | mode | patterns | action |
|---|---|---|---|---|---|
| Charging complete | com.android.systemui | TITLE | CONTAINS | Charging Complete | DISMISS |
| Messages background | com.google.android.apps.messaging | ANY | CONTAINS | Your messages are available on the device you've paired; Messages is doing work in the background | DISMISS |
| Android Auto prompts | com.google.android.projection.gearhead | ANY | CONTAINS | Help improve Android Auto; Done driving?; Enjoying Android Auto?; Android Auto is connected | DISMISS |
| LSPosed loaded | android | TITLE | CONTAINS | LSPosed loaded | HIDE |
| Noti Progress Bar overlay | android | TITLE | CONTAINS | Noti Progress Bar is displaying over other apps | HIDE |
| Tailscale not connected | com.tailscale.ipn | TITLE | CONTAINS | Not connected | HIDE |
| YouTube background play nag | app.morphe.android.youtube, com.google.android.youtube | BODY | CONTAINS | With YouTube Premium, videos keep playing with the screen off | DISMISS |
| YouTube ASMR | app.morphe.android.youtube, com.google.android.youtube | ANY | CONTAINS | asmr; tingle | HIDE |
| Voicemail number | com.android.providers.telephony, com.google.android.dialer | ANY | REGEX | `Dial \+?[\d\s().-]{7,}` | DISMISS |
| Copy 2FA codes | (any) | ANY | CONTAINS | (none: the action does its own detection) | COPY_CODE |

(COPY_CODE with empty patterns = every notification goes through the code detector, which must be cheap: a quick keyword pre-check before any regex.)

## 2FA code detector (pure Kotlin object, JVM unit tests required)
- Keyword gate (case-insensitive): code, verification, verify, OTP, one-time, passcode, 2FA, two-factor, security code, login, log in, sign-in,
  sign in, authentication, PIN, confirm. Also Gmail-style subject lines.
- Candidate: 4-8 digits, optionally split by one space or hyphen ("123 456", "123-456"); also 6-8 char uppercase alphanumeric with >=2 digits
  ("G-482913" -> "482913"; "AB12CD").
  Prefer the candidate closest to the keyword / after "is" / ":". Reject: phone numbers (>8 digits total, or +1 formats), years 1900-2099 when
  other candidates exist, money ($12.50, 1,234), times (12:30), dates, order/tracking numbers preceded by "order", "#", "tracking", "account ending".
- Tests with at least 15 real-looking samples (Google G-code, bank SMS, Microsoft, Apple, Discord email "Your verification code is 123456",
  Amazon OTP, a shipping text with a tracking number (no code), a PagerDuty page (no code), a calendar reminder with a time (no code)).

## Deliverables
- ~/phone/denotify project, builds with `./gradlew assembleDebug`, installed for user 0 with listener access granted.
- Unit tests pass (`./gradlew testDebugUnitTest`).
- Report: what's done, what's untested, any deviations. Don't commit/push; `git init` locally is fine.
