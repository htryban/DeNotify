<p align="center"><img src="docs/icon.png" width="128" alt="DeNotify icon"></p>

# DeNotify

A small, battery-friendly notification manager for rooted Android 13+ phones. It replaces a
BuzzKill + Tidy Panel setup with only the parts that get used: rules that hide or dismiss
notifications, a 2FA code copier with auto-paste, a per-conversation cooldown for chats, and
Replies, which answer messages automatically (it also acks PagerDuty SMS pages).

## Features

- **Rules as sentences.** "When *YouTube* posts a notification whose *title or text* contains
  *"short"*, *hide* it." Tap any highlighted part to change it. Match on title, text or both, by
  plain text (ignores case) or regular expression, for one or more apps or any app.
- **Pattern helper.** For regular expressions: tap-to-insert building blocks, a pattern made from a
  real notification (numbers become "any number"), a tester that highlights the match, and a
  warning when a pattern is broken or would match everything.
- **Hide or dismiss.** Clearable notifications are cancelled; ongoing ones (persistent "running"
  notices) are snoozed for a year, and re-snoozed if the app posts them again.
- **Live tab.** Every notification in the shade, plus the ones DeNotify has hidden (with an
  Unhide button). Tap one to build a rule from it; the editor shows whether the rule matches it
  and what else it would catch.
- **Copy 2FA codes.** Codes in SMS, email or any app's notifications are copied to the clipboard
  (marked sensitive) and DeNotify posts a quiet "Code copied" notification with *Copy again*.
  For emails it reads the subject and preview line first; in the full body a number only counts
  right next to a word like "code" or "verification", so footer years, addresses and order
  numbers are left alone. The activity log shows the words around each copied code.
- **Auto-paste.** For two minutes after a code is copied, DeNotify switches on its accessibility
  service, pastes the code into the first code field you tap (single fields, split one-digit
  boxes, and Jetpack Compose fields on a screen that asks for a code), then switches the service
  off again. Plain fields that look like a message box (chat and assistant apps, multi-line fields,
  a Send button, a "Message"/"Reply" hint) are left alone. The code stays on the clipboard.
- **Chat cooldown.** After a conversation alerts, later messages in that conversation stay silent
  for a set time (2 minutes by default); other conversations still alert.
- **Replies.** Rules that answer incoming messages, in the Replies tab. A *chat* rule answers a
  messaging app's notification through its own reply button (Messages including RCS, WhatsApp,
  Signal, ...); an *SMS* rule sends a text with SmsManager on the same SIM, which also works for
  short codes. Match anything, text that contains words (whole words, ignoring case) or regular
  expressions; filter by sender and app. The reply is a template: `$1` / `${name}` are regex groups,
  `{sender}` and `{first}` the sender's name. Delay it ("Thank you!" ten minutes after a happy
  birthday; a pending notification offers *Send now* and *Cancel*, and a chat reply is dropped if you
  read the conversation first), answer each person at most once per hour/day/week, and optionally
  clear the conversation's notification once everything in it is handled. Presets: birthday thanks,
  driving / away, and PagerDuty ack ("... Reply 4: Ack, 6: Resolv" is answered with `4`; this was
  Page Ack, and its old settings are migrated into the preset). A test box shows what a message
  would get. Always on: never answers your own messages, at most 3 automatic replies to one sender per
  hour, so two auto-responders can't loop (a per-rule switch; off for PagerDuty so every page is
  answered), nothing for notifications already there at start or
  messages older than 10 minutes, and the same message is answered once.
- **Activity log** of what each rule did, and rule export/import as JSON.
- **In-app updates.** DeNotify checks this repo's GitHub Releases when you open it (at most every
  6 hours; can be turned off, and pre-releases are opt-in). A newer version shows as a pill in the
  top bar: tap it for the release notes, then *Update* downloads the APK, checks its SHA-256
  against what GitHub published and that it's signed with the same key as the installed app, and
  hands it to Android's installer. Android asks once to allow DeNotify to install apps, and
  may confirm an update. Your rules, settings and granted permissions carry over.

## How it stays light

DeNotify is a notification listener and nothing else runs in the background: no service of its
own, no wake locks, no polling. Notifications from apps without a rule are skipped after one set
lookup. SMS replies use a manifest receiver, so they only wake when a text arrives, and delays are
AlarmManager alarms. Rule hit
counters and the log are written to disk at most once a minute. The accessibility service is
enabled only while a fresh code is waiting.

## Requirements

- Android 13 or later (built and tested on Android 16)
- Root, for the one-time permission grants below

## Install

Install the APK, open DeNotify, then grant notification access, access to codes in
notifications, and (for auto-paste) the secure settings permission, from a root shell or
`adb shell`:

```sh
cmd notification allow_listener com.trydent.denotify/com.trydent.denotify.DeNotifyListener 0
appops set com.trydent.denotify RECEIVE_SENSITIVE_NOTIFICATIONS allow   # Android 15+: see below
pm grant com.trydent.denotify android.permission.POST_NOTIFICATIONS
pm grant com.trydent.denotify android.permission.WRITE_SECURE_SETTINGS
pm grant com.trydent.denotify android.permission.RECEIVE_SMS   # SMS replies
pm grant com.trydent.denotify android.permission.SEND_SMS      # SMS replies
appops set com.trydent.denotify SCHEDULE_EXACT_ALARM allow     # delayed replies on time
```

Android 15 and later blank out one-time codes in the notifications they hand to listener apps
(only the code; the rest of the text stays). Without the `appops` line DeNotify can't copy
codes, and Settings shows a warning with the command.

Updates installed from inside the app (or over an existing install) keep all of these. Only
uninstalling and reinstalling needs them again.

## Building

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # signed if keystore.properties exists (storeFile, storePassword, keyAlias, keyPassword)
./gradlew testDebugUnitTest    # rule matcher, code detector and reply tests
```

## How the cooldown works

A notification listener only hears about a notification after it has started alerting, so
DeNotify mutes a message the way BuzzKill does: it snoozes it for a quarter of a second, which
stops its sound and vibration, and it then returns to the shade. A notification returning from
a snooze alerts again, so DeNotify also asks Android to hold notification sounds for about a
second while that happens. At most the first few milliseconds of the alert get through.

## License

Copyright (C) 2026 Henry Tryban

DeNotify is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License, version 3](LICENSE). Anyone who shares this app or a version of it
must share its full source under the same license.

### Name and icon

The license covers the code, not the DeNotify name or its icon. Use them only to refer to this
app or in unmodified builds of it. If you publish a modified version, give it a different name,
icon and application ID so it isn't mistaken for this app.
