package org.brlog.workaudit.tracking;

import java.time.Clock;
import java.time.Instant;
import java.util.function.Supplier;

import org.brlog.workaudit.metrics.Metrics;
import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.EntityRef;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.model.SaveVerdict;
import org.brlog.workaudit.settings.DetectionMode;

/**
 * The pure core of the Phase 2 listeners: one call per dirty-state notification. Classifies it with the
 * {@link SaveDetector}; only for a save the identity is resolved (the supplier reads the tooltip, so nothing is parsed
 * for the vast majority of notifications) and the save is recorded. All work is O(1) map lookups.
 */
public final class EditTracker {
    /** Who was saved and what it is; resolved lazily at save time. */
    public record Identity(EntityRef entity, EntityType type) {
    }

    private final SaveDetector detector;
    private final EditRecorder recorder;
    private final Metrics metrics;
    private final Clock clock;
    private final Supplier<DetectionMode> mode;

    public EditTracker(SaveDetector detector, EditRecorder recorder, Metrics metrics, Clock clock,
            Supplier<DetectionMode> mode) {
        this.detector = detector;
        this.recorder = recorder;
        this.metrics = metrics;
        this.clock = clock;
        this.mode = mode;
    }

    public SaveDetector detector() {
        return detector;
    }

    public EditRecorder recorder() {
        return recorder;
    }

    /** An editor became known (opened, or found by the startup scan). */
    public void attach(Object key, boolean dirtyNow) {
        detector.attach(key, dirtyNow);
    }

    /** An editor was closed. */
    public void detach(Object key) {
        detector.detach(key);
    }

    public void commandStarted(String commandId) {
        detector.commands().started(commandId);
    }

    public void commandEnded(String commandId) {
        detector.commands().ended(commandId);
    }

    /**
     * @param identity called only when the notification is a save that counts; may return null (not an Integration
     *        Server asset) or throw (counted, never propagated)
     */
    public SaveVerdict dirtyChanged(Object key, boolean dirtyNow, Supplier<Identity> identity) {
        long t0 = System.nanoTime();
        Instant when = clock.instant();
        String command = dirtyNow ? null : detector.commands().current();
        SaveVerdict v = detector.dirtyChanged(key, dirtyNow);
        metrics.event(v);
        if (!dirtyNow && v != SaveVerdict.NO_CHANGE && v != SaveVerdict.IGNORED_UNTRACKED) {
            metrics.cleanTransition(command);
        }
        if (v.isSave() && (v == SaveVerdict.SAVED_CONFIRMED || mode.get() == DetectionMode.LENIENT)) {
            record(identity, when);
        }
        metrics.addNanos(System.nanoTime() - t0);
        return v;
    }

    private void record(Supplier<Identity> identity, Instant when) {
        Identity id;
        try {
            id = identity.get();
        } catch (RuntimeException e) {
            metrics.identityError();
            return;
        }
        if (id == null || id.entity() == null) {
            metrics.unparsed();
            return;
        }
        EntityType type = id.type() == null ? EntityType.UNKNOWN : id.type();
        if (recorder.recordSave(id.entity(), type, when) == DayRecord.Outcome.RECORDED) {
            metrics.recorded();
        } else {
            metrics.droppedCap();
        }
    }
}
