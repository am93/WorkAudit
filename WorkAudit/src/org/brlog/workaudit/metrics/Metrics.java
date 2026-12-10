package org.brlog.workaudit.metrics;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

import org.brlog.workaudit.model.SaveVerdict;

/**
 * Lightweight counters (pattern of the SafetyLight Metrics). The diagnostics text contains counts, timings and command
 * ids only: never host names, packages, entities or tooltips.
 */
public final class Metrics {
    /** At most this many distinct command ids are counted; further ones go to {@code (other)}. */
    public static final int MAX_COMMAND_IDS = 32;
    public static final String NO_COMMAND = "(none)";
    public static final String OTHER_COMMAND = "(other)";

    private final AtomicLong events = new AtomicLong();
    private final AtomicLong recorded = new AtomicLong();
    private final AtomicLong droppedCap = new AtomicLong();
    private final AtomicLong unparsed = new AtomicLong();
    private final AtomicLong identityErrors = new AtomicLong();
    private final AtomicLong handlingNanos = new AtomicLong();
    private final AtomicLong writes = new AtomicLong();
    private final AtomicLong writeFailures = new AtomicLong();
    private final AtomicLong writeNanos = new AtomicLong();
    private final AtomicLong writeBytes = new AtomicLong();
    private final AtomicLong loads = new AtomicLong();
    private final AtomicLong corruptFiles = new AtomicLong();
    private final AtomicLong loadUnavailable = new AtomicLong();
    private final AtomicLong prunedDays = new AtomicLong();
    private final AtomicLongArray verdicts = new AtomicLongArray(SaveVerdict.values().length);
    private final ConcurrentHashMap<String, AtomicLong> cleanByCommand = new ConcurrentHashMap<>();

    /** One dirty-state notification was classified. */
    public void event(SaveVerdict v) {
        events.incrementAndGet();
        verdicts.incrementAndGet(v.ordinal());
    }

    /** A dirty -> clean transition happened while {@code commandId} (null: none) was the innermost command. */
    public void cleanTransition(String commandId) {
        String k = commandId == null ? NO_COMMAND : commandId;
        AtomicLong c = cleanByCommand.get(k);
        if (c == null) {
            if (cleanByCommand.size() >= MAX_COMMAND_IDS) {
                k = OTHER_COMMAND;
            }
            c = cleanByCommand.computeIfAbsent(k, x -> new AtomicLong());
        }
        c.incrementAndGet();
    }

    public void recorded() {
        recorded.incrementAndGet();
    }

    public void droppedCap() {
        droppedCap.incrementAndGet();
    }

    public void unparsed() {
        unparsed.incrementAndGet();
    }

    public void identityError() {
        identityErrors.incrementAndGet();
    }

    public void addNanos(long n) {
        handlingNanos.addAndGet(n);
    }

    public void write(long nanos, long bytes) {
        writes.incrementAndGet();
        writeNanos.addAndGet(nanos);
        writeBytes.addAndGet(bytes);
    }

    public void writeFailure() {
        writeFailures.incrementAndGet();
    }

    public void load() {
        loads.incrementAndGet();
    }

    public void corruptFile() {
        corruptFiles.incrementAndGet();
    }

    /** A day file could not be read right now (transient I/O error); it was NOT treated as corrupt. */
    public void loadUnavailable() {
        loadUnavailable.incrementAndGet();
    }

    public long loadUnavailableCount() {
        return loadUnavailable.get();
    }

    public void pruned(int days) {
        prunedDays.addAndGet(days);
    }

    public long events() {
        return events.get();
    }

    public long recordedCount() {
        return recorded.get();
    }

    public long droppedCapCount() {
        return droppedCap.get();
    }

    public long unparsedCount() {
        return unparsed.get();
    }

    public long identityErrorCount() {
        return identityErrors.get();
    }

    public long totalNanos() {
        return handlingNanos.get();
    }

    public long writeCount() {
        return writes.get();
    }

    public long writeFailureCount() {
        return writeFailures.get();
    }

    public long writeNanosTotal() {
        return writeNanos.get();
    }

    public long writeBytesTotal() {
        return writeBytes.get();
    }

    public long loadCount() {
        return loads.get();
    }

    public long corruptFileCount() {
        return corruptFiles.get();
    }

    public long prunedDayCount() {
        return prunedDays.get();
    }

    public long verdictCount(SaveVerdict v) {
        return verdicts.get(v.ordinal());
    }

    public long cleanTransitions(String commandId) {
        AtomicLong c = cleanByCommand.get(commandId == null ? NO_COMMAND : commandId);
        return c == null ? 0 : c.get();
    }

    /** Text for "Copy diagnostics" (counters part). */
    public String diagnostics() {
        long ev = events.get();
        long n = handlingNanos.get();
        StringBuilder sb = new StringBuilder(512);
        sb.append("WorkAudit diagnostics\n");
        sb.append("dirty notifications: ").append(ev).append('\n');
        sb.append("recorded saves: ").append(recorded.get()).append(", dropped (day cap): ").append(droppedCap.get())
                .append(", identity not parseable: ").append(unparsed.get()).append(", identity errors: ")
                .append(identityErrors.get()).append('\n');
        sb.append("verdicts:");
        for (SaveVerdict v : SaveVerdict.values()) {
            sb.append(' ').append(v.name()).append('=').append(verdicts.get(v.ordinal()));
        }
        sb.append('\n');
        sb.append("total handling time: ").append(n / 1000).append(" us");
        if (ev > 0) {
            sb.append(" (avg ").append(n / ev / 1000).append(" us/notification)");
        }
        sb.append('\n');
        sb.append("day files: written ").append(writes.get()).append(" (").append(writeBytes.get()).append(" bytes, ")
                .append(writeNanos.get() / 1_000_000).append(" ms total), failed writes ").append(writeFailures.get())
                .append(", loaded ").append(loads.get()).append(", corrupt ").append(corruptFiles.get())
                .append(", unavailable (transient read errors) ").append(loadUnavailable.get())
                .append(", pruned days ").append(prunedDays.get()).append('\n');
        sb.append("clean transitions by command in flight:");
        Map<String, Long> sorted = new TreeMap<>();
        cleanByCommand.forEach((k, v) -> sorted.put(k, v.get()));
        if (sorted.isEmpty()) {
            sb.append(" none yet");
        }
        sorted.forEach((k, v) -> sb.append(' ').append(k).append('=').append(v));
        sb.append('\n');
        return sb.toString();
    }
}
