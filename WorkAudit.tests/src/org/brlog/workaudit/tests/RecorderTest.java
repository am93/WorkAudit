package org.brlog.workaudit.tests;

import static org.brlog.workaudit.tests.Fixtures.ref;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.brlog.workaudit.metrics.Metrics;
import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.model.Node;
import org.brlog.workaudit.model.SaveVerdict;
import org.brlog.workaudit.settings.DetectionMode;
import org.brlog.workaudit.tracking.CommandTracker;
import org.brlog.workaudit.tracking.EditRecorder;
import org.brlog.workaudit.tracking.EditTracker;
import org.brlog.workaudit.tracking.EditTracker.Identity;
import org.brlog.workaudit.tracking.SaveDetector;
import org.junit.jupiter.api.Test;

class RecorderTest {
    private static final ZoneId LJ = ZoneId.of("Europe/Ljubljana");
    private static final ZoneId NY = ZoneId.of("America/New_York");

    private static EditRecorder rec(ZoneId z) {
        return new EditRecorder(Fixtures.clock("2026-06-15T12:00:00Z", z));
    }

    @Test
    void daysAreBucketedByLocalDateOfTheEventNotUtc() {
        EditRecorder r = rec(LJ);
        // 2026-06-15T22:30Z is 00:30 on June 16 in Ljubljana (UTC+2)
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-06-15T22:30:00Z"));
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-06-15T21:59:59Z"));
        assertEquals(List.of(LocalDate.of(2026, 6, 15), LocalDate.of(2026, 6, 16)), r.days());
    }

    @Test
    void midnightBoundaryIsExact() {
        EditRecorder r = rec(ZoneId.of("UTC"));
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-01-01T23:59:59.999Z"));
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-01-02T00:00:00Z"));
        assertEquals(2, r.days().size());
    }

    @Test
    void springForwardGapDoesNotLoseOrSplitTheDay() {
        // New York 2026-03-08: 02:00 -> 03:00 (23 hour day)
        EditRecorder r = rec(NY);
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-03-08T05:00:00Z")); // 00:00 EST
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-03-08T06:59:59Z")); // 01:59:59 EST
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-03-08T07:00:00Z")); // 03:00 EDT
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-03-09T03:59:59Z")); // 23:59:59 EDT
        assertEquals(List.of(LocalDate.of(2026, 3, 8)), r.days());
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-03-09T04:00:00Z"));
        assertEquals(2, r.days().size());
    }

    @Test
    void fallBackRepeatedHourKeepsFirstBeforeLastInInstantTerms() {
        // New York 2026-11-01: 02:00 EDT -> 01:00 EST, the 01:xx hour happens twice
        EditRecorder r = rec(NY);
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-11-01T05:30:00Z")); // 01:30 EDT
        r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-11-01T06:30:00Z")); // 01:30 EST
        DayRecord d = r.snapshot(LocalDate.of(2026, 11, 1));
        Node e = d.server("dev-is.example.test:6555").child("MyPackage").child("a");
        assertTrue(e.firstEdit() < e.lastEdit(), "epoch millis keep the order across the repeated hour");
        assertEquals(1, r.days().size());
    }

    @Test
    void recordedSaveUsesClockWhenNoInstantGiven() {
        EditRecorder r = rec(ZoneId.of("UTC"));
        r.recordSave(ref("a"), EntityType.UNKNOWN);
        assertEquals(List.of(LocalDate.of(2026, 6, 15)), r.days());
    }

    @Test
    void listenerIsNotifiedAndItsFailureIsContained() {
        EditRecorder r = rec(ZoneId.of("UTC"));
        List<LocalDate> seen = new ArrayList<>();
        r.setListener(d -> {
            seen.add(d);
            throw new IllegalStateException("view broke");
        });
        assertEquals(DayRecord.Outcome.RECORDED, r.recordSave(ref("a"), EntityType.UNKNOWN));
        assertEquals(1, seen.size());
    }

