package org.brlog.workaudit.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.EntityRef;
import org.brlog.workaudit.model.EntityType;

/**
 * In-memory log of the days: {@link #recordSave} buckets an event into the local date of its timestamp (computed from
 * the instant and the clock's zone, so there is no timer and no midnight polling, and DST cannot skew it) and extends
 * first/last of the entity chain. A recorded save is a few map lookups under one lock; listeners are called after the
 * lock is released. Days read from disk are merged in with {@link #mergeLoaded}; a day is written back only after it
 * was merged ({@link #drainDirty}), so a write can never overwrite older data of the same day. Thread-safe.
 */
public final class EditRecorder {
    /** Notified (outside the lock, on the recording thread) when a day changed. */
    public interface Listener {
        void dayChanged(LocalDate day);
    }

    private static final class Entry {
        DayRecord record;
        boolean dirty;
        boolean loaded;

        Entry(DayRecord record) {
            this.record = record;
        }
    }

    private final Clock clock;
    private final Map<LocalDate, Entry> days = new TreeMap<>();
    private volatile Listener listener;

    public EditRecorder(Clock clock) {
        this.clock = clock;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    /** Records a save at the clock's current instant. */
    public DayRecord.Outcome recordSave(EntityRef ref, EntityType type) {
        return recordSave(ref, type, clock.instant());
    }

    public DayRecord.Outcome recordSave(EntityRef ref, EntityType type, Instant when) {
        LocalDate day = LocalDate.ofInstant(when, clock.getZone());
        DayRecord.Outcome out;
        synchronized (this) {
            Entry e = days.get(day);
            if (e == null) {
                e = new Entry(new DayRecord(day, clock.getZone()));
                days.put(day, e);
            }
            out = e.record.record(ref, type, when.toEpochMilli());
            if (out == DayRecord.Outcome.RECORDED) {
                e.dirty = true;
            }
        }
        if (out == DayRecord.Outcome.RECORDED) {
            fire(day);
        }
        return out;
    }

    /**
     * Merges the stored day {@code stored} (null when there is no file) into memory and marks the day as loaded.
     *
     * @return number of entities dropped by the caps
     */
    public int mergeLoaded(LocalDate day, DayRecord stored) {
        int dropped = 0;
        synchronized (this) {
            Entry e = days.get(day);
            if (e == null) {
                e = new Entry(new DayRecord(day, stored == null ? clock.getZone() : stored.zone()));
                days.put(day, e);
            }
            if (stored != null) {
                boolean hadMemory = e.record.entityCount() > 0;
                DayRecord merged = new DayRecord(day, stored.zone());
                dropped = merged.merge(stored);
                dropped += merged.merge(e.record);
                e.record = merged;
                if (hadMemory) {
                    // edits recorded before the load finished are not in the file yet
                    e.dirty = true;
                }
            }
            e.loaded = true;
        }
        fire(day);
        return dropped;
    }

    /** @return days that have in-memory edits but were not merged with their file yet (oldest first) */
    public synchronized List<LocalDate> unloadedDirtyDays() {
        List<LocalDate> l = new ArrayList<>();
        for (Map.Entry<LocalDate, Entry> me : days.entrySet()) {
            if (me.getValue().dirty && !me.getValue().loaded) {
                l.add(me.getKey());
            }
        }
        return l;
    }

    /** @return copies of the loaded days that changed since the last drain; clears their dirty flags */
    public synchronized List<DayRecord> drainDirty() {
        List<DayRecord> l = new ArrayList<>();
        for (Entry e : days.values()) {
            if (e.dirty && e.loaded) {
                e.dirty = false;
                l.add(e.record.copy());
            }
        }
        return l;
    }

    /** Marks a day as needing a write again (the write failed). */
    public synchronized void markDirty(LocalDate day) {
        Entry e = days.get(day);
        if (e != null) {
            e.dirty = true;
        }
    }

    public synchronized boolean hasDirty() {
        for (Entry e : days.values()) {
            if (e.dirty) {
                return true;
            }
        }
        return false;
    }

    /** @return a copy of the day, or null when nothing is known about it in memory */
    public synchronized DayRecord snapshot(LocalDate day) {
        Entry e = days.get(day);
        return e == null ? null : e.record.copy();
    }

    public synchronized boolean isLoaded(LocalDate day) {
        Entry e = days.get(day);
        return e != null && e.loaded;
    }

    /** @return the days in memory, ascending */
    public synchronized List<LocalDate> days() {
        return new ArrayList<>(days.keySet());
    }

    public void clearDay(LocalDate day) {
        synchronized (this) {
            days.remove(day);
        }
        fire(day);
    }

    public void clearAll() {
        List<LocalDate> gone;
        synchronized (this) {
            gone = new ArrayList<>(days.keySet());
            days.clear();
        }
        for (LocalDate d : gone) {
            fire(d);
        }
    }

    /** Drops days older than {@code oldestKept} from memory; returns how many were removed. */
    public synchronized int pruneBefore(LocalDate oldestKept) {
        int n = 0;
        for (Iterator<LocalDate> it = days.keySet().iterator(); it.hasNext();) {
            if (it.next().isBefore(oldestKept)) {
                it.remove();
                n++;
            }
        }
        return n;
    }

    private void fire(LocalDate day) {
        Listener l = listener;
        if (l != null) {
            try {
                l.dayChanged(day);
            } catch (RuntimeException ex) {
                // a failing view must never break recording
            }
        }
    }
}
