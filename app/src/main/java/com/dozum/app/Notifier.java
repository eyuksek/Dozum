package com.dozum.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.service.notification.StatusBarNotification;

import java.time.LocalDateTime;

final class Notifier {
    static final String DOSE = "doz", STOCK = "stok", SUMMARY = "ozet";

    private Notifier() {}

    private static NotificationManager nm(Context c) { return c.getSystemService(NotificationManager.class); }

    static void channels(Context c) {
        NotificationChannel d = new NotificationChannel(DOSE, "İlaç saatleri", NotificationManager.IMPORTANCE_HIGH);
        d.setDescription("İlaç zamanı geldiğinde sesli ve titreşimli uyarı");
        d.enableVibration(true);
        d.setVibrationPattern(new long[]{0, 400, 200, 400});
        NotificationChannel s = new NotificationChannel(STOCK, "Azalan ilaçlar", NotificationManager.IMPORTANCE_HIGH);
        s.setDescription("İlacın bitmesine az kaldığında uyarı");
        NotificationChannel o = new NotificationChannel(SUMMARY, "Günlük / haftalık özet", NotificationManager.IMPORTANCE_DEFAULT);
        nm(c).createNotificationChannel(d);
        nm(c).createNotificationChannel(s);
        nm(c).createNotificationChannel(o);
    }

    private static Notification.Action action(Context c, String title, String what, Core.Note n) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(what)
                .setData(Uri.fromParts("dozum", what + "/" + n.key, null))   // her düğme kendi PendingIntent'ini alsın
                .putExtra("key", n.key).putExtra("box", n.box);
        PendingIntent p = PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, title, p).build();
    }

    static void show(Context c, Core.Note n, boolean hide) {
        channels(c);
        boolean dose = n.type.equals("dose");
        String ch = dose ? DOSE : n.type.equals("stock") ? STOCK : SUMMARY;
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String first = n.body.split("\n")[0];
        Notification.Builder b = new Notification.Builder(c, ch)
                .setSmallIcon(R.drawable.ic_note)
                .setColor(c.getColor(R.color.brand))
                .setContentTitle(n.title)
                .setContentText(first)
                .setStyle(new Notification.BigTextStyle().bigText(n.body))
                .setContentIntent(open)
                .setCategory(dose ? Notification.CATEGORY_ALARM : Notification.CATEGORY_REMINDER)
                .setAutoCancel(!dose);
        if (hide) {
            b.setVisibility(Notification.VISIBILITY_PRIVATE);
            b.setPublicVersion(new Notification.Builder(c, ch).setSmallIcon(R.drawable.ic_note)
                    .setContentTitle("Dozum").setContentText("Yeni hatırlatman var").build());
        } else {
            b.setVisibility(Notification.VISIBILITY_PUBLIC);
        }
        if (dose) {
            b.addAction(action(c, n.title.contains("ilacın zamanı") ? "Hepsini aldım" : "Aldım", AlarmReceiver.TAKE, n));
            b.addAction(action(c, "Ertele", AlarmReceiver.SNOOZE, n));
            b.addAction(action(c, "Atla", AlarmReceiver.SKIP, n));
        } else if (n.type.equals("stock") && n.box > 0) {
            b.addAction(action(c, "Yeni kutu aldım (+" + Core.fmt(n.box) + ")", AlarmReceiver.BOX, n));
        }
        nm(c).notify(n.key, 1, b.build());
    }

    static void cancel(Context c, String key) { nm(c).cancel(key, 1); }

    /** Uygulama içinden işaretlenen dozların bildirimini kaldırır. */
    static void clearDone(Context c, Core core, LocalDateTime now) {
        for (StatusBarNotification s : nm(c).getActiveNotifications()) {
            String tag = s.getTag();
            if (tag != null && tag.matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d") && !core.slotPending(tag, now)) cancel(c, tag);
        }
    }

    static void test(Context c) {
        Core.Note n = new Core.Note();
        n.type = "summary";
        n.key = "deneme";
        n.title = "Deneme bildirimi";
        n.body = "Bunu görüyorsan bildirimler çalışıyor.";
        show(c, n, false);
    }
}
