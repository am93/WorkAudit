package org.brlog.workaudit.ui;

import java.time.Instant;

import org.brlog.workaudit.Activator;
import org.brlog.workaudit.store.DayStore;
import org.brlog.workaudit.store.PersistCoordinator;
import org.brlog.workaudit.tracking.EditRecorder;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;

/**
 * Low priority background job that writes the changed days. {@code schedule(delay)} on a waiting or sleeping job has
 * no effect, so every change within the delay is written by one run (throttle). Never touches the UI thread.
 */
final class WriterJob extends Job {
    static final long DELAY_MILLIS = 3000;
    static final long RETRY_MILLIS = 30_000;

    private final PersistCoordinator coordinator;
    private final EditRecorder recorder;
    private final DayStore store;
    private volatile boolean stopped;
    private boolean first = true;

    WriterJob(PersistCoordinator coordinator, EditRecorder recorder, DayStore store) {
        super("WorkAudit: write day files"); //$NON-NLS-1$
        this.coordinator = coordinator;
        this.recorder = recorder;
        this.store = store;
        setSystem(true);
        setPriority(Job.DECORATE);
    }

    void requestWrite() {
        if (!stopped) {
            schedule(DELAY_MILLIS);
        }
    }

    void requestSoon() {
        if (!stopped) {
            schedule(500);
        }
    }

    /** Cancels and waits (bounded) for a running run, then no further runs are accepted. */
    void stop() {
        stopped = true;
        cancel();
        try {
            join(5000, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            // job manager already gone
        }
    }

    @Override
    protected IStatus run(IProgressMonitor monitor) {
        if (stopped) {
            return Status.CANCEL_STATUS;
        }
        try {
            SettingsStore.ensureLoaded();
            if (first) {
                first = false;
                store.cleanStaleTempFiles(Instant.now());
            }
            coordinator.flush();
        } catch (RuntimeException e) {
            Activator.log("Writer job failed", e); //$NON-NLS-1$
        }
        if (!stopped && recorder.hasDirty()) {
            schedule(RETRY_MILLIS);
        }
        return Status.OK_STATUS;
    }
}
