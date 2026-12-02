package com.aragao.vab.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aragao.vab.VabApplication
import com.aragao.vab.data.classroom.ClassroomAutoSyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class VabReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? VabApplication ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent?.action == ClassroomAutoSyncManager.ACTION_CLASSROOM_AUTO_SYNC) {
                    app.classroomAutoSyncManager.syncIfDue()
                } else {
                    app.notificationCenter.checkAndFireDueRemindersNow()
                }
            } finally {
                pending.finish()
            }
        }
    }
}
