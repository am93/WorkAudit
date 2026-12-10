package org.brlog.workaudit.tracking;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

import org.brlog.workaudit.model.SaveVerdict;

/**
 * Per-editor dirty-state machine: turns "the dirty flag of editor X changed to Y" into a {@link SaveVerdict}. The
 * editors are identified by any object (the workbench part reference, compared by identity), so the class has no
 * Eclipse dependency. An event is O(1): one identity-map lookup and a read of the command tracker. Thread-safe.
 */
public final class SaveDetector {
    /** Upper bound of tracked editors (open editors of a normal session are far fewer). */
    public static final int MAX_TRACKED = 4096;
    /** dirty -> clean sooner than this after becoming dirty is a flicker, not a save (unless a save command runs). */
    public static final long DEFAULT_MIN_DIRTY_NANOS = 150_000_000L;
    /** A command without a post-callback is forgotten after this long. */
    public static final long COMMAND_TTL_NANOS = 120_000_000_000L;

    private static final class State {
        boolean dirty;
        long dirtySinceNanos;
    }

    private final LongSupplier nanoTime;
    private final long minDirtyNanos;
    private final CommandTracker commands;
    private final Map<Object, State> states = new IdentityHashMap<>();
    private boolean shutdown;
    private long untracked;

    public SaveDetector(LongSupplier nanoTime) {
        this(nanoTime, DEFAULT_MIN_DIRTY_NANOS);
    }

    public SaveDetector(LongSupplier nanoTime, long minDirtyNanos) {
        this.nanoTime = nanoTime;
        this.minDirtyNanos = minDirtyNanos;
        this.commands = new CommandTracker(nanoTime, COMMAND_TTL_NANOS);
    }

    public CommandTracker commands() {
        return commands;
    }

    /**
     * Starts tracking {@code key} with its current dirty flag as the baseline (editor opened, startup scan). Restored
     * editors are clean at this point, so nothing is recorded for them.
     *
     * @return false when the tracking limit is reached
     */
    public synchronized boolean attach(Object key, boolean dirtyNow) {
        State s = states.get(key);
        if (s == null) {
            if (states.size() >= MAX_TRACKED) {
                untracked++;
                return false;
            }
            s = new State();
            states.put(key, s);
        }
        s.dirty = dirtyNow;
        s.dirtySinceNanos = nanoTime.getAsLong();
        return true;
    }

    /** Stops tracking {@code key} (editor closed). */
    public synchronized void detach(Object key) {
        states.remove(key);
    }

    /** After this, every notification is ignored (workbench shutdown). */
    public synchronized void shutdown() {
        shutdown = true;
    }

    public synchronized int tracked() {
        return states.size();
    }

    public synchronized long untrackedCount() {
        return untracked;
    }

    /** Classifies the notification "the dirty flag of {@code key} is now {@code dirtyNow}". */
    public synchronized SaveVerdict dirtyChanged(Object key, boolean dirtyNow) {
        if (shutdown) {
            return SaveVerdict.IGNORED_SHUTDOWN;
        }
        State s = states.get(key);
        if (s == null) {
            if (dirtyNow && attach(key, true)) {
                return SaveVerdict.NOW_DIRTY;
            }
            return SaveVerdict.IGNORED_UNTRACKED;
        }
        if (s.dirty == dirtyNow) {
            return SaveVerdict.NO_CHANGE;
        }
        long now = nanoTime.getAsLong();
        if (dirtyNow) {
            s.dirty = true;
            s.dirtySinceNanos = now;
            return SaveVerdict.NOW_DIRTY;
        }
        s.dirty = false;
        if (commands.inFlight(CommandTracker.Flight.DISCARD)) {
            return SaveVerdict.IGNORED_DISCARD;
        }
        boolean saveCommand = commands.inFlight(CommandTracker.Flight.SAVE);
        if (!saveCommand && now - s.dirtySinceNanos < minDirtyNanos) {
            return SaveVerdict.IGNORED_FLICKER;
        }
        return saveCommand ? SaveVerdict.SAVED_CONFIRMED : SaveVerdict.SAVED_HEURISTIC;
    }
}
