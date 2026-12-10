package org.brlog.workaudit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.brlog.workaudit.metrics.Metrics;
import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.model.SaveVerdict;
import org.brlog.workaudit.settings.DetectionMode;
import org.brlog.workaudit.tracking.CommandTracker;
import org.brlog.workaudit.tracking.EditRecorder;
import org.brlog.workaudit.tracking.EditTracker;
import org.brlog.workaudit.tracking.SaveDetector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The listener decision logic as the Eclipse listeners drive it (attach at scan/open, dirty notifications, command
 * execution, close, shutdown), with fake time and no workbench.
 */
class TrackingScenarioTest {
    private static final LocalDate DAY = LocalDate.of(2026, 3, 4);

    private Fixtures.Ticker nanos;
    private Fixtures.MutableClock clock;
    private SaveDetector detector;
    private EditRecorder recorder;
    private Metrics metrics;
    private DetectionMode mode;
    private EditTracker tracker;
    private final Object editorA = new Object();
    private final Object editorB = new Object();
    private final AtomicInteger identityCalls = new AtomicInteger();

    @BeforeEach
    void setUp() {
        nanos = new Fixtures.Ticker();
        clock = new Fixtures.MutableClock(Instant.parse("2026-03-04T10:00:00Z"), ZoneOffset.UTC);
        detector = new SaveDetector(nanos);
        recorder = new EditRecorder(clock);
        metrics = new Metrics();
        mode = DetectionMode.LENIENT;
        tracker = new EditTracker(detector, recorder, metrics, clock, () -> mode);
    }

    private Supplier<EditTracker.Identity> id(String entity) {
        return () -> {
            identityCalls.incrementAndGet();
            return new EditTracker.Identity(Fixtures.ref(entity), EntityType.FLOW_SERVICE);
        };
    }

    private DayRecord day() {
        return recorder.snapshot(DAY);
    }

    private int recordedEntities() {
        DayRecord d = day();
        return d == null ? 0 : d.entityCount();
    }

    private void edit(Object editor) {
        tracker.dirtyChanged(editor, true, id("x"));
        nanos.advanceMillis(5000);
    }

    @Test
    void justOpeningAndLookingRecordsNothing() {
        tracker.attach(editorA, false);
        assertEquals(0, recordedEntities());
        assertEquals(0, identityCalls.get());
        assertEquals(0, metrics.recordedCount());
    }

    @Test
    void restoreAtStartupWithCleanEditorsRecordsNothingEvenOnEarlyFlicker() {
        tracker.attach(editorA, false);
        // a restored editor that "flickers" dirty then clean right after creation
        tracker.dirtyChanged(editorA, true, id("a"));
        assertEquals(SaveVerdict.IGNORED_FLICKER, tracker.dirtyChanged(editorA, false, id("a")));
        assertEquals(0, recordedEntities());
        assertEquals(0, identityCalls.get());
    }

    @Test
    void saveWithCommandIsRecordedWithTheEventTime() {
        tracker.attach(editorA, false);
        edit(editorA);
        clock.set(Instant.parse("2026-03-04T11:30:00Z"));
        tracker.commandStarted(CommandTracker.FILE_SAVE);
        assertEquals(SaveVerdict.SAVED_CONFIRMED, tracker.dirtyChanged(editorA, false, id("svc")));
        tracker.commandEnded(CommandTracker.FILE_SAVE);
        assertEquals(1, recordedEntities());
        assertEquals(Instant.parse("2026-03-04T11:30:00Z").toEpochMilli(), day().lastEdit());
        assertEquals(1, identityCalls.get());
    }

    @Test
    void revertIsNotRecorded() {
        tracker.attach(editorA, false);
        edit(editorA);
        tracker.commandStarted(CommandTracker.FILE_REVERT);
        assertEquals(SaveVerdict.IGNORED_DISCARD, tracker.dirtyChanged(editorA, false, id("svc")));
        tracker.commandEnded(CommandTracker.FILE_REVERT);
        assertEquals(0, recordedEntities());
        assertEquals(0, identityCalls.get());
    }

    @Test
    void undoAndRedoBackToCleanAreNotRecorded() {
        tracker.attach(editorA, false);
        for (String cmd : new String[] { CommandTracker.EDIT_UNDO, CommandTracker.EDIT_REDO }) {
            edit(editorA);
            tracker.commandStarted(cmd);
            assertEquals(SaveVerdict.IGNORED_DISCARD, tracker.dirtyChanged(editorA, false, id("svc")));
            tracker.commandEnded(cmd);
        }
        assertEquals(0, recordedEntities());
    }

    @Test
    void saveWithoutCommandIsRecordedInLenientButNotInStrictMode() {
        tracker.attach(editorA, false);
        edit(editorA);
        assertEquals(SaveVerdict.SAVED_HEURISTIC, tracker.dirtyChanged(editorA, false, id("svc")));
        assertEquals(1, recordedEntities());

        mode = DetectionMode.STRICT;
        edit(editorA);
        assertEquals(SaveVerdict.SAVED_HEURISTIC, tracker.dirtyChanged(editorA, false, id("other")));
        assertEquals(1, recordedEntities()); // the strict save was not recorded
    }