    @Test
    void snapshotIsACopy() {
        EditRecorder r = rec(ZoneId.of("UTC"));
        r.recordSave(ref("a"), EntityType.UNKNOWN);
        DayRecord s = r.snapshot(LocalDate.of(2026, 6, 15));
        r.recordSave(ref("b"), EntityType.UNKNOWN);
        assertEquals(1, s.entityCount());
        assertNull(r.snapshot(LocalDate.of(2000, 1, 1)));
    }

    @Test
    void dayIsOnlyDrainedAfterItWasMergedWithItsFile() {
        EditRecorder r = rec(ZoneId.of("UTC"));
        r.recordSave(ref("a"), EntityType.UNKNOWN);
        assertTrue(r.drainDirty().isEmpty());
        assertEquals(List.of(LocalDate.of(2026, 6, 15)), r.unloadedDirtyDays());
        DayRecord stored = new DayRecord(LocalDate.of(2026, 6, 15), ZoneId.of("UTC"));
        stored.record(ref("old"), EntityType.UNKNOWN, 5, 10);
        r.mergeLoaded(LocalDate.of(2026, 6, 15), stored);
        List<DayRecord> out = r.drainDirty();
        assertEquals(1, out.size());
        assertEquals(2, out.get(0).entityCount());
        assertTrue(r.drainDirty().isEmpty());
        assertFalse(r.hasDirty());
    }

    @Test
    void mergeLoadedWithoutEditsDoesNotMarkDirty() {
        EditRecorder r = rec(ZoneId.of("UTC"));
        DayRecord stored = new DayRecord(LocalDate.of(2026, 6, 14), ZoneId.of("UTC"));
        stored.record(ref("old"), EntityType.UNKNOWN, 5, 10);
        r.mergeLoaded(LocalDate.of(2026, 6, 14), stored);
        assertFalse(r.hasDirty());
        assertTrue(r.isLoaded(LocalDate.of(2026, 6, 14)));
    }

    @Test
    void markDirtyReschedulesAFailedWrite() {
        EditRecorder r = rec(ZoneId.of("UTC"));
        r.mergeLoaded(LocalDate.of(2026, 6, 15), null);
        r.recordSave(ref("a"), EntityType.UNKNOWN);
        DayRecord d = r.drainDirty().get(0);
        r.markDirty(d.date());
        assertEquals(1, r.drainDirty().size());
    }

    @Test
    void pruneClearAndClearAll() {
        EditRecorder r = rec(ZoneId.of("UTC"));
        for (int day = 1; day <= 5; day++) {
            r.recordSave(ref("a"), EntityType.UNKNOWN, Instant.parse("2026-06-0" + day + "T10:00:00Z"));
        }
        assertEquals(2, r.pruneBefore(LocalDate.of(2026, 6, 3)));
        r.clearDay(LocalDate.of(2026, 6, 3));
        assertEquals(2, r.days().size());
        r.clearAll();
        assertTrue(r.days().isEmpty());
    }

    // ---- EditTracker (the glue used by the Phase 2 listeners) ----

    private static final class Rig {
        final Fixtures.Ticker ticker = new Fixtures.Ticker();
        final Fixtures.MutableClock clock = new Fixtures.MutableClock(Instant.parse("2026-06-15T10:00:00Z"),
                ZoneId.of("UTC"));
        final Metrics metrics = new Metrics();
        final EditRecorder recorder = new EditRecorder(clock);
        DetectionMode mode = DetectionMode.LENIENT;
        final EditTracker tracker = new EditTracker(new SaveDetector(ticker), recorder, metrics, clock, () -> mode);
        final Object editor = new Object();

        Rig() {
            tracker.attach(editor, false);
        }

        SaveVerdict dirty() {
            SaveVerdict v = tracker.dirtyChanged(editor, true, () -> null);
            ticker.advanceMillis(5000);
            clock.set(clock.instant().plusSeconds(5));
            return v;
        }

        SaveVerdict clean(Identity id) {
            return tracker.dirtyChanged(editor, false, () -> id);
        }
    }

