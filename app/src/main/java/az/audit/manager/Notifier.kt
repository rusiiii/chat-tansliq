package az.audit.manager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/** İş gedərkən bildiriş panelində daimi bildiriş: Fasilə / Davam et / Dayandır. */
object Notifier {
    private const val CH = "auditoriya_run"
    private const val ID = 4711
    const val A_PAUSE = "az.audit.manager.PAUSE"
    const val A_RESUME = "az.audit.manager.RESUME"
    const val A_STOP = "az.audit.manager.STOP"
    private var lastKey = ""

    private fun title(): String = when {
        StoryStore.smActive || Store.mode == "send" -> "Mesaj göndər"
        Store.mode == "tag" -> "Hashtag"
        Store.mode == "act" -> "Etkileşim"
        Store.mode == "story" -> if (StoryStore.likeMode) "Like" else "Story izlə"
        Store.mode == "unfollow" -> "Unfollow"
        Store.mode == "dm" -> "Mesaj sil"
        Store.mode == "withdraw" -> "Sorğu geri çək"
        Store.mode == "account" -> "Hesaba keçid"
        else -> "Follow"
    }

    private fun pi(ctx: Context, action: String, code: Int): PendingIntent {
        val i = Intent(ctx, NotifReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(ctx, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    @Suppress("DEPRECATION")
    fun update(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val st = Store.state
            if (st != "running" && st != "paused") {
                nm.cancel(ID); lastKey = ""
                return
            }
            val body = if (st == "paused") "Fasilədə" else Store.statusText
            val key = "$st|${title()}|$body"
            if (key == lastKey) return
            lastKey = key
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(CH, "İş gedişi", NotificationManager.IMPORTANCE_LOW))
            }
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH) else Notification.Builder(ctx)
            b.setSmallIcon(R.drawable.ic_group)
                .setContentTitle("Auditoriya İdarəsi · ${title()}")
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(open)
            if (st == "paused") b.addAction(Notification.Action.Builder(null, "Davam et", pi(ctx, A_RESUME, 2)).build())
            else b.addAction(Notification.Action.Builder(null, "Fasilə", pi(ctx, A_PAUSE, 1)).build())
            b.addAction(Notification.Action.Builder(null, "Dayandır", pi(ctx, A_STOP, 3)).build())
            nm.notify(ID, b.build())
        } catch (e: Exception) {
        }
    }

    fun reset() { lastKey = "" }

    /** Məhdudiyyət/problem olanda ayrıca (səsli) bildiriş: proqramı açmadan xəbər olsun. */
    @Suppress("DEPRECATION")
    fun alert(ctx: Context, text: String, strong: Boolean = false) {
        if (strong) shake(ctx)
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val chId = if (strong) "auditoriya_alert_v2" else "auditoriya_alert"
            if (Build.VERSION.SDK_INT >= 26) {
                val ch = NotificationChannel(chId, if (strong) "Məhdudiyyət (səs + titrəmə)" else "Xəbərdarlıqlar",
                    if (strong) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT)
                if (strong) { ch.enableVibration(true); ch.vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 900) }
                nm.createNotificationChannel(ch)
            }
            val open = PendingIntent.getActivity(
                ctx, 5, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, chId) else Notification.Builder(ctx)
            b.setSmallIcon(R.drawable.ic_group)
                .setContentTitle(if (strong) "Auditoriya İdarəsi · MƏHDUDİYYƏT" else "Auditoriya İdarəsi · Bildiriş")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(open)
            nm.notify(if (strong) 4712 else 4713, b.build())
        } catch (e: Exception) {
        }
    }

    /** Məhdudiyyət gələndə dərhal: telefon titrəsin və səs çalınsın (bildiriş səssiz olsa belə). */
    @Suppress("DEPRECATION")
    private fun shake(ctx: Context) {
        try {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
            val pat = longArrayOf(0, 600, 300, 600, 300, 900)
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(android.os.VibrationEffect.createWaveform(pat, -1)) else v.vibrate(pat, -1)
        } catch (e: Exception) { }
        try {
            val uri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
            val rt = android.media.RingtoneManager.getRingtone(ctx, uri)
            rt?.play()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ try { rt?.stop() } catch (e: Exception) { } }, 4000L)
        } catch (e: Exception) { }
    }
}

class NotifReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val s = FollowService.instance ?: return
        when (intent.action) {
            Notifier.A_PAUSE -> s.pause()
            Notifier.A_RESUME -> s.resume()
            Notifier.A_STOP -> { s.stopAll(); StoryStore.save() }
        }
        Notifier.reset()
        Notifier.update(context)
    }
}
