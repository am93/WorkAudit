package org.brlog.workaudit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.brlog.workaudit.model.SaveVerdict;
import org.brlog.workaudit.tracking.CommandTracker;
import org.brlog.workaudit.tracking.CommandTracker.Flight;
import org.brlog.workaudit.tracking.SaveDetector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DetectorTest {
    private Fixtures.Ticker t;
    private SaveDetector d;
    private final Object a = new Object();
    private final Object b = new Object();

    @BeforeEach
    void setUp() {
        t = new Fixtures.Ticker();
        d = new SaveDetector(t);
    }

    private void dirty(Object k) {
        assertEquals(SaveVerdict.NOW_DIRTY, d.dirtyChanged(k, true));
        t.advanceMillis(5_000);
    }

    @Test
    void cleanAfterDirtyWithoutCommandIsHeuristicSave() {
        d.attach(a, false);
        dirty(a);
        assertEquals(SaveVerdict.SAVED_HEURISTIC, d.dirtyChanged(a, false));
    }

    @Test
    void saveCommandInFlightConfirms() {
        d.attach(a, false);
        dirty(a);
        d.commands().started(CommandTracker.FILE_SAVE);
        assertEquals(SaveVerdict.SAVED_CONFIRMED, d.dirtyChanged(a, false));
    }

    @Test
    void saveAllAndSaveAsConfirmToo() {
        for (String id : new String[] { CommandTracker.FILE_SAVE_ALL, CommandTracker.FILE_SAVE_AS }) {
            SaveDetector x = new SaveDetector(t);
            Object k = new Object();
            x.attach(k, false);
            x.dirtyChanged(k, true);
            t.advanceMillis(1000);
            x.commands().started(id);
            assertEquals(SaveVerdict.SAVED_CONFIRMED, x.dirtyChanged(k, false), id);
        }
    }

    @Test
    void saveAllWithManyEditorsConfirmsEach() {
        Object[] ks = new Object[50];
        for (int i = 0; i < ks.length; i++) {
            ks[i] = new Object();
            d.attach(ks[i], false);
            d.dirtyChanged(ks[i], true);
        }
        t.advanceMillis(1000);
        d.commands().started(CommandTracker.FILE_SAVE_ALL);
        for (Object k : ks) {
            assertEquals(SaveVerdict.SAVED_CONFIRMED, d.dirtyChanged(k, false));
        }
        d.commands().ended(CommandTracker.FILE_SAVE_ALL);
        assertEquals(0, d.commands().depth());
    }

    @Test
    void revertIsNotASave() {
        d.attach(a, false);
        dirty(a);
        d.commands().started(CommandTracker.FILE_REVERT);
        assertEquals(SaveVerdict.IGNORED_DISCARD, d.dirtyChanged(a, false));
    }

    @Test
    void undoAndRedoBackToCleanAreNotSaves() {
        for (String id : new String[] { CommandTracker.EDIT_UNDO, CommandTracker.EDIT_REDO }) {
            SaveDetector x = new SaveDetector(t);
            Object k = new Object();
            x.attach(k, false);
            x.dirtyChanged(k, true);
            t.advanceMillis(1000);
            x.commands().started(id);
            assertEquals(SaveVerdict.IGNORED_DISCARD, x.dirtyChanged(k, false), id);
        }
    }

    @Test
    void discardWinsOverSaveWhenBothInFlight() {
        d.attach(a, false);
        dirty(a);
        d.commands().started(CommandTracker.FILE_SAVE);
        d.commands().started(CommandTracker.EDIT_UNDO);
        assertEquals(SaveVerdict.IGNORED_DISCARD, d.dirtyChanged(a, false));
    }

    @Test
    void afterTheCommandEndsDetectionResumes() {
        d.attach(a, false);
        dirty(a);
        d.commands().started(CommandTracker.FILE_REVERT);
        d.commands().ended(CommandTracker.FILE_REVERT);
        assertEquals(SaveVerdict.SAVED_HEURISTIC, d.dirtyChanged(a, false));
    }

    @Test
    void flickerIsIgnoredUnlessASaveRuns() {
        d.attach(a, false);
        d.dirtyChanged(a, true);
        t.advanceMillis(20);
        assertEquals(SaveVerdict.IGNORED_FLICKER, d.dirtyChanged(a, false));
        d.dirtyChanged(a, true);
        t.advanceMillis(20);
        d.commands().started(CommandTracker.FILE_SAVE);
        assertEquals(SaveVerdict.SAVED_CONFIRMED, d.dirtyChanged(a, false));
    }

    @Test
    void repeatedNotificationsAreNoChange() {
        d.attach(a, false);
        assertEquals(SaveVerdict.NO_CHANGE, d.dirtyChanged(a, false));
        dirty(a);
        assertEquals(SaveVerdict.NO_CHANGE, d.dirtyChanged(a, true));
        assertEquals(SaveVerdict.SAVED_HEURISTIC, d.dirtyChanged(a, false));
        assertEquals(SaveVerdict.NO_CHANGE, d.dirtyChanged(a, false));
    }

    @Test
    void justLookingRecordsNothing() {
        d.attach(a, false);
        assertFalse(d.dirtyChanged(a, false).isSave());
    }

    @Test
    void editorRestoredDirtyAtAttachIsOnlyASaveWhenItBecomesCleanLater() {
        d.attach(a, true);
        t.advanceMillis(5000);
        assertEquals(SaveVerdict.SAVED_HEURISTIC, d.dirtyChanged(a, false));
    }

    @Test
    void cleanNotificationForUnknownEditorIsIgnored() {
        assertEquals(SaveVerdict.IGNORED_UNTRACKED, d.dirtyChanged(a, false));
        assertEquals(0, d.tracked());
    }

    @Test
    void dirtyNotificationForUnknownEditorAttachesIt() {
        assertEquals(SaveVerdict.NOW_DIRTY, d.dirtyChanged(a, true));
        assertEquals(1, d.tracked());
    }

    @Test
    void detachForgetsTheEditor() {
        d.attach(a, false);
        dirty(a);
        d.detach(a);
        assertEquals(SaveVerdict.IGNORED_UNTRACKED, d.dirtyChanged(a, false));
    }

    @Test
    void editorsAreIndependent() {
        d.attach(a, false);
        d.attach(b, false);
        dirty(a);
        assertEquals(SaveVerdict.IGNORED_UNTRACKED.isSave(), d.dirtyChanged(b, false).isSave());
        assertEquals(SaveVerdict.SAVED_HEURISTIC, d.dirtyChanged(a, false));
    }

    @Test
    void identityNotEqualityDecidesTheKey() {
        String k1 = new String("x");
        String k2 = new String("x");
        d.attach(k1, false);
        d.dirtyChanged(k1, true);
        assertEquals(SaveVerdict.IGNORED_UNTRACKED, d.dirtyChanged(k2, false));
    }

    @Test
    void shutdownIgnoresEverything() {
        d.attach(a, false);
        dirty(a);
        d.shutdown();
        assertEquals(SaveVerdict.IGNORED_SHUTDOWN, d.dirtyChanged(a, false));
    }

    @Test
    void trackingIsBounded() {
        for (int i = 0; i < SaveDetector.MAX_TRACKED; i++) {
            assertTrue(d.attach(new Object(), false));
        }
        assertFalse(d.attach(new Object(), false));
        assertEquals(1, d.untrackedCount());
        assertEquals(SaveDetector.MAX_TRACKED, d.tracked());
    }

    // ---- CommandTracker ----

    @Test
    void classifyKnownCommands() {
        assertEquals(Flight.SAVE, CommandTracker.classify("org.eclipse.ui.file.save"));
        assertEquals(Flight.SAVE, CommandTracker.classify("org.eclipse.ui.file.saveAll"));
        assertEquals(Flight.SAVE, CommandTracker.classify("org.eclipse.ui.file.saveAs"));
        assertEquals(Flight.DISCARD, CommandTracker.classify("org.eclipse.ui.file.revert"));
        assertEquals(Flight.DISCARD, CommandTracker.classify("org.eclipse.ui.edit.undo"));
        assertEquals(Flight.CLOSE, CommandTracker.classify("org.eclipse.ui.file.close"));
        assertNull(CommandTracker.classify("org.eclipse.ui.edit.copy"));
        assertNull(CommandTracker.classify(null));
    }

    @Test
    void commandsNestAndEndInAnyOrder() {
        CommandTracker c = new CommandTracker(t, 1_000_000_000L);
        c.started("x");
        c.started(CommandTracker.FILE_SAVE);
        assertEquals(CommandTracker.FILE_SAVE, c.current());
        c.ended("x");
        assertTrue(c.inFlight(Flight.SAVE));
        c.ended(CommandTracker.FILE_SAVE);
        assertFalse(c.inFlight(Flight.SAVE));
        assertNull(c.current());
    }

    @Test
    void aMissingPostCallbackExpires() {
        CommandTracker c = new CommandTracker(t, 1_000_000_000L);
        c.started(CommandTracker.FILE_REVERT);
        assertTrue(c.inFlight(Flight.DISCARD));
        t.advanceMillis(1500);
        assertFalse(c.inFlight(Flight.DISCARD));
    }

    @Test
    void stackDepthIsBounded() {
        CommandTracker c = new CommandTracker(t, Long.MAX_VALUE / 2);
        for (int i = 0; i < CommandTracker.MAX_DEPTH + 20; i++) {
            c.started("cmd" + i);
        }
        assertEquals(CommandTracker.MAX_DEPTH, c.depth());
        c.ended("never started");
        assertEquals(CommandTracker.MAX_DEPTH, c.depth());
    }
}
