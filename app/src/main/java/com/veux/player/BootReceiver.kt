package com.veux.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            return
        }

        val storage = AppStorage(context)
        if (!storage.isAutoStartApp()) return

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_AUTO_OPEN_CHANNEL, storage.isAutoStartChannel())
        }
        context.startActivity(launchIntent)
    }

    companion object {
        const val EXTRA_AUTO_OPEN_CHANNEL = "extra_auto_open_channel"
    }
}
