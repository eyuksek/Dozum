package com.dozum.app;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Veriyi telefonda tek dosyada tutar. Ekran, alarm ve bildirim düğmeleri hep buradan geçer. */
final class Store {
    private static Core core;

    private Store() {}

    private static AtomicFile file(Context c) { return new AtomicFile(new File(c.getFilesDir(), "dozum.json")); }

    private static Core core(Context c) {
        if (core != null) return core;
        AtomicFile f = file(c);
        // openRead yarım kalmış yazmadan önceki sağlam kopyayı da geri getirir.
        String text = "";
        try {
            text = new String(f.readFully(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.i("Dozum", "Kayıt dosyası yok, boş başlanıyor");
        }
        try {
            core = new Core(text);
        } catch (RuntimeException e) {
            Log.e("Dozum", "Kayıt okunamadı, kenara alınıyor", e);
            f.getBaseFile().renameTo(new File(c.getFilesDir(), "dozum-bozuk-" + System.currentTimeMillis() + ".json"));
            core = new Core("");
        }
        return core;
    }

    private static void persist(Context c) throws IOException {
        AtomicFile f = file(c);
        FileOutputStream o = f.startWrite();
        try {
            o.write(core.dump().getBytes(StandardCharsets.UTF_8));
            f.finishWrite(o);
        } catch (IOException e) {
            f.failWrite(o);
            throw e;
        }
    }

    /** Bir işlemi çalıştırır, kaydeder, bildirimleri ve alarmı günceller. Sonuç JSON: {ok, data|error}. */
    static synchronized String call(Context c, String method, String args) {
        Map<String, Object> r = new LinkedHashMap<>();
        try {
            Object data = core(c).call(method, args == null || args.isEmpty() ? new LinkedHashMap<String, Object>() : Json.obj(args), LocalDateTime.now());
            String out = Json.write(data);
            sync(c);
            return "{\"ok\":true,\"data\":" + out + "}";
        } catch (IllegalArgumentException e) {
            r.put("error", e.getMessage());
        } catch (IOException | RuntimeException e) {
            Log.e("Dozum", method, e);
            r.put("error", "Bir sorun oluştu, işlem kaydedilemedi");
        }
        r.put("ok", false);
        return Json.write(r);
    }

    /** Zamanı gelen bildirimleri gösterir, dosyayı yazar, bir sonraki alarmı kurar. */
    static synchronized void sync(Context c) throws IOException {
        Core k = core(c);
        LocalDateTime now = LocalDateTime.now();
        try {
            List<Core.Note> notes = k.tick(now);
            Notifier.clearDone(c, k, now);
            for (Core.Note n : notes) Notifier.show(c, n, Boolean.TRUE.equals(k.settings().get("hideOnLock")));
            persist(c);
        } finally {
            AlarmReceiver.schedule(c, k.nextEvent(now));
        }
    }
}
