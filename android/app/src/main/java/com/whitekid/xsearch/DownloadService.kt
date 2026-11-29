package com.whitekid.xsearch

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/** Keeps downloads running while x-search is in the background and shows their progress in the notification shade. */
class DownloadService : Service() {
    companion object {
        const val ACT_PAUSE_ALL = "com.whitekid.xsearch.PAUSE_ALL"
        const val ACT_RESUME_ALL = "com.whitekid.xsearch.RESUME_ALL"
        const val NOTE_ID = 7001
    }

    private val h = Handler(Looper.getMainLooper())
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (DownloadEngine.activeCount() == 0) {
                running = false
                stopForeground(Service.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTE_ID, Notif.progress(this@DownloadService))
            } catch (e: Exception) { }
            h.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DownloadEngine.init(applicationContext)
        Notif.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val act = intent?.action
        if (act == ACT_PAUSE_ALL) DownloadEngine.pauseAll()
        if (act == ACT_RESUME_ALL) DownloadEngine.resumeAll()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTE_ID, Notif.progress(this), type)
        if (act == ACT_PAUSE_ALL) Notif.paused(this)
        if (!running) {
            running = true
            h.post(tick)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        running = false
        super.onDestroy()
    }
}

/** All notifications used by downloads. */
object Notif {
    private const val CH_PROGRESS = "xs_dl_progress"
    private const val CH_DONE = "xs_dl_done"
    private const val PAUSED_ID = 7002

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH_PROGRESS, "Downloads in progress", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CH_DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    private fun flags(): Int = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun openScreen(ctx: Context, act: String?, id: Long): PendingIntent {
        val i = DownloadsActivity.intentFor(ctx, act, id)
        return PendingIntent.getActivity(ctx, (id % 100000L).toInt() + 10, i, flags())
    }

    private fun serviceAction(ctx: Context, action: String, code: Int): PendingIntent {
        val i = Intent(ctx, DownloadService::class.java).setAction(action)
        return PendingIntent.getForegroundService(ctx, code, i, flags())
    }

    /** the ongoing "Downloading..." notification */
    fun progress(ctx: Context): android.app.Notification {
        ensureChannels(ctx)
        val act = DownloadEngine.active()
        var got = 0L
        var all = 0L
        var unknown = false
        for (d in act) {
            got += d.done
            if (d.total > 0) all += d.total else unknown = true
        }
        val title: String
        val text: String
        if (act.size == 1) {
            val d = act[0]
            title = "Downloading " + d.title.ifBlank { d.name }
            text = Fmt.shortLine(d)
        } else if (act.isEmpty()) {
            title = "Finishing up\u2026"
            text = ""
        } else {
            title = "Downloading " + act.size + " files"
            text = Fmt.size(got) + if (all > 0 && !unknown) " of " + Fmt.size(all) else ""
        }
        val b = NotificationCompat.Builder(ctx, CH_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openScreen(ctx, null, -1L))
            .addAction(0, "Pause all", serviceAction(ctx, DownloadService.ACT_PAUSE_ALL, 1))
        if (all > 0 && !unknown) b.setProgress(100, (got * 100 / all).toInt(), false)
        else b.setProgress(0, 0, true)
        return b.build()
    }

    /** shown after "Pause all" so you can continue from the notification shade */
    fun paused(ctx: Context) {
        try {
            ensureChannels(ctx)
            val n = NotificationCompat.Builder(ctx, CH_DONE)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Downloads paused")
                .setContentText("Tap Continue to carry on where they stopped")
                .setAutoCancel(true)
                .setContentIntent(openScreen(ctx, null, -1L))
                .addAction(0, "Continue", serviceAction(ctx, DownloadService.ACT_RESUME_ALL, 2))
                .build()
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(PAUSED_ID, n)
        } catch (e: Exception) { }
    }

    private fun doneId(d: DlItem): Int = (d.id % 1000000L).toInt() + 100

    /** "Download complete - tap to install" */
    fun done(ctx: Context, d: DlItem) {
        try {
            ensureChannels(ctx)
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(PAUSED_ID)
            val act = if (d.isApk) "install" else "open"
            val n = NotificationCompat.Builder(ctx, CH_DONE)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(if (d.isApk) "Download complete" else "Downloaded")
                .setContentText(d.title.ifBlank { d.name } + if (d.isApk) " \u2013 tap to install" else "")
                .setAutoCancel(true)
                .setContentIntent(openScreen(ctx, act, d.id))
                .build()
            nm.notify(doneId(d), n)
        } catch (e: Exception) { }
    }

    fun cancelDone(ctx: Context, d: DlItem) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(doneId(d))
        } catch (e: Exception) { }
    }
}
