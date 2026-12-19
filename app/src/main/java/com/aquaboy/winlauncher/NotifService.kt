package com.aquaboy.winlauncher

import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Jumlah notifikasi aktif per aplikasi, untuk badge di ikon. */
object Badges {
    @Volatile var counts: Map<String, Int> = emptyMap()
    @Volatile var connected = false
    @Volatile var onChange: (() -> Unit)? = null
    @Volatile var onPosted: ((Info) -> Unit)? = null

    class Info(val pkg: String, val title: String, val text: String)

    fun count(pkg: String): Int = counts[pkg] ?: 0
}

/**
 * Membaca notifikasi yang sedang tampil: jumlahnya untuk badge, dan judul/isi notifikasi baru untuk Dynamic Island (tidak disimpan).
 * Aktif setelah pengguna memberi "Akses notifikasi" di Pengaturan Android.
 */
class NotifService : NotificationListenerService() {

    override fun onListenerConnected() {
        Badges.connected = true
        recount()
    }

    override fun onListenerDisconnected() {
        Badges.connected = false
    }

    private val lastText = HashMap<String, String>()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        recount()
        val n = sbn ?: return
        try {
            val no = n.notification
            if (n.isOngoing || n.packageName == packageName) return
            if (no.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
            if (no.category == Notification.CATEGORY_TRANSPORT || no.category == Notification.CATEGORY_PROGRESS) return
            val ex = no.extras
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
            if (title.isEmpty() && text.isEmpty()) return
            val sig = "$title|$text"
            if (lastText[n.key] == sig) return
            lastText[n.key] = sig
            if (lastText.size > 200) lastText.clear()
            val info = Badges.Info(n.packageName, title, text)
            Handler(Looper.getMainLooper()).post { Badges.onPosted?.invoke(info) }
        } catch (e: Exception) {
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        recount()
    }

    private fun recount() {
        val list = try {
            activeNotifications
        } catch (e: Exception) {
            null
        } ?: return
        val m = HashMap<String, Int>()
        for (n in list) {
            if (n.isOngoing) continue
            if (n.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            m[n.packageName] = (m[n.packageName] ?: 0) + 1
        }
        if (m != Badges.counts) {
            Badges.counts = m
            Handler(Looper.getMainLooper()).post { Badges.onChange?.invoke() }
        }
    }
}
