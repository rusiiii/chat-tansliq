package az.rusiiii.smm;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        MainActivity.createChannel(ctx);
        int id = intent.getIntExtra("id", 0);
        String title = intent.getStringExtra("title");
        String body = intent.getStringExtra("body");

        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(ctx, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(ctx, MainActivity.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title != null ? title : "SMM Köməkçisi")
                .setContentText(body != null ? body : "")
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build();

        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm != null) {
            try {
                nm.notify(id, n);
            } catch (SecurityException ignored) {
                // Bildiriş icazəsi verilməyibsə, səssizcə keç.
            }
        }
    }
}
