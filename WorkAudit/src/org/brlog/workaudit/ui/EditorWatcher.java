package org.brlog.workaudit.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.brlog.workaudit.Activator;
import org.brlog.workaudit.logic.EditorRegistry;
import org.brlog.workaudit.logic.IdentityResolver;
import org.brlog.workaudit.tracking.EditTracker;
import org.eclipse.ui.IEditorInput;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IEditorReference;
import org.eclipse.ui.IPartListener2;
import org.eclipse.ui.IPropertyListener;
import org.eclipse.ui.ISaveablePart;
import org.eclipse.ui.IWindowListener;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchPart;
import org.eclipse.ui.IWorkbenchPartReference;
import org.eclipse.ui.IWorkbenchWindow;

/**
 * Window and part wiring (see docs/DESIGN.md 4.1). One shared {@link IPropertyListener} is added to every REALISED
 * editor reference; the editor part is never created (no getEditor(true)). Window listener per workbench, part listener
 * per window; views and other parts are ignored. Event driven: no polling, no timers, no SWT calls (the dirty
 * notification may arrive on any thread).
 */
final class EditorWatcher implements IWindowListener, IPartListener2, IPropertyListener {
    private final IWorkbench workbench;
    private final EditTracker tracker;
    private final IdentityResolver resolver;
    private final EditorRegistry<IEditorReference, IEditorPart> registry = new EditorRegistry<>();
    private final Set<IWorkbenchWindow> windows = Collections.newSetFromMap(new IdentityHashMap<>());
    private final AtomicLong dirtyNotifications = new AtomicLong();
    private final AtomicLong opened = new AtomicLong();
    private final AtomicLong closed = new AtomicLong();
    private final AtomicLong inputChanged = new AtomicLong();
    private boolean started;
    private volatile boolean stopped;

    EditorWatcher(IWorkbench workbench, EditTracker tracker, IdentityResolver resolver) {
        this.workbench = workbench;
        this.tracker = tracker;
        this.resolver = resolver;
    }

