package org.brlog.workaudit.store;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import java.util.function.IntSupplier;

import org.brlog.workaudit.metrics.Metrics;
import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.settings.Retention;
import org.brlog.workaudit.tracking.EditRecorder;

/**
 * The work of the low-priority writer job, without the Job: {@link #flush()} merges days that were touched before
 * their file was read, writes the changed days (one small file each), and applies the retention. All store access is
 * serialised on one lock, so a flush, a clear and a read can never interleave. Phase 2 calls {@link #flush()} from a
 * background job (3 s after the first change) and synchronously on shutdown; never from the UI thread.
 */
public final class PersistCoordinator {
    private final EditRecorder recorder;
    private final DayStore store;
    private final Metrics metrics;
    private final Clock clock;
    private final IntSupplier retentionDays;
    private final StoreLog log;
    private final Object io = new Object();
    private LocalDate lastPruneDay;
    private int lastPruneRetention = -1;

    public PersistCoordinator(EditRecorder recorder, DayStore store, Metrics metrics, Clock clock,
            IntSupplier retentionDays, StoreLog log) {
        this.recorder = recorder;
        this.store = store;
        this.metrics = metrics;
        this.clock = clock;
        this.retentionDays = retentionDays;
        this.log = log == null ? StoreLog.NONE : log;
    }

    /** @return the number of day files written */
    public int flush() {
        synchronized (io) {
            for (LocalDate d : recorder.unloadedDirtyDays()) {
                try {
                    recorder.mergeLoaded(d, store.load(d).orElse(null));
                } catch (IOException e) {
                    // the file may be locked for a moment: keep the day unloaded and dirty (so it is never written
                    // over the stored data) and let the next flush retry
                    metrics.loadUnavailable();
                    log.log("WorkAudit: cannot read a day file now, will retry", e);
                }
            }
            int written = 0;
            for (DayRecord day : recorder.drainDirty()) {
                try {
                    store.save(day);
                    written++;
                } catch (IOException | RuntimeException e) {
                    recorder.markDirty(day.date());
                    metrics.writeFailure();
                    log.log("WorkAudit: cannot write a day file", e);
                }
            }
            pruneIfNeeded();
            return written;
        }
    }

    /** Applies the retention now (normally done by {@link #flush()} once per day / setting change). */
    public int prune() {
        synchronized (io) {
            return doPrune();
        }
    }

    private void pruneIfNeeded() {
        LocalDate today = LocalDate.now(clock);
        int r = Retention.clamp(retentionDays.getAsInt());
        if (!today.equals(lastPruneDay) || r != lastPruneRetention) {
            doPrune();
        }
    }

    private int doPrune() {
        LocalDate today = LocalDate.now(clock);
        int r = Retention.clamp(retentionDays.getAsInt());
        int n = store.prune(today, r);
        recorder.pruneBefore(Retention.oldestKept(today, r));
        lastPruneDay = today;
        lastPruneRetention = r;
        return n;
    }

    /**
     * Reads a day for display: from memory when this session recorded it, otherwise from its file (not retained, so
     * memory stays bounded). @return a private copy, or null when the day is unknown or its file cannot be read now
     */
    public DayRecord read(LocalDate day) {
        synchronized (io) {
            try {
                if (recorder.days().contains(day)) {
                    if (!recorder.isLoaded(day)) {
                        recorder.mergeLoaded(day, store.load(day).orElse(null));
                    }
                    return recorder.snapshot(day);
                }
                return store.load(day).orElse(null);
            } catch (IOException e) {
                metrics.loadUnavailable();
                log.log("WorkAudit: cannot read a day file now", e);
                return null;
            }
        }
    }

    /** @return the days that have data (memory or file), newest first */
    public List<LocalDate> days() {
        synchronized (io) {
            TreeSet<LocalDate> all = new TreeSet<>(store.listDays());
            for (LocalDate d : recorder.days()) {
                DayRecord s = recorder.snapshot(d);
                if (s != null && !s.isEmpty()) {
                    all.add(d);
                }
            }
            List<LocalDate> l = new ArrayList<>(all);
            Collections.reverse(l);
            return l;
        }
    }

    public void clearDay(LocalDate day) {
        synchronized (io) {
            recorder.clearDay(day);
            store.delete(day);
        }
    }

    public void clearAll() {
        synchronized (io) {
            recorder.clearAll();
            store.deleteAll();
        }
    }
}