    private static Identity id(String entity) {
        return new Identity(ref(entity), EntityType.FLOW_SERVICE);
    }

    @Test
    void saveIsRecordedWithFirstAndLast() {
        Rig r = new Rig();
        r.dirty();
        assertEquals(SaveVerdict.SAVED_HEURISTIC, r.clean(id("x")));
        r.dirty();
        r.clean(id("x"));
        Node e = r.recorder.snapshot(LocalDate.of(2026, 6, 15)).server("dev-is.example.test:6555")
                .child("MyPackage").child("x");
        assertTrue(e.firstEdit() < e.lastEdit());
        assertEquals(2, r.metrics.recordedCount());
    }

    @Test
    void identityIsOnlyResolvedForSaves() {
        Rig r = new Rig();
        int[] calls = new int[1];
        r.tracker.dirtyChanged(r.editor, true, () -> {
            calls[0]++;
            return null;
        });
        assertEquals(0, calls[0]);
    }

    @Test
    void justLookingAtAnEntityRecordsNothing() {
        Rig r = new Rig();
        assertEquals(SaveVerdict.NO_CHANGE, r.clean(id("x")));
        assertTrue(r.recorder.days().isEmpty());
    }

    @Test
    void revertAndCloseWithoutSavingRecordNothing() {
        Rig r = new Rig();
        r.dirty();
        r.tracker.commandStarted(CommandTracker.FILE_REVERT);
        r.clean(id("x"));
        r.tracker.commandEnded(CommandTracker.FILE_REVERT);
        assertTrue(r.recorder.days().isEmpty());
        r.dirty();
        r.tracker.detach(r.editor); // closed without saving: no clean notification, then detach
        assertTrue(r.recorder.days().isEmpty());
    }

    @Test
    void strictModeRecordsOnlyConfirmedSaves() {
        Rig r = new Rig();
        r.mode = DetectionMode.STRICT;
        r.dirty();
        r.clean(id("x"));
        assertTrue(r.recorder.days().isEmpty());
        r.dirty();
        r.tracker.commandStarted(CommandTracker.FILE_SAVE);
        assertEquals(SaveVerdict.SAVED_CONFIRMED, r.clean(id("x")));
        assertEquals(1, r.recorder.days().size());
    }

    @Test
    void unparseableAndFailingIdentitiesAreCountedNotPropagated() {
        Rig r = new Rig();
        r.dirty();
        r.clean(null);
        assertEquals(1, r.metrics.unparsedCount());
        assertEquals(0, r.metrics.identityErrorCount());
        r.dirty();
        r.tracker.dirtyChanged(r.editor, false, () -> {
            throw new IllegalStateException("tooltip failed");
        });
        assertEquals(1, r.metrics.identityErrorCount());
        assertTrue(r.recorder.days().isEmpty());
    }

    @Test
    void metricsCountCleanTransitionsByCommand() {
        Rig r = new Rig();
        r.dirty();
        r.tracker.commandStarted("custom.designer.discard");
        r.clean(id("x"));
        assertEquals(1, r.metrics.cleanTransitions("custom.designer.discard"));
        r.tracker.commandEnded("custom.designer.discard");
        r.dirty();
        r.clean(id("x"));
        assertEquals(1, r.metrics.cleanTransitions(Metrics.NO_COMMAND));
        assertTrue(r.metrics.diagnostics().contains("custom.designer.discard=1"));
    }

    @Test
    void capDropsAreCounted() {
        Rig r = new Rig();
        for (int i = 0; i < DayRecord.MAX_ENTITIES; i++) {
            r.recorder.recordSave(ref("e" + i), EntityType.UNKNOWN);
        }
        r.dirty();
        r.clean(id("overflow"));
        assertEquals(1, r.metrics.droppedCapCount());
        assertEquals(0, r.metrics.recordedCount());
        assertNotNull(r.recorder.snapshot(LocalDate.of(2026, 6, 15)));
    }
}
