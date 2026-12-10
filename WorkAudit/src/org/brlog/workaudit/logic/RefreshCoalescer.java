package org.brlog.workaudit.logic;

import java.util.function.LongSupplier;

/**
 * Decides when the view is refreshed: change notifications can come in bursts (Save All) from any thread; the view
 * refreshes at most once per {@code minIntervalMillis}, only while visible, and never after disposal. Hidden: the
 * change is only remembered and the refresh runs when the view becomes visible. No timer of its own: the owner
 * provides a {@link Scheduler} that runs {@link #run()} once on the UI thread after the given delay.
 * Thread-safe; the scheduler is called outside the lock.
 */
public final class RefreshCoalescer {
    /** Runs {@link RefreshCoalescer#run()} once, on the UI thread, after {@code delayMillis}. */
    public interface Scheduler {
        void schedule(long delayMillis, Runnable r);
    }

    private final long minIntervalMillis;
    private final LongSupplier nowMillis;
    private final Scheduler scheduler;
    private final Runnable action;
    private boolean visible;
    private boolean disposed;
    private boolean stale;
    private boolean scheduled;
    private boolean everRun;
    private long lastRunMillis;
    private long refreshes;

    public RefreshCoalescer(long minIntervalMillis, LongSupplier nowMillis, Scheduler scheduler, Runnable action) {
        this.minIntervalMillis = minIntervalMillis;
        this.nowMillis = nowMillis;
        this.scheduler = scheduler;
        this.action = action;
    }

    /** Something changed. */
    public void changed() {
        long delay = -1;
        synchronized (this) {
            if (disposed) {
                return;
            }
            stale = true;
            if (visible && !scheduled) {
                scheduled = true;
                delay = delayNow();
            }
        }
        if (delay >= 0) {
            scheduler.schedule(delay, this::run);
        }
    }

    public void setVisible(boolean v) {
        long delay = -1;
        synchronized (this) {
            if (disposed) {
                return;
            }
            visible = v;
            if (v && stale && !scheduled) {
                scheduled = true;
                delay = delayNow();
            }
        }
        if (delay >= 0) {
            scheduler.schedule(delay, this::run);
        }
    }

    public synchronized void dispose() {
        disposed = true;
        stale = false;
    }

    /** Called by the scheduler on the UI thread. */
    public void run() {
        synchronized (this) {
            scheduled = false;
            if (disposed || !visible || !stale) {
                return;
            }
            stale = false;
            everRun = true;
            lastRunMillis = nowMillis.getAsLong();
            refreshes++;
        }
        action.run();
    }

    public synchronized boolean isStale() {
        return stale;
    }

    public synchronized long refreshCount() {
        return refreshes;
    }

    private long delayNow() {
        if (!everRun) {
            return 0;
        }
        long wait = minIntervalMillis - (nowMillis.getAsLong() - lastRunMillis);
        return wait < 0 ? 0 : Math.min(wait, minIntervalMillis);
    }
}
