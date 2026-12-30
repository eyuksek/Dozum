package com.dozum.app;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Uygulamanın bütün mantığı: doz planı, kayıtlar, stok hesabı ve hangi bildirimin ne zaman çıkacağı.
 * Android'e bağımlı değildir; saat dışarıdan verilir, bu yüzden bilgisayarda test edilebilir.
 *
 * Temel kural: saati gelmiş her doz "kayda" (log) dönüşür; gelecekteki dozlar plandan hesaplanır.
 * Böylece plan sonradan değişse de geçmiş bozulmaz.
 */
final class Core {

    /** Gösterilecek bir bildirim. */
    static final class Note {
        String type;   // dose | stock | summary
        String key;    // dose: yyyy-MM-ddTHH:mm, stock: ilaç kimliği
        String title;
        String body;
        double box;    // stock: "yeni kutu" düğmesinin ekleyeceği miktar
    }

    static final String[] DAYS = {"Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar"};
    static final String[] MONTHS = {"Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz",
            "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"};

    private static final int HORIZON = 800;      // ileriye en fazla bakılacak gün
    private static final int KEEP_DAYS = 400;    // kayıtların saklanacağı süre
    private static final int STALE_HOURS = 12;   // bundan eski dozlar için artık bildirim çıkarma

    private Map<String, Object> st;

    Core(String json) {
        st = json == null || json.isEmpty() ? new LinkedHashMap<String, Object>() : Json.obj(json);
        fillDefaults();
    }

    String dump() { return Json.write(st); }

    private void fillDefaults() {
        if (!(st.get("meds") instanceof List)) st.put("meds", new ArrayList<>());
        if (!(st.get("logs") instanceof List)) st.put("logs", new ArrayList<>());
        if (!(st.get("snooze") instanceof Map)) st.put("snooze", new LinkedHashMap<String, Object>());
        if (!(st.get("settings") instanceof Map)) st.put("settings", new LinkedHashMap<String, Object>());
        if (!(st.get("seq") instanceof Number)) st.put("seq", 1.0);
        Map<String, Object> s = settings();
        def(s, "repeatMin", 10.0);
        def(s, "repeatCount", 3.0);
        def(s, "snoozeMin", 15.0);
        def(s, "stockTime", "10:00");
        def(s, "summary", "off");
        def(s, "summaryTime", "09:00");
        def(s, "summaryDay", 1.0);
        def(s, "hideOnLock", Boolean.FALSE);
    }

    private static void def(Map<String, Object> m, String k, Object v) {
        if (m.get(k) == null) m.put(k, v);
    }

