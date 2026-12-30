package com.dozum.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Yeniden başlatma, saat/dilim değişikliği ve güncellemeden sonra alarmı yeniden kurar. */
public final class SystemReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        AlarmReceiver.wake(c);
    }
}