    /** Window listener first, then the windows that exist (idempotent attach), then their realised editors. */
    synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        workbench.addWindowListener(this);
        for (IWorkbenchWindow w : workbench.getWorkbenchWindows()) {
            attachWindow(w);
        }
    }

    synchronized void stop() {
        stopped = true;
        try {
            workbench.removeWindowListener(this);
        } catch (RuntimeException e) {
            // workbench already gone
        }
        for (IWorkbenchWindow w : new ArrayList<>(windows)) {
            detachWindow(w);
        }
        for (IEditorReference r : registry.clear()) {
            try {
                r.removePropertyListener(this);
            } catch (RuntimeException e) {
                // reference already disposed
            }
        }
    }

    int trackedEditors() {
        return registry.size();
    }

    int windowCount() {
        synchronized (this) {
            return windows.size();
        }
    }

    String stats() {
        return "editors tracked=" + registry.size() + " (rejected " + registry.rejected() + "), windows=" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                + windowCount() + ", PROP_DIRTY notifications=" + dirtyNotifications.get() + ", partOpened=" //$NON-NLS-1$ //$NON-NLS-2$
                + opened.get() + ", partClosed=" + closed.get() + ", partInputChanged=" + inputChanged.get(); //$NON-NLS-1$ //$NON-NLS-2$
    }

    // ---- windows

    private synchronized void attachWindow(IWorkbenchWindow w) {
        if (stopped || w == null || !windows.add(w)) {
            return;
        }
        try {
            w.getPartService().addPartListener(this);
            for (IWorkbenchPage page : w.getPages()) {
                for (IEditorReference ref : page.getEditorReferences()) {
                    attachRef(ref);
                }
            }
        } catch (RuntimeException e) {
            Activator.log("Window scan failed", e); //$NON-NLS-1$
        }
    }

    private synchronized void detachWindow(IWorkbenchWindow w) {
        if (!windows.remove(w)) {
            return;
        }
        try {
            w.getPartService().removePartListener(this);
        } catch (RuntimeException e) {
            // window already gone
        }
    }

    @Override
    public void windowOpened(IWorkbenchWindow window) {
        attachWindow(window);
    }

    @Override
    public void windowClosed(IWorkbenchWindow window) {
        detachWindow(window);
    }

    @Override
    public void windowActivated(IWorkbenchWindow window) {
        attachWindow(window); // idempotent: covers a window opened before the listener existed
    }

    @Override
    public void windowDeactivated(IWorkbenchWindow window) {
    }

    // ---- parts

    @Override
    public void partOpened(IWorkbenchPartReference ref) {
        opened.incrementAndGet();
        attachRef(ref);
    }

    @Override
    public void partClosed(IWorkbenchPartReference ref) {
        closed.incrementAndGet();
        if (ref instanceof IEditorReference er) {
            IEditorPart part = registry.detach(er);
            if (part != null) {
                tracker.detach(part);
            }
            try {
                er.removePropertyListener(this);
            } catch (RuntimeException e) {
                // reference already disposed
            }
        }
    }

    @Override
    public void partInputChanged(IWorkbenchPartReference ref) {
        // identity is read at save time; nothing to refresh
        inputChanged.incrementAndGet();
    }

    private void attachRef(IWorkbenchPartReference ref) {
        if (stopped || !(ref instanceof IEditorReference er)) {
            return;
        }
        try {
            IWorkbenchPart part = er.getPart(false); // never creates the part
            if (!(part instanceof IEditorPart ed)) {
                return; // not realised yet: partOpened follows when it is
            }
            if (registry.attach(er, ed)) {
                rememberIcon(er, ed);
                tracker.attach(ed, ed.isDirty()); // baseline: restored editors are clean, nothing is recorded
                er.addPropertyListener(this);
            }
        } catch (RuntimeException e) {
            Activator.log("Editor attach failed", e); //$NON-NLS-1$
        }
    }

    /** Copies the tab icon of this editor's type for the tree (UI thread; never creates anything). */
    private void rememberIcon(IEditorReference er, IEditorPart ed) {
        try {
            IEditorInput in = ed.getEditorInput();
            org.brlog.workaudit.model.EntityType t = SettingsStore.get().typeTable().resolve(er.getId(),
                    ed.getClass().getName(), in == null ? null : in.getClass().getName());
            org.eclipse.swt.widgets.Display d = workbench.getDisplay();
            if (t == null || t.isUnknown() || d == null) {
                return;
            }
            d.asyncExec(() -> {
                if (!stopped) {
                    TreeIcons.remember(t, ed.getTitleImage());
                }
            });
        } catch (RuntimeException e) {
            // optional
        }
    }

    // ---- dirty notification

    @Override
    public void propertyChanged(Object source, int propId) {
        if (propId != ISaveablePart.PROP_DIRTY || stopped) {
            return;
        }
        dirtyNotifications.incrementAndGet();
        if (!(source instanceof IEditorPart ed)) {
            return;
        }
        try {
            tracker.dirtyChanged(ed, ed.isDirty(), () -> identityOf(ed));
        } catch (RuntimeException e) {
            // a part that is being disposed: nothing to record
        }
    }

    private EditTracker.Identity identityOf(IEditorPart ed) {
        IEditorReference ref = registry.refOf(ed);
        String id = ref == null ? null : ref.getId();
        rememberIcon(ref, ed);
        String tooltip = ed.getTitleToolTip();
        IEditorInput input = ed.getEditorInput();
        String inputTip = input == null ? null : input.getToolTipText();
        String inputClass = input == null ? null : input.getClass().getName();
        return resolver.resolve(SettingsStore.get().typeTable(), id, ed.getClass().getName(), inputClass, tooltip,
                inputTip);
    }

    // ---- diagnostics (UI thread, user action)

    /** One entry per editor reference of all windows; reads only what does not create parts. */
    List<org.brlog.workaudit.metrics.EditorDiagnostics.EditorInfo> describeEditors() {
        List<org.brlog.workaudit.metrics.EditorDiagnostics.EditorInfo> l = new ArrayList<>();
        for (IWorkbenchWindow w : workbench.getWorkbenchWindows()) {
            for (IWorkbenchPage page : w.getPages()) {
                for (IEditorReference ref : page.getEditorReferences()) {
                    if (l.size() > org.brlog.workaudit.metrics.EditorDiagnostics.MAX_EDITORS) {
                        return l;
                    }
                    l.add(describe(ref));
                }
            }
        }
        return l;
    }

    private org.brlog.workaudit.metrics.EditorDiagnostics.EditorInfo describe(IEditorReference ref) {
        String id = null;
        String partClass = null;
        String inputClass = null;
        String tooltip = null;
        boolean dirty = false;
        boolean realized = false;
        try {
            id = ref.getId();
            tooltip = ref.getTitleToolTip();
            dirty = ref.isDirty();
            IWorkbenchPart part = ref.getPart(false);
            if (part instanceof IEditorPart ed) {
                realized = true;
                partClass = ed.getClass().getName();
                IEditorInput in = ed.getEditorInput();
                inputClass = in == null ? null : in.getClass().getName();
            }
        } catch (RuntimeException e) {
            // partial info is still useful
        }
        String type = SettingsStore.get().typeTable().resolve(id, partClass, inputClass).label();
        return new org.brlog.workaudit.metrics.EditorDiagnostics.EditorInfo(id, partClass, inputClass, tooltip, dirty,
                realized, type);
    }
}
