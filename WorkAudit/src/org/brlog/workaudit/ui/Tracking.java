package org.brlog.workaudit.ui;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.brlog.workaudit.Activator;
import org.brlog.workaudit.logic.IdentityResolver;
import org.brlog.workaudit.logic.TooltipCache;
import org.brlog.workaudit.metrics.EditorDiagnostics;
import org.brlog.workaudit.metrics.Metrics;
import org.brlog.workaudit.store.DayStore;
import org.brlog.workaudit.store.PersistCoordinator;
import org.brlog.workaudit.tracking.EditRecorder;
import org.brlog.workaudit.tracking.EditTracker;
import org.brlog.workaudit.tracking.SaveDetector;
import org.eclipse.core.commands.IExecutionListener;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchListener;
import org.eclipse.ui.commands.ICommandService;

/**
 * Owner of everything that records: clock, recorder, detector, tracker, store, writer job and the three workbench
 * listeners. One instance per workbench session; {@link #install} is idempotent (the early-startup hook and the view
 * both call it). Failure to install disables recording and is logged once; it never propagates.
 *
 * <p>Threads: workbench callbacks arrive on the UI thread (the dirty notification possibly elsewhere); the recorder,
 * detector and command tracker are thread-safe; all file I/O runs in the low priority {@link WriterJob} or in view
 * jobs. The recorder listener only schedules the writer job and sets flags (it is also called from job threads while
 * the store lock is held), it never calls the coordinator and never blocks.
 */
public final class Tracking {
    private static Tracking instance;
    private static boolean failed;

    private final IWorkbench workbench;
    private final Clock clock = Clock.systemDefaultZone();
    private final Metrics metrics = Activator.metrics();
    private final EditRecorder recorder = new EditRecorder(clock);
    private final SaveDetector detector = new SaveDetector(System::nanoTime);
    private final EditTracker tracker = new EditTracker(detector, recorder, metrics, clock,
            () -> SettingsStore.get().mode());
    private final TooltipCache tooltips = new TooltipCache(TooltipCache.DEFAULT_CAPACITY);
    private final DayStore store;
    private final PersistCoordinator coordinator;
    private final WriterJob writer;
    private final EditorWatcher editors;
    private final CommandWatcher commands;
    private final IExecutionListener commandListener;
    private final IWorkbenchListener workbenchListener;
    private final CopyOnWriteArrayList<Consumer<LocalDate>> changeListeners = new CopyOnWriteArrayList<>();
    private final Runnable settingsListener;
    private volatile boolean shutdown;

    private Tracking(IWorkbench workbench, Path dir) {
        this.workbench = workbench;
        this.store = new DayStore(dir, (m, t) -> Activator.log(m, t), metrics);
        this.coordinator = new PersistCoordinator(recorder, store, metrics, clock,
                () -> SettingsStore.get().retentionDays(), (m, t) -> Activator.log(m, t));
        this.writer = new WriterJob(coordinator, recorder, store);
        this.editors = new EditorWatcher(workbench, tracker, new IdentityResolver(tooltips));
        this.commands = new CommandWatcher(tracker);
        this.commandListener = commands;
        this.settingsListener = writer::requestSoon; // retention may have changed: the next flush prunes
        this.workbenchListener = new IWorkbenchListener() {
            @Override
            public boolean preShutdown(IWorkbench wb, boolean forced) {
                return true; // never veto; recording stays on in case the shutdown is cancelled elsewhere
            }

            @Override
            public void postShutdown(IWorkbench wb) {
                shutdown();
            }
        };
    }

    /**
     * Installs recording (UI thread). Order: command listener first (so a save in flight is seen), then the window and
     * part listeners with the scan of the realised editors, then the shutdown listener.
     *
     * @return the instance, or null when installation failed or is impossible (no state directory)
     */
    public static synchronized Tracking install(IWorkbench workbench) {
        if (instance != null || failed) {
            return instance;
        }
        try {
            Path dir = Activator.stateDirectory();
            if (dir == null) {
                failed = true;
                Activator.log("No state directory: recording is off", null); //$NON-NLS-1$
                return null;
            }
            Tracking t = new Tracking(workbench, dir);
            t.start();
            instance = t;
        } catch (RuntimeException | LinkageError e) {
            failed = true;
            Activator.log("Installation failed, recording is off", e); //$NON-NLS-1$
        }
        return instance;
    }

