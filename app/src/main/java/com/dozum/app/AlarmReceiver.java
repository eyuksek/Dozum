package com.dozum.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

/** Alarm çaldığında ve bildirim düğmelerine basıldığında çalışır. */
public final class AlarmReceiver extends BroadcastReceiver {
    static final String TAKE = "al", SKIP = "atla", SNOOZE = "ertele", BOX = "kutu", WAKE = "uyan";

    @Override
    public void onReceive(Context c, Intent i) {
        String what = i.getAction() == null ? WAKE : i.getAction();
        String key = i.getStringExtra("key");
        Map<String, Object> a = new LinkedHashMap<>();
        if (key != null) a.put(what.equals(BOX) ? "id" : "key", key);
        switch (what) {
            case TAKE: a.put("status", "taken"); Store.call(c, "slot", Json.write(a)); break;
            case SKIP: a.put("status", "skipped"); Store.call(c, "slot", Json.write(a)); break;
            case SNOOZE: Store.call(c, "snooze", Json.write(a)); break;
            case BOX: a.put("add", i.getDoubleExtra("box", 0)); Store.call(c, "stock", Json.write(a)); break;
            default: wake(c);
        }
        if (key != null) Notifier.cancel(c, key);
        MainActivity.refresh();
    }

    static void wake(Context c) {
        try {
            Store.sync(c);
        } catch (Exception e) {
            Log.e("Dozum", "Alarm işlenemedi", e);
        }
    }

    static boolean canExact(Context c) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    static void schedule(Context c, LocalDateTime when) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent p = PendingIntent.getBroadcast(c, 0, new Intent(c, AlarmReceiver.class).setAction(WAKE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (when == null) {
            am.cancel(p);
            return;
        }
        long ms = when.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        try {
            if (canExact(c)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p);
                return;
            }
        } catch (SecurityException e) {
            Log.w("Dozum", "Tam zamanlı alarm izni yok", e);
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p);
    }
}
