package com.trydent.denotify.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

/** Gets the installer's verdict for an update session (not exported: only our PendingIntent reaches it). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Updater.init(context)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    Updater.awaitConfirmation(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1), confirm)
                }
            }
            // The app is replaced and restarted; nothing to do.
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.installFailed("The install was cancelled")
            PackageInstaller.STATUS_FAILURE_STORAGE -> Updater.installFailed("There isn't enough storage to install the update")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Updater.installFailed("The system couldn't install the update" + (msg?.let { ": $it" } ?: ""))
            }
        }
    }

    companion object {
        const val ACTION = "com.trydent.denotify.UPDATE_INSTALL_RESULT"
    }
}