    /** @return the running instance or null (not installed, failed, or shut down) */
    public static synchronized Tracking get() {
        return instance;
    }

    /** Called by the bundle activator on stop; safe when nothing was installed. */
    public static void stopIfInstalled() {
        Tracking t;
        synchronized (Tracking.class) {
            t = instance;
        }
        if (t != null) {
            t.shutdown();
        }
    }

    private void start() {
        ICommandService cs = workbench.getService(ICommandService.class);
        if (cs != null) {
            cs.addExecutionListener(commandListener);
        }
        recorder.setListener(day -> {
            if (recorder.hasDirty()) {
                writer.requestWrite();
            }
            for (Consumer<LocalDate> l : changeListeners) {
                l.accept(day);
            }
        });
        SettingsStore.addListener(settingsListener);
        editors.start();
        workbench.addWorkbenchListener(workbenchListener);
        writer.schedule(2000); // first run: loads preferences, cleans temp files, applies the retention
    }

    /** Idempotent: stops detection, writes what is pending, detaches the listeners. */
    public void shutdown() {
        if (shutdown) {
            return;
        }
        shutdown = true;
        detector.shutdown(); // ignore everything that happens while the workbench closes
        try {
            ICommandService cs = workbench.getService(ICommandService.class);
            if (cs != null) {
                cs.removeExecutionListener(commandListener);
            }
        } catch (RuntimeException e) {
            // services already disposed
        }
        try {
            workbench.removeWorkbenchListener(workbenchListener);
        } catch (RuntimeException e) {
            // workbench already gone
        }
        SettingsStore.removeListener(settingsListener);
        editors.stop();
        writer.stop();
        try {
            coordinator.flush(); // bounded: one small file per dirty day
        } catch (RuntimeException e) {
            Activator.log("Final write failed", e); //$NON-NLS-1$
        }
        recorder.setListener(null);
        synchronized (Tracking.class) {
            if (instance == this) {
                instance = null;
            }
        }
    }

    public Clock clock() {
        return clock;
    }

    public PersistCoordinator coordinator() {
        return coordinator;
    }

    public EditRecorder recorder() {
        return recorder;
    }

    public void addChangeListener(Consumer<LocalDate> l) {
        changeListeners.addIfAbsent(l);
    }

    public void removeChangeListener(Consumer<LocalDate> l) {
        changeListeners.remove(l);
    }

    List<EditorDiagnostics.EditorInfo> describeEditors() {
        return editors.describeEditors();
    }

    /** Text of "Copy diagnostics": installation state, settings, counters and (separately) the editors. */
    String diagnosticsText(boolean redactHosts) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("WorkAudit ").append(Activator.PLUGIN_ID).append('\n'); //$NON-NLS-1$
        sb.append("tracking installed: yes, ").append(editors.stats()).append('\n'); //$NON-NLS-1$
        sb.append("detector tracked editors: ").append(detector.tracked()).append(", untracked (limit): ") //$NON-NLS-1$ //$NON-NLS-2$
                .append(detector.untrackedCount()).append('\n');
        var s = SettingsStore.get();
        sb.append("settings: mode=").append(s.mode()).append(", retention=").append(s.retentionDays()) //$NON-NLS-1$ //$NON-NLS-2$
                .append(" days, csv bom=").append(s.csvBom()).append(", type rules=").append(s.typeTable().rules().size()) //$NON-NLS-1$ //$NON-NLS-2$
                .append('\n');
        sb.append("days in memory: ").append(recorder.days().size()).append(", pending write: ") //$NON-NLS-1$ //$NON-NLS-2$
                .append(recorder.hasDirty()).append(", tooltip cache: ").append(tooltips.size()).append(" entries, ") //$NON-NLS-1$ //$NON-NLS-2$
                .append(tooltips.hits()).append(" hits, ").append(tooltips.parses()).append(" parses\n"); //$NON-NLS-1$ //$NON-NLS-2$
        sb.append(metrics.diagnostics());
        sb.append(EditorDiagnostics.format(describeEditors(), redactHosts));
        return sb.toString();
    }
}
