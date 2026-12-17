package com.trydent.denotify

import android.app.Application
import com.trydent.denotify.core.RuleStore

class DeNotifyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RuleStore.init(this)
        ReplyScheduler.init(this)
        AutoPaste.cleanupStale(this)
        com.trydent.denotify.update.Updater.init(this)
    }
}
