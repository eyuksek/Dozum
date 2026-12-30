package com.dozum.app;

import static org.junit.Assert.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class CoreTest {
    static LocalDateTime t(String s) { return LocalDateTime.parse(s); }

    static String med(String extra) {
        return "{\"name\":\"A\",\"unit\":\"tablet\",\"kind\":\"daily\",\"times\":[{\"t\":\"08:00\",\"a\":1}],\"stockOn\":true,\"stock\":30,\"box\":30" + extra + "}";
    }

    static Object call(Core c, String m, String a, String now) { return c.call(m, Json.obj(a), t(now)); }

    @SuppressWarnings("unchecked")
    static Map<String, Object> first(Core c, String now) {
        return (Map<String, Object>) ((List<Object>) call(c, "meds", "{}", now)).get(0);
    }

    /** Telefon gibi davranır: hep nextEvent anında uyanır, çıkan bildirimleri "zaman tür" olarak toplar. */
    static List<String> run(Core c, String from, String to) {
        List<String> out = new ArrayList<>();
        LocalDateTime now = t(from), end = t(to);
        c.tick(now);
        for (int guard = 0; guard < 5000; guard++) {
            LocalDateTime n = c.nextEvent(now);
            if (n == null || n.isAfter(end)) return out;
            assertTrue("ilerlemeli: " + n, n.isAfter(now));
            now = n;
            for (Core.Note x : c.tick(now)) out.add(now + " " + x.type);
        }
        throw new AssertionError("sonsuz döngü");
    }

    static Core fresh(String med, String now) {
        Core c = new Core("");
        c.tick(t(now));
        call(c, "save", med, now);
        return c;
    }

    static int count(List<String> l, String suffix) {
        int n = 0;
        for (String s : l) if (s.endsWith(suffix)) n++;
        return n;
    }

    @Test public void repeatsUntilLimitThenStops() {
        Core c = fresh(med(""), "2026-12-30T07:00:00");
        assertEquals("[2026-12-30T08:00 dose, 2026-12-30T08:10 dose, 2026-12-30T08:20 dose, 2026-12-30T08:30 dose]",
                run(c, "2026-12-30T07:00:00", "2026-12-30T23:00:00").toString());
    }

    @Test public void takenStopsRepeatsAndUsesStockOnceAndUndoRestores() {
        Core c = fresh(med(""), "2026-12-30T07:00:00");
        assertEquals(1, c.tick(t("2026-12-30T08:00:00")).size());
        call(c, "slot", "{\"key\":\"2026-12-30T08:00\",\"status\":\"taken\"}", "2026-12-30T08:01:00");
        call(c, "slot", "{\"key\":\"2026-12-30T08:00\",\"status\":\"taken\"}", "2026-12-30T08:01:05");
        assertEquals(29.0, first(c, "2026-12-30T08:02:00").get("stock"));
        assertEquals(0, count(run(c, "2026-12-30T08:02:00", "2026-12-30T23:00:00"), "dose"));
        String mark = "{\"id\":\"k2\",\"d\":\"2026-12-30\",\"t\":\"08:00\",\"status\":\"";
        call(c, "mark", mark + "skipped\"}", "2026-12-30T09:00:00");
        assertEquals(30.0, first(c, "2026-12-30T09:00:00").get("stock"));
        call(c, "mark", mark + "taken\"}", "2026-12-30T09:00:00");
        call(c, "mark", mark + "taken\"}", "2026-12-30T09:00:00");
        assertEquals(29.0, first(c, "2026-12-30T09:00:00").get("stock"));
    }

    @Test public void snoozeMovesReminder() {
        Core c = fresh(med(""), "2026-12-30T07:00:00");
        c.tick(t("2026-12-30T08:00:00"));
        call(c, "snooze", "{\"key\":\"2026-12-30T08:00\"}", "2026-12-30T08:05:00");
        assertEquals(t("2026-12-30T08:20:00"), c.nextEvent(t("2026-12-30T08:05:00")));
        assertEquals(0, c.tick(t("2026-12-30T08:10:00")).size());
        assertEquals(1, c.tick(t("2026-12-30T08:20:00")).size());
    }

    /** İstenen ana özellik: ilaç bitmeden tam 3 gün önce ilk uyarı. */
    @Test public void lowStockStartsExactlyThreeDaysBefore() {
        Core c = fresh(med(",\"stock\":10"), "2026-12-30T07:00:00");   // 30 Ara … 8 Oca yeter; ilk eksik gün 9 Oca
        List<String> stock = new ArrayList<>();
        LocalDateTime now = t("2026-12-30T07:00:00");
        while (now.isBefore(t("2027-01-09T12:00:00"))) {
            now = c.nextEvent(now);
            for (Core.Note n : c.tick(now)) {
                if (n.type.equals("stock")) stock.add(now + " " + n.title);
                else call(c, "slot", "{\"key\":\"" + n.key + "\",\"status\":\"taken\"}", now.plusSeconds(30).toString());
            }
        }
        assertEquals("2027-01-06T10:00 A: bitmesine 3 gün kaldı", stock.get(0));
        assertEquals("2027-01-07T10:00 A: bitmesine 2 gün kaldı", stock.get(1));
        assertEquals("2027-01-08T10:00 A bitti", stock.get(2));
    }

    @Test public void halfTabletsTwiceADay() {
        Core c = fresh(med(",\"stock\":4,\"times\":[{\"t\":\"08:00\",\"a\":0.5},{\"t\":\"20:00\",\"a\":0.5}]"), "2026-12-30T07:00:00");
        assertEquals(4.0, first(c, "2026-12-30T07:00:00").get("daysLeft"));
        // Sabah dozu işaretlenmese de gün boyunca aynı kalır
        assertEquals(4.0, first(c, "2026-12-30T12:00:00").get("daysLeft"));
    }

    @Test public void weeklyDoses() {
        Core c = fresh(med(",\"stock\":1,\"kind\":\"week\",\"days\":[5]"), "2026-12-30T07:00:00");   // çarşamba
        assertEquals(t("2027-01-01T08:00:00"), t(c.nextEvent(t("2026-12-31T11:00:00")).toString()));
        assertEquals(9.0, first(c, "2026-12-30T07:00:00").get("daysLeft"));   // 1 Oca alınır, 8 Oca eksik
    }

    @Test public void intervalAndCycle() {
        Core c = fresh(med(",\"kind\":\"interval\",\"every\":3,\"start\":\"2026-12-30\",\"stockOn\":false"), "2026-12-30T07:00:00");
        call(c, "setSettings", "{\"repeatMin\":0}", "2026-12-30T07:00:00");
        assertEquals("[2026-12-30T08:00 dose, 2027-01-02T08:00 dose, 2027-01-05T08:00 dose]", run(c, "2026-12-30T07:00:00", "2027-01-07T00:00:00").toString());
        c = fresh(med(",\"kind\":\"cycle\",\"on\":2,\"off\":3,\"start\":\"2026-12-30\",\"stockOn\":false"), "2026-12-30T07:00:00");
        call(c, "setSettings", "{\"repeatMin\":0}", "2026-12-30T07:00:00");
        assertEquals("[2026-12-30T08:00 dose, 2026-12-31T08:00 dose, 2027-01-04T08:00 dose]", run(c, "2026-12-30T07:00:00", "2027-01-05T00:00:00").toString());
    }

    @Test public void courseThatEndsBeforeStockIsNotLow() {
        Core c = fresh(med(",\"stock\":3,\"end\":\"2027-01-01\""), "2026-12-30T07:00:00");
        assertEquals(false, first(c, "2026-12-30T07:00:00").get("low"));
        assertNull(first(c, "2026-12-30T07:00:00").get("daysLeft"));
    }

    @Test public void addingAfterTimeDoesNotCreateMissedDose() {
        Core c = fresh(med(""), "2026-12-30T15:00:00");
        assertEquals(0, c.tick(t("2026-12-30T15:30:00")).size());
        assertEquals("Yarın 08:00", first(c, "2026-12-30T15:30:00").get("nextText"));
    }

    @Test public void openingAppRightBeforeAlarmDoesNotSwallowIt() {
        Core c = fresh(med(""), "2026-12-30T07:00:00");
        call(c, "home", "{}", "2026-12-30T08:00:01");
        assertEquals(1, c.tick(t("2026-12-30T08:00:01")).size());
    }

    @Test public void phoneOffThenBoot() {
        Core c = fresh(med(""), "2026-12-30T07:00:00");
        assertEquals(1, c.tick(t("2026-12-30T11:00:00")).size());          // 3 saat geç açıldı: tek bildirim
        c = fresh(med(""), "2026-12-30T07:00:00");
        c.tick(t("2027-01-02T23:00:00"));                                    // günlerce kapalı: eski dozlar sessizce listede
        assertEquals(0, count(run(c, "2027-01-02T23:00:00", "2027-01-03T07:00:00"), "dose"));
        assertEquals(3, ((List<?>) ((Map<?, ?>) call(c, "home", "{}", "2027-01-02T23:00:00")).get("overdue")).size());
    }

    @Test public void clockMovedBackDoesNotDuplicate() {
        Core c = fresh(med(""), "2026-12-30T07:00:00");
        c.tick(t("2026-12-30T08:00:00"));
        call(c, "slot", "{\"key\":\"2026-12-30T08:00\",\"status\":\"taken\"}", "2026-12-30T08:01:00");
        c.tick(t("2026-12-30T06:00:00"));
        assertEquals(0, count(run(c, "2026-12-30T06:00:00", "2026-12-30T23:00:00"), "dose"));
        assertEquals(29.0, first(c, "2026-12-30T23:00:00").get("stock"));
    }

    @Test public void pauseSilencesAndResumeSkipsGap() {
        Core c = fresh(med(""), "2026-12-30T07:00:00");
        call(c, "pause", "{\"id\":\"k2\",\"paused\":true}", "2026-12-30T07:30:00");
        assertEquals(0, run(c, "2026-12-30T07:30:00", "2027-01-05T00:00:00").size());
        call(c, "pause", "{\"id\":\"k2\",\"paused\":false}", "2027-01-05T07:00:00");
        assertEquals(4, count(run(c, "2027-01-05T07:00:00", "2027-01-05T23:00:00"), "dose"));
    }

    @Test public void earlyDoseSuppressesReminder() {
        Core c = fresh(med(",\"times\":[{\"t\":\"20:00\",\"a\":1}]"), "2026-12-30T07:00:00");
        String m = "{\"id\":\"k2\",\"d\":\"2026-12-30\",\"t\":\"20:00\",\"status\":\"";
        call(c, "mark", m + "taken\"}", "2026-12-30T18:00:00");
        assertEquals(0, count(run(c, "2026-12-30T18:00:00", "2026-12-30T23:00:00"), "dose"));
        c = fresh(med(",\"times\":[{\"t\":\"20:00\",\"a\":1}]"), "2026-12-30T07:00:00");
        call(c, "mark", m + "taken\"}", "2026-12-30T18:00:00");
        call(c, "mark", m + "pending\"}", "2026-12-30T18:00:05");
        assertEquals(30.0, first(c, "2026-12-30T18:01:00").get("stock"));
        assertEquals(4, count(run(c, "2026-12-30T18:01:00", "2026-12-30T23:00:00"), "dose"));
    }

    @Test public void summaries() {
        Core c = fresh(med(",\"stockOn\":false"), "2026-12-30T07:00:00");
        call(c, "setSettings", "{\"summary\":\"weekly\",\"summaryDay\":1,\"summaryTime\":\"09:00\"}", "2026-12-30T07:00:00");
        List<String> r = run(c, "2026-12-30T07:00:00", "2027-01-12T00:00:00");
        assertEquals(2, count(r, "summary"));
        assertTrue(r.contains("2027-01-04T09:00 summary"));
        call(c, "setSettings", "{\"summary\":\"daily\"}", "2027-01-12T00:00:00");
        assertEquals(3, count(run(c, "2027-01-12T00:00:00", "2027-01-14T23:00:00"), "summary"));
    }

    @Test public void prnAndLowQuantity() {
        Core c = fresh("{\"name\":\"P\",\"unit\":\"tablet\",\"kind\":\"prn\",\"stockOn\":true,\"stock\":6,\"lowQty\":5}", "2026-12-30T07:00:00");
        assertEquals(false, first(c, "2026-12-30T07:00:00").get("low"));
        call(c, "prn", "{\"id\":\"k2\",\"a\":1}", "2026-12-30T07:10:00");
        assertEquals(true, first(c, "2026-12-30T07:20:00").get("low"));
        assertEquals("10 dk önce", first(c, "2026-12-30T07:20:00").get("lastAgo"));
        call(c, "delLog", "{\"id\":\"k3\"}", "2026-12-30T07:21:00");
        assertEquals(6.0, first(c, "2026-12-30T07:22:00").get("stock"));
        assertEquals(0, ((List<?>) ((Map<?, ?>) call(c, "home", "{}", "2026-12-30T07:22:00")).get("doses")).size());
    }

    @Test public void backupRoundTripAndBadBackupKeepsData() {
        Core c = fresh(med(",\"note\":\"tırnak \\\" ve \\n satır ğüşıöç\""), "2026-12-30T07:00:00");
        c.tick(t("2026-12-30T08:00:00"));
        call(c, "slot", "{\"key\":\"2026-12-30T08:00\",\"status\":\"taken\"}", "2026-12-30T08:01:00");
        String dump = (String) call(c, "export", "{}", "2026-12-30T08:02:00");
        Core d = new Core("");
        d.call("import", java.util.Collections.<String, Object>singletonMap("json", dump), t("2027-01-03T12:00:00"));
        assertEquals("tırnak \" ve \n satır ğüşıöç", first(d, "2027-01-03T12:00:00").get("note"));
        assertEquals(29.0, first(d, "2027-01-03T12:00:00").get("stock"));
        assertEquals(0, d.tick(t("2027-01-03T12:01:00")).size());
        for (String bad : new String[]{"", "[]", "{}", "{\"meds\":[1],\"logs\":[]}", "{\"meds\":[],\"logs\":[{}]}", dump.substring(0, 90)}) {
            try {
                d.call("import", java.util.Collections.<String, Object>singletonMap("json", bad), t("2027-01-03T12:02:00"));
                fail(bad);
            } catch (IllegalArgumentException e) {
                assertEquals("A", first(d, "2027-01-03T12:02:00").get("name"));
            }
        }
        new Core(d.dump());
    }

    @Test public void rejectsBadInput() {
        Core c = new Core("");
        for (String x : new String[]{",\"name\":\" \"", ",\"times\":[]", ",\"kind\":\"week\",\"days\":[]", ",\"times\":[{\"t\":\"08:00\",\"a\":0}]",
                ",\"times\":[{\"t\":\"\",\"a\":1}]", ",\"times\":[{\"t\":\"08:00\",\"a\":1},{\"t\":\"08:00\",\"a\":1}]", ",\"start\":\"2027-01-02\",\"end\":\"2027-01-01\""}) {
            try { call(c, "save", med(x), "2026-12-30T07:00:00"); fail(x); } catch (IllegalArgumentException ok) { }
        }
    }
}