    @Test
    void notificationAfterThePostExecuteIsAHeuristicSaveAndCountedUnderNoCommand() {
        // Designer might save from a job: PROP_DIRTY arrives after postExecuteSuccess of the save command
        tracker.attach(editorA, false);
        edit(editorA);
        tracker.commandStarted(CommandTracker.FILE_SAVE);
        tracker.commandEnded(CommandTracker.FILE_SAVE);
        assertEquals(SaveVerdict.SAVED_HEURISTIC, tracker.dirtyChanged(editorA, false, id("svc")));
        assertEquals(1, metrics.cleanTransitions(null));
        assertEquals(0, metrics.cleanTransitions(CommandTracker.FILE_SAVE));
    }

    @Test
    void cleanTransitionIsCountedPerCommandForDiagnostics() {
        tracker.attach(editorA, false);
        edit(editorA);
        tracker.commandStarted(CommandTracker.FILE_SAVE);
        tracker.dirtyChanged(editorA, false, id("svc"));
        assertEquals(1, metrics.cleanTransitions(CommandTracker.FILE_SAVE));
        assertTrue(metrics.diagnostics().contains(CommandTracker.FILE_SAVE + "=1"));
    }

    @Test
    void closedEditorIsForgottenAndLaterNotificationsAreIgnored() {
        tracker.attach(editorA, false);
        edit(editorA);
        tracker.detach(editorA); // partClosed
        assertEquals(SaveVerdict.IGNORED_UNTRACKED, tracker.dirtyChanged(editorA, false, id("svc")));
        assertEquals(0, recordedEntities());
        assertEquals(0, detector.tracked());
    }

    @Test
    void closeWithoutSavingProducesNoRecord() {
        tracker.attach(editorA, false);
        edit(editorA);
        tracker.commandStarted("org.eclipse.ui.file.close");
        tracker.detach(editorA);
        tracker.commandEnded("org.eclipse.ui.file.close");
        assertEquals(0, recordedEntities());
    }

    @Test
    void closeWithSavingRecordsTheSaveBeforeTheClose() {
        tracker.attach(editorA, false);
        edit(editorA);
        tracker.commandStarted("org.eclipse.ui.file.close");
        assertEquals(SaveVerdict.SAVED_HEURISTIC, tracker.dirtyChanged(editorA, false, id("svc")));
        tracker.detach(editorA);
        assertEquals(1, recordedEntities());
    }

    @Test
    void shutdownStopsRecording() {
        tracker.attach(editorA, false);
        edit(editorA);
        detector.shutdown();
        assertEquals(SaveVerdict.IGNORED_SHUTDOWN, tracker.dirtyChanged(editorA, false, id("svc")));
        assertEquals(0, recordedEntities());
    }

    @Test
    void saveAllRecordsEveryDirtyEditorOnce() {
        Object[] editors = new Object[20];
        for (int i = 0; i < editors.length; i++) {
            editors[i] = new Object();
            tracker.attach(editors[i], false);
            edit(editors[i]);
        }
        tracker.commandStarted(CommandTracker.FILE_SAVE_ALL);
        for (int i = 0; i < editors.length; i++) {
            final String name = "svc" + i;
            assertEquals(SaveVerdict.SAVED_CONFIRMED, tracker.dirtyChanged(editors[i], false, id(name)));
            // multi-page editors repeat the notification
            assertEquals(SaveVerdict.NO_CHANGE, tracker.dirtyChanged(editors[i], false, id(name)));
        }
        tracker.commandEnded(CommandTracker.FILE_SAVE_ALL);
        assertEquals(20, recordedEntities());
        assertEquals(20, identityCalls.get());
    }

    @Test
    void identityIsOnlyResolvedForCountedSaves() {
        tracker.attach(editorA, false);
        tracker.attach(editorB, false);
        for (int i = 0; i < 100; i++) {
            tracker.dirtyChanged(editorA, true, id("a"));
            tracker.dirtyChanged(editorA, true, id("a"));
        }
        assertEquals(0, identityCalls.get());
    }

    @Test
    void unparseableIdentityIsCountedNotRecorded() {
        tracker.attach(editorA, false);
        edit(editorA);
        tracker.dirtyChanged(editorA, false, () -> null);
        assertEquals(0, recordedEntities());
        assertEquals(1, metrics.unparsedCount());
        edit(editorA);
        tracker.dirtyChanged(editorA, false, () -> {
            throw new IllegalStateException("part disposed");
        });
        assertEquals(1, metrics.identityErrorCount());
        assertNull(day());
    }

    @Test
    void dirtyFirstSeenForUnknownEditorIsTrackedFromThen() {
        // an editor realised without partOpened: first dirty notification attaches it
        assertEquals(SaveVerdict.NOW_DIRTY, tracker.dirtyChanged(editorB, true, id("b")));
        nanos.advanceMillis(5000);
        assertEquals(SaveVerdict.SAVED_HEURISTIC, tracker.dirtyChanged(editorB, false, id("b")));
        assertNotNull(day());
    }

    @Test
    void recorderListenerFiresOncePerRecordedSaveAndNotForIgnored() {
        AtomicInteger fired = new AtomicInteger();
        recorder.setListener(d -> fired.incrementAndGet());
        tracker.attach(editorA, false);
        edit(editorA);
        tracker.commandStarted(CommandTracker.FILE_REVERT);
        tracker.dirtyChanged(editorA, false, id("x"));
        tracker.commandEnded(CommandTracker.FILE_REVERT);
        assertEquals(0, fired.get());
        edit(editorA);
        tracker.dirtyChanged(editorA, false, id("x"));
        assertEquals(1, fired.get());
    }
}
