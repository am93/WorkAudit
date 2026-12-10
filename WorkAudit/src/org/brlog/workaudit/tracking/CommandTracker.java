package org.brlog.workaudit.tracking;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Remembers which workbench commands are executing right now (fed by an {@code IExecutionListener}: preExecute and one
 * of the post/notHandled callbacks). A dirty -> clean notification is classified with it: during a save command it is
 * a confirmed save, during revert / undo / redo it is a discard. {@code preExecute} sees EVERY command, so
 * {@link #started} is a string switch plus a push on a tiny list. Entries expire after a time-to-live so that a missing
 * post-callback can never suppress detection for good. Thread-safe.
 */
public final class CommandTracker {
    /** Commands that matter for the classification. */
    public enum Flight {
        SAVE, DISCARD, CLOSE
    }

    public static final String FILE_SAVE = "org.eclipse.ui.file.save";
    public static final String FILE_SAVE_ALL = "org.eclipse.ui.file.saveAll";
    public static final String FILE_SAVE_AS = "org.eclipse.ui.file.saveAs";
    public static final String FILE_REVERT = "org.eclipse.ui.file.revert";
    public static final String EDIT_UNDO = "org.eclipse.ui.edit.undo";
    public static final String EDIT_REDO = "org.eclipse.ui.edit.redo";

    public static final int MAX_DEPTH = 64;

    private static final class Entry {
        final String id;
        final Flight flight;
        final long startedNanos;

        Entry(String id, Flight flight, long startedNanos) {
            this.id = id;
            this.flight = flight;
            this.startedNanos = startedNanos;
        }
    }

    private final LongSupplier nanoTime;
    private final long ttlNanos;
    private final List<Entry> stack = new ArrayList<>();

    public CommandTracker(LongSupplier nanoTime, long ttlNanos) {
        this.nanoTime = nanoTime;
        this.ttlNanos = ttlNanos;
    }

    /** @return the class of {@code commandId}, or null for a command that does not matter */
    public static Flight classify(String commandId) {
        if (commandId == null) {
            return null;
        }
        switch (commandId) {
        case FILE_SAVE:
        case FILE_SAVE_ALL:
        case FILE_SAVE_AS:
            return Flight.SAVE;
        case FILE_REVERT:
        case EDIT_UNDO:
        case EDIT_REDO:
            return Flight.DISCARD;
        case "org.eclipse.ui.file.close":
        case "org.eclipse.ui.file.closeAll":
        case "org.eclipse.ui.file.closeOthers":
        case "org.eclipse.ui.file.closePart":
        case "org.eclipse.ui.file.exit":
        case "org.eclipse.ui.file.restartWorkbench":
            return Flight.CLOSE;
        default:
            return null;
        }
    }

    public synchronized void started(String commandId) {
        if (commandId == null) {
            return;
        }
        long now = nanoTime.getAsLong();
        expire(now);
        if (stack.size() >= MAX_DEPTH) {
            stack.remove(0);
        }
        stack.add(new Entry(commandId, classify(commandId), now));
    }

    /** Removes the most recent entry of {@code commandId} (post-success, post-failure and not-handled all land here). */
    public synchronized void ended(String commandId) {
        for (int i = stack.size() - 1; i >= 0; i--) {
            if (stack.get(i).id.equals(commandId)) {
                stack.remove(i);
                return;
            }
        }
    }

    /** @return true when a command of class {@code f} is executing (and has not expired) */
    public synchronized boolean inFlight(Flight f) {
        expire(nanoTime.getAsLong());
        for (int i = stack.size() - 1; i >= 0; i--) {
            if (stack.get(i).flight == f) {
                return true;
            }
        }
        return false;
    }

    /** @return the id of the innermost executing command, or null when none */
    public synchronized String current() {
        expire(nanoTime.getAsLong());
        return stack.isEmpty() ? null : stack.get(stack.size() - 1).id;
    }

    public synchronized int depth() {
        return stack.size();
    }

    private void expire(long now) {
        while (!stack.isEmpty() && now - stack.get(0).startedNanos > ttlNanos) {
            stack.remove(0);
        }
    }
}