    // ---------------------------------------------------------------- yardımcılar

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) { return (Map<String, Object>) o; }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return o instanceof List ? (List<Object>) o : new ArrayList<Object>();
    }

    private List<Object> meds() { return list(st.get("meds")); }
    private List<Object> logs() { return list(st.get("logs")); }
    Map<String, Object> settings() { return map(st.get("settings")); }
    private Map<String, Object> snoozes() { return map(st.get("snooze")); }

    private static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? "" : String.valueOf(v);
    }

    private static double num(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v instanceof Number ? ((Number) v).doubleValue() : 0;
    }

    private static int in(Map<String, Object> m, String k) { return (int) Math.round(num(m, k)); }

    private static boolean yes(Map<String, Object> m, String k) { return Boolean.TRUE.equals(m.get(k)); }

    private static double r2(double v) { return Math.round(v * 100) / 100.0; }

    private String newId() {
        double n = num(st, "seq") + 1;
        st.put("seq", n);
        return "k" + (long) n;
    }

    private Map<String, Object> med(String id) {
        for (Object o : meds()) if (str(map(o), "id").equals(id)) return map(o);
        return null;
    }

    private Map<String, Object> needMed(String id) {
        Map<String, Object> m = med(id);
        if (m == null) throw new IllegalArgumentException("İlaç bulunamadı");
        return m;
    }

    private Map<String, Object> log(String medId, String d, String t) {
        List<Object> ls = logs();
        for (int i = ls.size() - 1; i >= 0; i--) {
            Map<String, Object> l = map(ls.get(i));
            if (str(l, "med").equals(medId) && str(l, "d").equals(d) && str(l, "t").equals(t) && !yes(l, "prn")) return l;
        }
        return null;
    }

    static String fmt(double v) {
        v = r2(v);
        String s = v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
        return s.replace('.', ',');
    }

    static String dateText(LocalDate d) {
        return d.getDayOfMonth() + " " + MONTHS[d.getMonthValue() - 1] + " " + DAYS[d.getDayOfWeek().getValue() - 1];
    }

    private static String relDay(LocalDate d, LocalDate today) {
        long n = ChronoUnit.DAYS.between(today, d);
        if (n == 0) return "Bugün";
        if (n == 1) return "Yarın";
        if (n == -1) return "Dün";
        return dateText(d);
    }

    private static String hm(LocalTime t) {
        return (t.getHour() < 10 ? "0" : "") + t.getHour() + ":" + (t.getMinute() < 10 ? "0" : "") + t.getMinute();
    }

    private static LocalDateTime at(String d, String t) {
        return LocalDateTime.of(LocalDate.parse(d), LocalTime.parse(t));
    }

    private static String amount(Map<String, Object> m, double a) { return fmt(a) + " " + str(m, "unit"); }

    private static String fullName(Map<String, Object> m) {
        String s = str(m, "strength");
        return s.isEmpty() ? str(m, "name") : str(m, "name") + " " + s;
    }

    // ---------------------------------------------------------------- plan

    /** İlacın verilen gündeki dozları: [{t:"08:00", a:1}], saate göre sıralı. */
    private static List<Map<String, Object>> plan(Map<String, Object> m, LocalDate date) {
        List<Map<String, Object>> out = new ArrayList<>();
        String kind = str(m, "kind");
        if (kind.equals("prn") || yes(m, "paused")) return out;
        LocalDate start = LocalDate.parse(str(m, "start"));
        if (date.isBefore(start)) return out;
        if (!str(m, "end").isEmpty() && date.isAfter(LocalDate.parse(str(m, "end")))) return out;
        long n = ChronoUnit.DAYS.between(start, date);
        boolean on;
        switch (kind) {
            case "week": {
                on = false;
                for (Object d : list(m.get("days")))
                    if (((Number) d).intValue() == date.getDayOfWeek().getValue()) on = true;
                break;
            }
            case "interval": on = n % Math.max(1, in(m, "every")) == 0; break;
            case "cycle": on = n % Math.max(1, in(m, "on") + in(m, "off")) < in(m, "on"); break;
            default: on = true;
        }
        if (on) for (Object o : list(m.get("times"))) out.add(map(o));
        return out;
    }

    /** Saati gelmiş dozları "bekliyor" kaydına çevirir. */
    private void materialize(LocalDateTime now) {
        for (Object o : meds()) {
            Map<String, Object> m = map(o);
            LocalDateTime from = LocalDateTime.parse(str(m, "matUntil"));
            if (from.isBefore(now)) {
                LocalDate d = from.toLocalDate();
                LocalDate min = now.toLocalDate().minusDays(60);
                if (d.isBefore(min)) d = min;
                for (; !d.isAfter(now.toLocalDate()); d = d.plusDays(1)) {
                    for (Map<String, Object> p : plan(m, d)) {
                        LocalDateTime when = at(d.toString(), str(p, "t"));
                        if (when.isAfter(from) && !when.isAfter(now) && log(str(m, "id"), d.toString(), str(p, "t")) == null)
                            addLog(m, d.toString(), str(p, "t"), num(p, "a"), "pending");
                    }
                }
            }
            // Saat geri alınmışsa da şimdiye çekilir; anahtarlar aynı olduğundan doz iki kez yazılmaz.
            m.put("matUntil", now.toString());
        }
    }

    private Map<String, Object> addLog(Map<String, Object> m, String d, String t, double a, String status) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", newId());
        l.put("med", str(m, "id"));
        l.put("name", fullName(m));
        l.put("unit", str(m, "unit"));
        l.put("form", str(m, "form"));
        l.put("color", str(m, "color"));
        l.put("d", d);
        l.put("t", t);
        l.put("a", a);
        l.put("status", status);
        l.put("used", 0.0);
        l.put("at", "");
        logs().add(l);
        return l;
    }

    private void setStatus(Map<String, Object> l, String status, LocalDateTime now) {
        Map<String, Object> m = med(str(l, "med"));
        // Önce varsa önceki stok düşüşünü geri koy, sonra yenisini uygula.
        if (m != null && num(l, "used") > 0) m.put("stock", r2(num(m, "stock") + num(l, "used")));
        l.put("used", 0.0);
        if (status.equals("taken") && m != null && yes(m, "stockOn")) {
            double u = Math.min(num(m, "stock"), num(l, "a"));
            l.put("used", r2(u));
            m.put("stock", r2(num(m, "stock") - u));
        }
        l.put("status", status);
        l.put("at", status.equals("pending") ? "" : now.toString());
    }

    // ---------------------------------------------------------------- stok

    /**
     * Eldeki stokla karşılanamayan ilk dozun günü; stok tedaviye yetiyorsa null.
     * Bugün işaretlenmemiş dozlar henüz alınacakmış gibi sayılır.
     */
    private LocalDate runOut(Map<String, Object> m, LocalDate today) {
        if (!yes(m, "stockOn") || str(m, "kind").equals("prn") || yes(m, "paused")) return null;
        double left = num(m, "stock");
        String id = str(m, "id");
        for (Object o : logs()) {
            Map<String, Object> l = map(o);
            if (str(l, "med").equals(id) && str(l, "d").equals(today.toString()) && str(l, "status").equals("pending")) {
                left -= num(l, "a");
                if (left < -0.001) return today;
            }
        }
        LocalDateTime mat = LocalDateTime.parse(str(m, "matUntil"));
        for (int i = 0; i < HORIZON; i++) {
            LocalDate d = today.plusDays(i);
            for (Map<String, Object> p : plan(m, d)) {
                if (i == 0 && (!at(d.toString(), str(p, "t")).isAfter(mat) || log(id, d.toString(), str(p, "t")) != null)) continue;
                left -= num(p, "a");
                if (left < -0.001) return d;
            }
        }
        return null;
    }

    private boolean isLow(Map<String, Object> m, LocalDate today) {
        if (!yes(m, "stockOn") || yes(m, "paused")) return false;
        if (str(m, "kind").equals("prn")) return num(m, "stock") <= num(m, "lowQty");
        LocalDate r = runOut(m, today);
        return r != null && ChronoUnit.DAYS.between(today, r) <= in(m, "lowDays");
    }

    private String stockText(Map<String, Object> m, LocalDate today) {
        String have = num(m, "stock") > 0 ? "Elinde " + amount(m, num(m, "stock")) + " var." : "Elinde hiç kalmadı.";
        if (str(m, "kind").equals("prn")) return have;
        LocalDate r = runOut(m, today);
        if (r == null) return have;
        long n = ChronoUnit.DAYS.between(today, r);
        if (n == 0) return have + " Bugünkü doza yetmiyor.";
        if (n == 1) return have + " Yarınki doza yetmiyor.";
        return have + " İlk eksik doz: " + dateText(r) + ".";
    }

    /** Son kullanma tarihine kalan gün; tarih yoksa null. */
    private static Long expiryDays(Map<String, Object> m, LocalDate today) {
        String e = str(m, "expiry");
        return e.isEmpty() ? null : (Long) ChronoUnit.DAYS.between(today, LocalDate.parse(e));
    }

    // ---------------------------------------------------------------- bildirim zamanlaması

    private LocalDateTime slotBase(String key) {
        Object s = snoozes().get(key);
        return LocalDateTime.parse(s == null ? key : String.valueOf(s));
    }

    private List<LocalDateTime> slotEvents(String key) {
        List<LocalDateTime> out = new ArrayList<>();
        LocalDateTime b = slotBase(key);
        out.add(b);
        int every = in(settings(), "repeatMin");
        if (every > 0) for (int k = 1; k <= in(settings(), "repeatCount"); k++) out.add(b.plusMinutes((long) k * every));
        return out;
    }

    /** İşaretlenmemiş yakın tarihli dozlar, saat grubuna göre. */
    private TreeMap<String, List<Map<String, Object>>> pendingSlots(LocalDateTime now) {
        TreeMap<String, List<Map<String, Object>>> out = new TreeMap<>();
        for (Object o : logs()) {
            Map<String, Object> l = map(o);
            if (!str(l, "status").equals("pending")) continue;
            Map<String, Object> m = med(str(l, "med"));
            if (m == null || yes(m, "paused")) continue;
            String key = str(l, "d") + "T" + str(l, "t");
            if (slotBase(key).isBefore(now.minusHours(STALE_HOURS))) continue;
            if (!out.containsKey(key)) out.put(key, new ArrayList<Map<String, Object>>());
            out.get(key).add(l);
        }
        return out;
    }

    boolean slotPending(String key, LocalDateTime now) { return pendingSlots(now).containsKey(key); }

    private static LocalDateTime lastDaily(LocalTime t, LocalDateTime now) {
        LocalDateTime x = LocalDateTime.of(now.toLocalDate(), t);
        return x.isAfter(now) ? x.minusDays(1) : x;
    }

    private LocalDateTime lastSummary(LocalDateTime now) {
        LocalDateTime x = lastDaily(LocalTime.parse(str(settings(), "summaryTime")), now);
        if (str(settings(), "summary").equals("weekly"))
            while (x.getDayOfWeek().getValue() != in(settings(), "summaryDay")) x = x.minusDays(1);
        return x;
    }

    /** Son çağrıdan bu yana zamanı gelen bildirimleri üretir. */
    List<Note> tick(LocalDateTime now) {
        now = now.truncatedTo(ChronoUnit.SECONDS);
        materialize(now);
        LocalDateTime last = str(st, "lastTick").isEmpty() ? now : LocalDateTime.parse(str(st, "lastTick"));
        if (last.isAfter(now)) last = now;
        LocalDate today = now.toLocalDate();
        List<Note> out = new ArrayList<>();

        for (Map.Entry<String, List<Map<String, Object>>> e : pendingSlots(now).entrySet()) {
            boolean due = false;
            for (LocalDateTime x : slotEvents(e.getKey())) if (x.isAfter(last) && !x.isAfter(now)) due = true;
            if (due) out.add(doseNote(e.getKey(), e.getValue(), now));
        }

        if (lastDaily(LocalTime.parse(str(settings(), "stockTime")), now).isAfter(last)) {
            for (Object o : meds()) {
                Map<String, Object> m = map(o);
                if (isLow(m, today)) {
                    Note n = new Note();
                    n.type = "stock";
                    n.key = str(m, "id");
                    n.title = lowTitle(m, today);
                    n.body = stockText(m, today) + " Yeni kutu almayı unutma.";
                    n.box = num(m, "box");
                    out.add(n);
                }
                Long x = expiryDays(m, today);
                if (x != null && !yes(m, "paused") && (x == 30 || x == 7 || x == 0)) {
                    Note n = new Note();
                    n.type = "stock";
                    n.key = "son-" + str(m, "id");
                    n.title = fullName(m) + ": son kullanma tarihi " + (x == 0 ? "bugün" : "yaklaşıyor");
                    n.body = "Son kullanma tarihi: " + dateText(LocalDate.parse(str(m, "expiry"))) + ".";
                    out.add(n);
                }
            }
        }

        if (!str(settings(), "summary").equals("off") && lastSummary(now).isAfter(last)) {
            Note n = summaryNote(now);
            if (n != null) out.add(n);
        }

        st.put("lastTick", now.toString());
        prune(now);
        return out;
    }

    private String lowTitle(Map<String, Object> m, LocalDate today) {
        if (num(m, "stock") <= 0) return fullName(m) + " bitti";
        if (str(m, "kind").equals("prn")) return fullName(m) + " azaldı";
        LocalDate r = runOut(m, today);
        long n = r == null ? 0 : ChronoUnit.DAYS.between(today, r);
        if (n <= 0) return fullName(m) + " bugün bitiyor";
        return fullName(m) + ": bitmesine " + n + " gün kaldı";
    }

    private Note doseNote(String key, List<Map<String, Object>> ls, LocalDateTime now) {
        Note n = new Note();
        n.type = "dose";
        n.key = key;
        String t = key.substring(11);
        LocalDateTime when = LocalDateTime.parse(key);
        boolean late = when.plusMinutes(1).isBefore(now);
        String prefix = when.toLocalDate().equals(now.toLocalDate()) ? t : relDay(when.toLocalDate(), now.toLocalDate()) + " " + t;
        if (ls.size() == 1) n.title = (late ? "Hatırlatma: " : "") + str(ls.get(0), "name");
        else n.title = (late ? "Hatırlatma: " : "") + ls.size() + " ilacın zamanı geldi";
        StringBuilder b = new StringBuilder();
        for (Map<String, Object> l : ls) {
            if (b.length() > 0) b.append('\n');
            if (ls.size() == 1) b.append(prefix).append(" · ");
            else b.append(str(l, "name")).append(" · ");
            b.append(fmt(num(l, "a"))).append(' ').append(str(l, "unit"));
            Map<String, Object> m = med(str(l, "med"));
            String f = m == null ? "" : foodText(str(m, "food"));
            if (!f.isEmpty()) b.append(" · ").append(f);
            if (ls.size() == 1 && m != null && !str(m, "note").isEmpty()) b.append('\n').append(str(m, "note"));
        }
        n.body = b.toString();
        return n;
    }

    static String foodText(String f) {
        switch (f) {
            case "empty": return "aç karnına";
            case "full": return "tok karnına";
            case "with": return "yemekle birlikte";
            default: return "";
        }
    }

    private Note summaryNote(LocalDateTime now) {
        boolean weekly = str(settings(), "summary").equals("weekly");
        LocalDate today = now.toLocalDate();
        Note n = new Note();
        n.type = "summary";
        n.key = "ozet";
        StringBuilder b = new StringBuilder();
        if (weekly) {
            int[] c = counts(today.minusDays(7), today.minusDays(1), null);
            int all = c[0] + c[1] + c[2];
            n.title = "Haftalık ilaç özeti";
            if (all > 0) b.append("Geçen hafta ").append(all).append(" dozun ").append(c[0]).append(" tanesi alındı.");
            int next = 0;
            for (Object o : meds()) for (int i = 0; i < 7; i++) next += plan(map(o), today.plusDays(i)).size();
            if (next > 0) line(b, "Bu hafta planda " + next + " doz var.");
        } else {
            n.title = "Bugünkü ilaçların";
            TreeMap<String, List<String>> by = new TreeMap<>();
            for (Object o : meds()) for (Map<String, Object> p : plan(map(o), today)) {
                if (!by.containsKey(str(p, "t"))) by.put(str(p, "t"), new ArrayList<String>());
                by.get(str(p, "t")).add(str(map(o), "name"));
            }
            for (Map.Entry<String, List<String>> e : by.entrySet()) line(b, e.getKey() + "  " + String.join(", ", e.getValue()));
        }
        for (Object o : meds()) if (isLow(map(o), today)) line(b, lowTitle(map(o), today) + ".");
        n.body = b.toString();
        return b.length() == 0 ? null : n;
    }

    private static void line(StringBuilder b, String s) {
        if (b.length() > 0) b.append('\n');
        b.append(s);
    }

    private LocalDateTime nextDose(Map<String, Object> m, LocalDateTime now) {
        for (int i = 0; i < HORIZON; i++) {
            LocalDate d = now.toLocalDate().plusDays(i);
            LocalDateTime best = null;
            for (Map<String, Object> p : plan(m, d)) {
                LocalDateTime x = at(d.toString(), str(p, "t"));
                if (x.isAfter(now) && (best == null || x.isBefore(best)) && log(str(m, "id"), d.toString(), str(p, "t")) == null) best = x;
            }
            if (best != null) return best;
        }
        return null;
    }

    /** Telefonun uygulamayı bir sonraki uyandıracağı an; hiçbir şey yoksa null. */
    LocalDateTime nextEvent(LocalDateTime now) {
        now = now.truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime best = null;
        boolean stock = false;
        for (Object o : meds()) {
            best = min(best, nextDose(map(o), now));
            if (yes(map(o), "stockOn") || !str(map(o), "expiry").isEmpty()) stock = true;
        }
        for (String key : pendingSlots(now).keySet())
            for (LocalDateTime x : slotEvents(key)) if (x.isAfter(now)) best = min(best, x);
        if (stock) best = min(best, lastDaily(LocalTime.parse(str(settings(), "stockTime")), now).plusDays(1));
        String s = str(settings(), "summary");
        if (!s.equals("off") && !meds().isEmpty()) best = min(best, lastSummary(now).plusDays(s.equals("weekly") ? 7 : 1));
        return best;
    }

    private static LocalDateTime min(LocalDateTime a, LocalDateTime b) {
        if (a == null) return b;
        return b == null || a.isBefore(b) ? a : b;
    }

    private void prune(LocalDateTime now) {
        String limit = now.toLocalDate().minusDays(KEEP_DAYS).toString();
        List<Object> keep = new ArrayList<>();
        for (Object o : logs()) if (str(map(o), "d").compareTo(limit) >= 0) keep.add(o);
        if (keep.size() != logs().size()) st.put("logs", keep);
        List<String> old = new ArrayList<>();
        for (Map.Entry<String, Object> e : snoozes().entrySet())
            if (LocalDateTime.parse(String.valueOf(e.getValue())).isBefore(now.minusDays(2))) old.add(e.getKey());
        for (String k : old) snoozes().remove(k);
    }

    // ---------------------------------------------------------------- ekranın çağırdığı işlemler

    Object call(String method, Map<String, Object> a, LocalDateTime now) {
        now = now.truncatedTo(ChronoUnit.SECONDS);
        materialize(now);
        switch (method) {
            case "home": return home(str(a, "date").isEmpty() ? now.toLocalDate() : LocalDate.parse(str(a, "date")), now);
            case "meds": return medList(now);
            case "save": return save(a, now);
            case "delete": {
                Map<String, Object> m = needMed(str(a, "id"));
                List<Object> keep = new ArrayList<>();
                for (Object o : logs())
                    if (!(str(map(o), "med").equals(str(m, "id")) && str(map(o), "status").equals("pending"))) keep.add(o);
                st.put("logs", keep);
                meds().remove(m);
                return true;
            }
            case "pause": {
                Map<String, Object> m = needMed(str(a, "id"));
                m.put("paused", yes(a, "paused"));
                return true;
            }
            case "mark": return mark(a, now);
            case "slot": {
                for (Object o : new ArrayList<>(logs())) {
                    Map<String, Object> l = map(o);
                    if ((str(l, "d") + "T" + str(l, "t")).equals(str(a, "key")) && str(l, "status").equals("pending"))
                        setStatus(l, str(a, "status").equals("skipped") ? "skipped" : "taken", now);
                }
                return true;
            }
            case "snooze": {
                int min = in(a, "min") > 0 ? in(a, "min") : in(settings(), "snoozeMin");
                snoozes().put(str(a, "key"), now.plusMinutes(min).toString());
                return hm(now.plusMinutes(min).toLocalTime());
            }
            case "prn": {
                Map<String, Object> m = needMed(str(a, "id"));
                double q = num(a, "a") > 0 ? num(a, "a") : 1;
                Map<String, Object> l = addLog(m, now.toLocalDate().toString(), hm(now.toLocalTime()), q, "pending");
                l.put("prn", true);
                setStatus(l, "taken", now);
                return true;
            }
            case "delLog": {
                for (Object o : new ArrayList<>(logs())) if (str(map(o), "id").equals(str(a, "id"))) {
                    setStatus(map(o), "pending", now);
                    logs().remove(o);
                }
                return true;
            }
            case "stock": {
                Map<String, Object> m = needMed(str(a, "id"));
                double v = a.get("set") instanceof Number ? num(a, "set") : num(m, "stock") + num(a, "add");
                m.put("stock", r2(Math.max(0, Math.min(v, 100000))));
                m.put("stockOn", true);
                return true;
            }
            case "history": return history(a, now);
            case "report": return report(in(a, "days"), now);
            case "settings": return settings();
            case "setSettings": setSettings(a); return settings();
            case "export": return dump();
            case "import": importState(str(a, "json"), now); return true;
            default: throw new IllegalArgumentException("Bilinmeyen işlem: " + method);
        }
    }

    private Object mark(Map<String, Object> a, LocalDateTime now) {
        String id = str(a, "id"), d = str(a, "d"), t = str(a, "t"), status = str(a, "status");
        if (!status.equals("taken") && !status.equals("skipped") && !status.equals("pending"))
            throw new IllegalArgumentException("Geçersiz durum");
        LocalDateTime when = at(d, t);
        Map<String, Object> l = log(id, d, t);
        if (l == null) {
            if (when.toLocalDate().isAfter(now.toLocalDate())) throw new IllegalArgumentException("Gelecek günlerin dozu işaretlenemez");
            Map<String, Object> m = needMed(id);
            for (Map<String, Object> p : plan(m, when.toLocalDate()))
                if (str(p, "t").equals(t)) l = addLog(m, d, t, num(p, "a"), "pending");
            if (l == null) throw new IllegalArgumentException("Bu doz planda yok");
        }
        setStatus(l, status, now);
        if (status.equals("pending") && when.isAfter(now)) logs().remove(l);  // erken işaret geri alındı
        return true;
    }

    private static String need(boolean ok, String msg) {
        if (!ok) throw new IllegalArgumentException(msg);
        return msg;
    }

    private static String clean(Map<String, Object> a, String k, int max) {
        String s = str(a, k).trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** Formdan ya da yedekten gelen ilacı doğrular; yalnızca bilinen alanları alır. */
    private static Map<String, Object> sanitize(Map<String, Object> a, LocalDate today) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", str(a, "id"));
        m.put("name", clean(a, "name", 80));
        need(!str(m, "name").isEmpty(), "İlacın adını yaz");
        m.put("strength", clean(a, "strength", 40));
        m.put("form", clean(a, "form", 20));
        m.put("unit", clean(a, "unit", 20));
        if (str(m, "unit").isEmpty()) m.put("unit", "adet");
        m.put("color", clean(a, "color", 20));
        m.put("food", clean(a, "food", 10));
        m.put("note", clean(a, "note", 300));
        String kind = str(a, "kind");
        need(kind.equals("daily") || kind.equals("week") || kind.equals("interval") || kind.equals("cycle") || kind.equals("prn"), "Kullanım sıklığını seç");
        m.put("kind", kind);
        List<Object> days = new ArrayList<>();
        for (Object d : list(a.get("days"))) if (d instanceof Number) {
            double v = ((Number) d).intValue();
            if (v >= 1 && v <= 7 && !days.contains(v)) days.add(v);
        }
        m.put("days", days);
        need(!kind.equals("week") || !days.isEmpty(), "En az bir gün seç");
        m.put("every", num(a, "every"));
        m.put("on", num(a, "on"));
        m.put("off", num(a, "off"));
        need(!kind.equals("interval") || (in(a, "every") >= 2 && in(a, "every") <= 365), "Kaç günde bir olduğunu 2 ile 365 arasında yaz");
        need(!kind.equals("cycle") || (in(a, "on") >= 1 && in(a, "off") >= 1 && in(a, "on") + in(a, "off") <= 365), "Kullanım ve ara gün sayılarını yaz");
        TreeMap<String, Object> times = new TreeMap<>();
        for (Object o : list(a.get("times"))) {
            String t;
            try { t = hm(LocalTime.parse(str(map(o), "t"))); }
            catch (RuntimeException e) { throw new IllegalArgumentException("Saatleri kontrol et"); }
            double q = r2(num(map(o), "a"));
            need(q > 0 && q <= 10000, "Doz miktarı sıfırdan büyük olmalı");
            need(!times.containsKey(t), "Aynı saat iki kez girilmiş: " + t);
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("t", t);
            p.put("a", q);
            times.put(t, p);
        }
        need(kind.equals("prn") || !times.isEmpty(), "En az bir saat ekle");
        m.put("times", kind.equals("prn") ? new ArrayList<>() : new ArrayList<>(times.values()));
        m.put("prnAmount", num(a, "prnAmount") > 0 ? r2(num(a, "prnAmount")) : 1.0);
        m.put("maxPerDay", Math.max(0, r2(num(a, "maxPerDay"))));
        m.put("start", dateOr(str(a, "start"), today.toString()));
        m.put("end", dateOr(str(a, "end"), ""));
        need(str(m, "end").isEmpty() || str(m, "end").compareTo(str(m, "start")) >= 0, "Bitiş tarihi başlangıçtan önce olamaz");
        m.put("expiry", dateOr(str(a, "expiry"), ""));
        m.put("stockOn", yes(a, "stockOn"));
        need(num(a, "stock") >= 0 && num(a, "stock") <= 100000, "Eldeki miktarı kontrol et");
        m.put("stock", r2(num(a, "stock")));
        m.put("box", Math.max(0, r2(num(a, "box"))));
        m.put("lowDays", a.get("lowDays") instanceof Number ? Math.max(0, Math.min(60, num(a, "lowDays"))) : 3.0);
        m.put("lowQty", a.get("lowQty") instanceof Number ? Math.max(0, num(a, "lowQty")) : 5.0);
        m.put("paused", yes(a, "paused"));
        return m;
    }

    private static String dateOr(String v, String def) {
        if (v.isEmpty()) return def;
        try { return LocalDate.parse(v).toString(); }
        catch (RuntimeException e) { throw new IllegalArgumentException("Tarihi kontrol et"); }
    }

    private Object save(Map<String, Object> a, LocalDateTime now) {
        Map<String, Object> m = sanitize(a, now.toLocalDate());
        Map<String, Object> old = str(a, "id").isEmpty() ? null : needMed(str(a, "id"));
        m.put("matUntil", now.toString());   // plan bu andan itibaren geçerli; geçmiş saatler "kaçırıldı" sayılmaz
        if (old == null) {
            m.put("id", newId());
            meds().add(m);
        } else {
            m.put("paused", yes(old, "paused"));
            meds().set(meds().indexOf(old), m);
        }
        LocalDateTime n = nextDose(m, now);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", str(m, "id"));
        r.put("next", n == null ? "" : relDay(n.toLocalDate(), now.toLocalDate()) + " " + hm(n.toLocalTime()));
        return r;
    }

    private void setSettings(Map<String, Object> a) {
        Map<String, Object> s = settings();
        for (String k : new String[]{"repeatMin", "repeatCount", "snoozeMin", "summaryDay"})
            if (a.get(k) instanceof Number) s.put(k, (double) Math.max(0, Math.min(120, in(a, k))));
        if (in(s, "summaryDay") < 1 || in(s, "summaryDay") > 7) s.put("summaryDay", 1.0);
        if (in(s, "snoozeMin") < 1) s.put("snoozeMin", 15.0);
        if (in(s, "repeatCount") > 12) s.put("repeatCount", 12.0);
        for (String k : new String[]{"stockTime", "summaryTime"})
            if (!str(a, k).isEmpty()) try { s.put(k, hm(LocalTime.parse(str(a, k)))); }
            catch (RuntimeException e) { throw new IllegalArgumentException("Saati kontrol et"); }
        String sum = str(a, "summary");
        if (sum.equals("off") || sum.equals("daily") || sum.equals("weekly")) s.put("summary", sum);
        if (a.get("hideOnLock") instanceof Boolean) s.put("hideOnLock", a.get("hideOnLock"));
    }

    private void importState(String json, LocalDateTime now) {
        Map<String, Object> in;
        List<Object> ms = new ArrayList<>(), ls = new ArrayList<>();
        double seq = 1;
        Map<String, Object> sets;
        try {
            in = Json.obj(json);
            need(in.get("meds") instanceof List && in.get("logs") instanceof List, "");
            List<String> ids = new ArrayList<>();
            for (Object o : list(in.get("meds"))) {
                Map<String, Object> m = sanitize(map(o), now.toLocalDate());
                need(str(m, "id").matches("k\\d{1,12}") && !ids.contains(str(m, "id")), "");
                ids.add(str(m, "id"));
                seq = Math.max(seq, Double.parseDouble(str(m, "id").substring(1)));
                m.put("matUntil", now.toString());
                ms.add(m);
            }
            for (Object o : list(in.get("logs"))) {
                Map<String, Object> l = map(o);
                need(str(l, "id").matches("k\\d{1,12}"), "");
                at(str(l, "d"), str(l, "t"));
                if (!str(l, "at").isEmpty()) LocalDateTime.parse(str(l, "at"));
                need(str(l, "status").matches("pending|taken|skipped"), "");
                seq = Math.max(seq, Double.parseDouble(str(l, "id").substring(1)));
                ls.add(l);
            }
            sets = in.get("settings") instanceof Map ? map(in.get("settings")) : new LinkedHashMap<String, Object>();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Bu dosya geçerli bir Dozum yedeği değil. Mevcut verilerin değişmedi.");
        }
        st = new LinkedHashMap<>();
        st.put("meds", ms);
        st.put("logs", ls);
        st.put("seq", seq);
        st.put("lastTick", now.toString());
        fillDefaults();
        setSettings(sets);
    }

    // ---------------------------------------------------------------- görünümler

    private Map<String, Object> medView(Map<String, Object> m, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        Map<String, Object> v = new LinkedHashMap<>(m);
        LocalDateTime n = nextDose(m, now);
        v.put("nextText", n == null ? "" : relDay(n.toLocalDate(), today) + " " + hm(n.toLocalTime()));
        v.put("planText", planText(m));
        v.put("foodText", foodText(str(m, "food")));
        v.put("finished", !str(m, "end").isEmpty() && today.isAfter(LocalDate.parse(str(m, "end"))));
        LocalDate r = runOut(m, today);
        v.put("daysLeft", r == null ? null : (Object) (double) ChronoUnit.DAYS.between(today, r));
        v.put("low", isLow(m, today));
        v.put("lowTitle", isLow(m, today) ? lowTitle(m, today) : "");
        v.put("stockText", yes(m, "stockOn") ? stockText(m, today) : "");
        Long x = expiryDays(m, today);
        v.put("expiryDays", x == null ? null : (Object) (double) x);
        if (str(m, "kind").equals("prn")) {
            double sum = 0;
            String last = "";
            for (Object o : logs()) {
                Map<String, Object> l = map(o);
                if (!str(l, "med").equals(str(m, "id")) || !str(l, "status").equals("taken")) continue;
                if (str(l, "d").equals(today.toString())) sum += num(l, "a");
                if (str(l, "at").compareTo(last) > 0) last = str(l, "at");
            }
            v.put("todayAmount", r2(sum));
            String ago = "";
            if (!last.isEmpty()) {
                long min = Math.max(0, ChronoUnit.MINUTES.between(LocalDateTime.parse(last), now));
                ago = min < 1 ? "az önce" : min < 60 ? min + " dk önce" : min < 48 * 60 ? (min / 60) + " sa " + (min % 60) + " dk önce" : (min / 1440) + " gün önce";
            }
            v.put("lastAgo", ago);
        }
        return v;
    }

    private static String planText(Map<String, Object> m) {
        String k = str(m, "kind"), p;
        int n = list(m.get("times")).size();
        switch (k) {
            case "prn": return "Gerektiğinde";
            case "week": {
                List<String> d = new ArrayList<>();
                for (int i = 1; i <= 7; i++) if (list(m.get("days")).contains((double) i)) d.add(DAYS[i - 1]);
                p = d.size() == 7 ? "Her gün" : "Her " + String.join(", ", d);
                break;
            }
            case "interval": p = in(m, "every") + " günde bir"; break;
            case "cycle": p = in(m, "on") + " gün kullan, " + in(m, "off") + " gün ara"; break;
            default: p = "Her gün";
        }
        return n > 1 ? p + ", " + n + " doz" : p;
    }

    private Object medList(LocalDateTime now) {
        List<Object> out = new ArrayList<>();
        for (Object o : meds()) out.add(medView(map(o), now));
        return out;
    }

    private Map<String, Object> doseView(Map<String, Object> l, LocalDateTime now) {
        Map<String, Object> v = new LinkedHashMap<>(l);
        Map<String, Object> m = med(str(l, "med"));
        v.put("foodText", m == null ? "" : foodText(str(m, "food")));
        v.put("note", m == null ? "" : str(m, "note"));
        v.put("amountText", fmt(num(l, "a")) + " " + str(l, "unit"));
        if (!str(l, "at").isEmpty()) {
            LocalDateTime x = LocalDateTime.parse(str(l, "at"));
            v.put("atText", (x.toLocalDate().toString().equals(str(l, "d")) ? "" : relDay(x.toLocalDate(), now.toLocalDate()) + " ") + hm(x.toLocalTime()));
        }
        if (str(l, "status").equals("pending")) {
            LocalDateTime w = at(str(l, "d"), str(l, "t"));
            v.put("state", w.isBefore(now.minusHours(4)) || w.toLocalDate().isBefore(now.toLocalDate()) ? "missed" : "due");
            Object s = snoozes().get(str(l, "d") + "T" + str(l, "t"));
            if (s != null && LocalDateTime.parse(String.valueOf(s)).isAfter(now))
                v.put("snoozeText", hm(LocalDateTime.parse(String.valueOf(s)).toLocalTime()));
        } else v.put("state", str(l, "status"));
        return v;
    }

    private Object home(LocalDate date, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        List<Map<String, Object>> doses = new ArrayList<>();
        List<Object> overdue = new ArrayList<>(), prn = new ArrayList<>(), low = new ArrayList<>();
        for (Object o : logs()) {
            Map<String, Object> l = map(o);
            if (str(l, "d").equals(date.toString())) doses.add(doseView(l, now));
            else if (date.equals(today) && str(l, "status").equals("pending") && LocalDate.parse(str(l, "d")).isAfter(today.minusDays(4))
                    && str(l, "d").compareTo(today.toString()) < 0) {
                Map<String, Object> v = doseView(l, now);
                v.put("dayText", relDay(LocalDate.parse(str(l, "d")), today));
                overdue.add(v);
            }
        }
        if (!date.isBefore(today)) for (Object o : meds()) {
            Map<String, Object> m = map(o);
            for (Map<String, Object> p : plan(m, date)) {
                if (!at(date.toString(), str(p, "t")).isAfter(now) || log(str(m, "id"), date.toString(), str(p, "t")) != null) continue;
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("id", "");
                v.put("med", str(m, "id"));
                v.put("name", fullName(m));
                v.put("form", str(m, "form"));
                v.put("color", str(m, "color"));
                v.put("d", date.toString());
                v.put("t", str(p, "t"));
                v.put("a", num(p, "a"));
                v.put("state", "future");
                v.put("amountText", amount(m, num(p, "a")));
                v.put("foodText", foodText(str(m, "food")));
                v.put("note", str(m, "note"));
                doses.add(v);
            }
        }
        Collections.sort(doses, new Comparator<Map<String, Object>>() {
            @Override public int compare(Map<String, Object> x, Map<String, Object> y) { return str(x, "t").compareTo(str(y, "t")); }
        });
        for (Object o : meds()) {
            Map<String, Object> m = map(o);
            if (str(m, "kind").equals("prn") && !yes(m, "paused")) prn.add(medView(m, now));
            if (isLow(m, today)) low.add(medView(m, now));
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("today", today.toString());
        r.put("date", date.toString());
        r.put("title", relDay(date, today));
        r.put("sub", dateText(date));
        r.put("doses", doses);
        r.put("overdue", overdue);
        r.put("prn", prn);
        r.put("low", low);
        r.put("medCount", (double) meds().size());
        return r;
    }

    /** {alınan, atlanan, işaretlenmeyen}; "gerektiğinde" ilaçları ve bugünün bekleyenleri sayılmaz. */
    private int[] counts(LocalDate from, LocalDate to, String medId) {
        int[] c = new int[3];
        for (Object o : logs()) {
            Map<String, Object> l = map(o);
            String d = str(l, "d");
            if (yes(l, "prn") || d.compareTo(from.toString()) < 0 || d.compareTo(to.toString()) > 0) continue;
            if (medId != null && !medId.equals(str(l, "med"))) continue;
            String s = str(l, "status");
            c[s.equals("taken") ? 0 : s.equals("skipped") ? 1 : 2]++;
        }
        return c;
    }

    private static Object pct(int[] c) {
        int all = c[0] + c[1] + c[2];
        return all == 0 ? null : (Object) (double) Math.round(100.0 * c[0] / all);
    }

    private Object history(Map<String, Object> a, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        LocalDate first = str(a, "month").isEmpty() ? today.withDayOfMonth(1) : LocalDate.parse(str(a, "month") + "-01");
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("week", pct(counts(today.minusDays(7), today.minusDays(1), null)));
        r.put("month30", pct(counts(today.minusDays(30), today.minusDays(1), null)));
        r.put("month", first.toString().substring(0, 7));
        r.put("monthText", MONTHS[first.getMonthValue() - 1] + " " + first.getYear());
        r.put("offset", (double) (first.getDayOfWeek().getValue() - 1));
        List<Object> days = new ArrayList<>();
        for (LocalDate d = first; d.getMonthValue() == first.getMonthValue(); d = d.plusDays(1)) {
            int[] c = counts(d, d, null);
            int all = c[0] + c[1] + c[2];
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("d", d.toString());
            v.put("n", (double) d.getDayOfMonth());
            v.put("today", d.equals(today));
            v.put("s", all == 0 ? "none" : c[0] == all ? "all" : d.equals(today) && c[1] == 0 ? "open" : c[0] == 0 ? "no" : "some");
            days.add(v);
        }
        r.put("days", days);
        List<Object> per = new ArrayList<>();
        for (Object o : meds()) {
            Map<String, Object> m = map(o);
            int[] c = counts(today.minusDays(30), today.minusDays(1), str(m, "id"));
            if (c[0] + c[1] + c[2] == 0) continue;
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("name", fullName(m));
            v.put("form", str(m, "form"));
            v.put("color", str(m, "color"));
            v.put("pct", pct(c));
            v.put("text", c[0] + " alındı, " + c[1] + " atlandı, " + c[2] + " işaretlenmedi");
            per.add(v);
        }
        r.put("per", per);
        return r;
    }

    private String report(int days, LocalDateTime now) {
        if (days < 1) days = 30;
        LocalDate today = now.toLocalDate();
        StringBuilder b = new StringBuilder("İLAÇ RAPORU\n" + dateText(today) + " " + today.getYear() + "\n\nKullandığım ilaçlar\n");
        for (Object o : meds()) {
            Map<String, Object> m = map(o);
            b.append("• ").append(fullName(m)).append(": ").append(planText(m));
            List<String> ts = new ArrayList<>();
            for (Object p : list(m.get("times"))) ts.add(str(map(p), "t") + " (" + amount(m, num(map(p), "a")) + ")");
            if (!ts.isEmpty()) b.append(" → ").append(String.join(", ", ts));
            if (!foodText(str(m, "food")).isEmpty()) b.append(", ").append(foodText(str(m, "food")));
            if (yes(m, "paused")) b.append(" [duraklatıldı]");
            b.append('\n');
        }
        b.append("\nSon ").append(days).append(" gün\n");
        for (Object o : meds()) {
            Map<String, Object> m = map(o);
            if (str(m, "kind").equals("prn")) {
                int n = 0;
                for (Object x : logs()) if (str(map(x), "med").equals(str(m, "id")) && str(map(x), "status").equals("taken")
                        && str(map(x), "d").compareTo(today.minusDays(days).toString()) >= 0) n++;
                b.append("• ").append(fullName(m)).append(": ").append(n).append(" kez alındı\n");
                continue;
            }
            int[] c = counts(today.minusDays(days), today.minusDays(1), str(m, "id"));
            if (c[0] + c[1] + c[2] == 0) continue;
            b.append("• ").append(fullName(m)).append(": ").append(c[0]).append(" alındı, ").append(c[1]).append(" atlandı, ")
                    .append(c[2]).append(" işaretlenmedi\n");
        }
        return b.toString();
    }
}
