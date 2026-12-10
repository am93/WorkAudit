package org.brlog.workaudit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZoneId;

import org.brlog.workaudit.metrics.Metrics;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.settings.DetectionMode;
import org.brlog.workaudit.tracking.EditRecorder;
import org.brlog.workaudit.tracking.EditTracker;
import org.brlog.workaudit.tracking.EditTracker.Identity;
import org.brlog.workaudit.tracking.SaveDetector;
import org.junit.jupiter.api.Test;

/** Sanity checks with generous bounds, not benchmarks. The measured figures are printed (see docs/DESIGN.md). */
class PerformanceSanityTest {
    @Test
    void dirtyNotificationsAreCheap() {
        Fixtures.MutableClock clock = new Fixtures.MutableClock(Instant.parse("2026-06-15T10:00:00Z"), ZoneId.of("UTC"));
        Metrics metrics = new Metrics();
        EditRecorder rec = new EditRecorder(clock);
        EditTracker tr = new EditTracker(new SaveDetector(System::nanoTime, 0), rec, metrics, clock,
                () -> DetectionMode.LENIENT);
        Object[] editors = new Object[100];
        for (int i = 0; i < editors.length; i++) {
            editors[i] = new Object();
            tr.attach(editors[i], false);
        }
        Identity[] ids = new Identity[editors.length];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = new Identity(Fixtures.ref("ns" + i + ":svc"), EntityType.FLOW_SERVICE);
        }
        int rounds = 5_000; // 1,000,000 notifications (500k saves)
        long t0 = System.nanoTime();
        for (int r = 0; r < rounds; r++) {
            for (int i = 0; i < editors.length; i++) {
                Identity id = ids[i];
                tr.dirtyChanged(editors[i], true, () -> id);
                tr.dirtyChanged(editors[i], false, () -> id);
            }
        }
        long ns = System.nanoTime() - t0;
        long events = metrics.events();
        System.out.println("PERF dirty notifications: " + events + " in " + ns / 1_000_000 + " ms = "
                + ns / events + " ns/notification, recorded " + metrics.recordedCount());
        assertEquals(2L * rounds * editors.length, events);
        assertEquals(editors.length, rec.snapshot(java.time.LocalDate.of(2026, 6, 15)).entityCount());
        assertTrue(ns / events < 20_000, "a notification must stay in the microsecond range");
    }

    @Test
    void fullDayEncodeDecodeIsFast() throws Exception {
        org.brlog.workaudit.model.DayRecord d = new org.brlog.workaudit.model.DayRecord(
                java.time.LocalDate.of(2026, 6, 15), ZoneId.of("UTC"));
        for (int i = 0; i < org.brlog.workaudit.model.DayRecord.MAX_ENTITIES; i++) {
            d.record(Fixtures.ref("srv" + i % 3 + ":5555", "Package" + i % 40, "my.ns.sub" + i % 17 + ":service" + i),
                    EntityType.FLOW_SERVICE, 1_000L + i, 2_000L + i);
        }
        long t0 = System.nanoTime();
        byte[] bytes = org.brlog.workaudit.store.DayFileCodec.encode(d);
        long t1 = System.nanoTime();
        org.brlog.workaudit.model.DayRecord back = org.brlog.workaudit.store.DayFileCodec.decode(bytes,
                java.time.LocalDate.of(2026, 6, 15));
        long t2 = System.nanoTime();
        String csv = org.brlog.workaudit.export.CsvExporter.export(java.util.List.of(d),
                org.brlog.workaudit.sort.SortOrder.LAST_EDIT_NEWEST);
        long t3 = System.nanoTime();
        System.out.println("PERF full day (" + d.entityCount() + " entities): file " + bytes.length + " bytes, encode "
                + (t1 - t0) / 1_000_000 + " ms, decode " + (t2 - t1) / 1_000_000 + " ms, csv " + csv.length()
                + " chars in " + (t3 - t2) / 1_000_000 + " ms");
        assertEquals(d.entityCount(), back.entityCount());
        assertTrue((t3 - t0) / 1_000_000 < 5_000);
    }
}
