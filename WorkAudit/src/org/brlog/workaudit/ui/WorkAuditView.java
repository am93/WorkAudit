package org.brlog.workaudit.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.brlog.workaudit.Activator;
import org.brlog.workaudit.export.CsvExporter;
import org.brlog.workaudit.logic.DayTreeModel;
import org.brlog.workaudit.logic.RefreshCoalescer;
import org.brlog.workaudit.logic.TimeLabels;
import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.Node;
import org.brlog.workaudit.sort.SortOrder;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.action.IAction;
import org.eclipse.jface.action.IMenuManager;
import org.eclipse.jface.action.IToolBarManager;
import org.eclipse.jface.action.MenuManager;
import org.eclipse.jface.action.Separator;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.ColumnViewerToolTipSupport;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.TreeViewer;
import org.eclipse.jface.viewers.TreeViewerColumn;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTException;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IPartListener2;
import org.eclipse.ui.ISharedImages;
import org.eclipse.ui.IWorkbenchPartReference;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.dialogs.PreferencesUtil;
import org.eclipse.ui.part.ViewPart;

/**
 * The WorkAudit view: day selector, tree server -> package -> entity with first and last edit. Data is loaded in a job
 * (the store is never read on the UI thread); refreshes are coalesced and only happen while the view is visible.
 */
public class WorkAuditView extends ViewPart implements IPartListener2 {
    public static final String ID = "org.brlog.workaudit.view"; //$NON-NLS-1$
    static final String PREFERENCE_PAGE_ID = "org.brlog.workaudit.ui.preferences"; //$NON-NLS-1$
    private static final int EXPAND_ALL_LIMIT = 500;
    private static final int MAX_EXPORT_ENTITIES = 250_000;

    private Composite root;
    private Combo dayCombo;
    private Label emptyLabel;
    private TreeViewer viewer;
    private DayTreeModel model;
    private SortOrder order = SortOrder.DEFAULT;
    private final List<Action> sortActions = new ArrayList<>();
    private RefreshCoalescer coalescer;
    private final AtomicInteger generation = new AtomicInteger();
    private volatile boolean disposed;
    private volatile boolean daysStale = true;
    private volatile boolean auto = true;
    private volatile LocalDate explicitDay;
    private volatile LocalDate shownDay;
    private volatile List<LocalDate> knownDays = Collections.emptyList();
    private LocalDate lastExpandedFor;
    private final java.util.function.Consumer<LocalDate> changeListener = this::onDayChanged;
    private final Runnable settingsListener = this::onSettingsChanged;
    private Tracking tracking;

    @Override
    public void createPartControl(Composite parent) {
        tracking = Tracking.install(getSite().getWorkbenchWindow().getWorkbench());
        SettingsStore.ensureLoaded();
        order = SettingsStore.get().sortOrder();

        root = new Composite(parent, SWT.NONE);
        root.setLayout(new GridLayout(1, false));

        Composite bar = new Composite(root, SWT.NONE);
        GridLayout bl = new GridLayout(2, false);
        bl.marginWidth = 0;
        bl.marginHeight = 0;
        bar.setLayout(bl);
        bar.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        Label dayLabel = new Label(bar, SWT.NONE);
        dayLabel.setText("&Day:"); //$NON-NLS-1$
        dayCombo = new Combo(bar, SWT.READ_ONLY | SWT.DROP_DOWN);
        dayCombo.setToolTipText("Day to show (Today follows the calendar)"); //$NON-NLS-1$
        dayCombo.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        dayCombo.setItems(TimeLabels.AUTO_TODAY);
        dayCombo.select(0);
        dayCombo.addListener(SWT.Selection, e -> onDaySelected());

        emptyLabel = new Label(root, SWT.WRAP);
        emptyLabel.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

        viewer = new TreeViewer(root, SWT.MULTI | SWT.FULL_SELECTION | SWT.H_SCROLL | SWT.V_SCROLL);
        viewer.getTree().setHeaderVisible(true);
        viewer.getTree().setLinesVisible(false);
        viewer.getTree().setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        viewer.getTree().getAccessible().addAccessibleListener(new org.eclipse.swt.accessibility.AccessibleAdapter() {
            @Override
            public void getName(org.eclipse.swt.accessibility.AccessibleEvent e) {
                e.result = "WorkAudit saved assets"; //$NON-NLS-1$
            }
        });
        viewer.setUseHashlookup(true);
        viewer.setContentProvider(new Content());
        ColumnViewerToolTipSupport.enableFor(viewer);
        MenuManager ctx = new MenuManager();
        ctx.setRemoveAllWhenShown(true);
        ctx.addMenuListener(m -> {
            List<String> names = selectedPackageNames();
            if (!names.isEmpty()) {
                m.add(new Action(names.size() == 1 ? "Copy Package Name" : "Copy Package Names") { //$NON-NLS-1$ //$NON-NLS-2$
                    @Override
                    public void run() {
                        copyText(String.join("\n", names), "Package name copied to the clipboard."); //$NON-NLS-1$ //$NON-NLS-2$
                    }
                });
            }
        });
        viewer.getTree().setMenu(ctx.createContextMenu(viewer.getTree()));
        int[] widths = { 280, 110, 150, 150 };
        for (int i = 0; i < TimeLabels.COLUMNS.length; i++) {
            TreeViewerColumn c = new TreeViewerColumn(viewer, SWT.NONE);
            c.getColumn().setText(TimeLabels.COLUMNS[i]);
            c.getColumn().setWidth(widths[i]);
            c.getColumn().setResizable(true);
            c.setLabelProvider(new Labels(i));
        }

        coalescer = new RefreshCoalescer(500, () -> System.nanoTime() / 1_000_000L, this::schedule, this::refreshNow);
        makeActions();
        getSite().getPage().addPartListener(this);
        SettingsStore.addListener(settingsListener);
        if (tracking != null) {
            tracking.addChangeListener(changeListener);
        } else {
            showEmpty("Recording is not active (see the Error Log). Nothing can be shown."); //$NON-NLS-1$
        }
        coalescer.setVisible(getSite().getPage().isPartVisible(this));
        coalescer.changed();
    }

    // ---- content and labels

    private final class Content implements ITreeContentProvider {
        @Override
        public Object[] getElements(Object input) {
            return input instanceof DayTreeModel m ? m.roots() : new Object[0];
        }

        @Override
        public Object[] getChildren(Object parent) {
            return parent instanceof Node n && model != null ? model.children(n) : new Object[0];
        }

        @Override
        public Object getParent(Object element) {
            return null;
        }

        @Override
        public boolean hasChildren(Object element) {
            return element instanceof Node n && model != null && model.hasChildren(n);
        }

        @Override
        public void inputChanged(Viewer v, Object oldInput, Object newInput) {
        }
    }

    private final class Labels extends ColumnLabelProvider {
        private final int column;

        Labels(int column) {
            this.column = column;
        }

        @Override
        public String getText(Object element) {
            DayTreeModel m = model;
            return element instanceof Node n && m != null
                    ? TimeLabels.column(n, column, m.zone(), m.viewingToday()) : ""; //$NON-NLS-1$
        }

        @Override
        public Image getImage(Object element) {
            if (column != 0 || !(element instanceof Node n)) {
                return null;
            }
            return TreeIcons.of(n);
        }

        @Override
        public String getToolTipText(Object element) {
            DayTreeModel m = model;
            if (!(element instanceof Node n) || m == null) {
                return null;
            }
            StringBuilder sb = new StringBuilder(n.name());
            if (n.kind() == Node.Kind.ENTITY) {
                sb.append("\nType: ").append(n.type().label()); //$NON-NLS-1$
            }
            sb.append("\nFirst edit: ").append(TimeLabels.time(n.firstEdit(), m.zone(), false)); //$NON-NLS-1$
            sb.append("\nLast edit: ").append(TimeLabels.time(n.lastEdit(), m.zone(), false)); //$NON-NLS-1$
            return sb.toString();
        }
    }

    // ---- actions

    private void makeActions() {
        IMenuManager menu = getViewSite().getActionBars().getMenuManager();
        IToolBarManager tb = getViewSite().getActionBars().getToolBarManager();

        Action expand = new Action("Expand All") { //$NON-NLS-1$
            @Override
            public void run() {
                viewer.expandAll();
            }
        };
        expand.setToolTipText("Expand all servers and packages"); //$NON-NLS-1$
        Action collapse = new Action("Collapse All") { //$NON-NLS-1$
            @Override
            public void run() {
                viewer.collapseAll();
            }
        };
        collapse.setToolTipText("Collapse all"); //$NON-NLS-1$
        collapse.setImageDescriptor(PlatformUI.getWorkbench().getSharedImages()
                .getImageDescriptor(ISharedImages.IMG_ELCL_COLLAPSEALL));
        Action export = new Action("Export CSV...") { //$NON-NLS-1$
            @Override
            public void run() {
                exportCsv();
            }
        };
        export.setToolTipText("Export the selected day or a range of days as CSV"); //$NON-NLS-1$
        Action clearDay = new Action("Clear Day...") { //$NON-NLS-1$
            @Override
            public void run() {
                clear(false);
            }
        };
        clearDay.setToolTipText("Delete the log of the shown day"); //$NON-NLS-1$
        Action clearAll = new Action("Clear All...") { //$NON-NLS-1$
            @Override
            public void run() {
                clear(true);
            }
        };
        clearAll.setToolTipText("Delete the log of every day"); //$NON-NLS-1$
        Action diag = new Action("Copy Diagnostics") { //$NON-NLS-1$
            @Override
            public void run() {
                copyDiagnostics(false);
            }
        };
        diag.setToolTipText("Copy counters and open editors (ids, classes, tooltips) to the clipboard"); //$NON-NLS-1$
        Action diagRedacted = new Action("Copy Diagnostics (hosts redacted)") { //$NON-NLS-1$
            @Override
            public void run() {
                copyDiagnostics(true);
            }
        };
        Action prefs = new Action("Preferences...") { //$NON-NLS-1$
            @Override
            public void run() {
                Shell s = getSite().getShell();
                PreferencesUtil.createPreferenceDialogOn(s, PREFERENCE_PAGE_ID, null, null).open();
            }
        };
        Action refresh = new Action("Refresh") { //$NON-NLS-1$
            @Override
            public void run() {
                daysStale = true;
                load();
            }
        };

        MenuManager sort = new MenuManager("Sort"); //$NON-NLS-1$
        for (SortOrder o : SortOrder.values()) {
            Action a = new Action(o.label(), IAction.AS_RADIO_BUTTON) {
                @Override
                public void run() {
                    if (isChecked()) {
                        setOrder(o);
                    }
                }
            };
            a.setChecked(o == order);
            sortActions.add(a);
            sort.add(a);
        }

        tb.add(export);
        tb.add(expand);
        tb.add(collapse);
        menu.add(sort);
        menu.add(new Separator());
        menu.add(refresh);
        menu.add(expand);
        menu.add(collapse);
        menu.add(new Separator());
        menu.add(export);
        menu.add(clearDay);
        menu.add(clearAll);
        menu.add(new Separator());
        menu.add(diag);
        menu.add(diagRedacted);
        menu.add(new Separator());
        menu.add(prefs);
    }

    private void setOrder(SortOrder o) {
        if (o == order) {
            return;
        }
        order = o;
        SettingsStore.saveSortOrder(o);
        applyOrder();
    }

    /** Sort order changed (menu or preferences): re-sort the current snapshot, keep the expansion. */
    private void applyOrder() {
        for (int i = 0; i < sortActions.size(); i++) {
            sortActions.get(i).setChecked(SortOrder.values()[i] == order);
        }
        DayTreeModel m = model;
        if (m != null && !viewer.getControl().isDisposed()) {
            m.setOrder(order);
            List<String> open = expandedPaths(m);
            viewer.getTree().setRedraw(false);
            try {
                viewer.refresh();
                reexpand(m, open);
            } finally {
                viewer.getTree().setRedraw(true);
            }
        }
    }

    private void onSettingsChanged() {
        // may run on any thread
        Display d = displayOrNull();
        if (d != null) {
            d.asyncExec(() -> {
                if (!disposed && !viewer.getControl().isDisposed()) {
                    SortOrder o = SettingsStore.get().sortOrder();
                    if (o != order) {
                        order = o;
                        applyOrder();
                    }
                }
            });
        }
    }

    // ---- day selection and loading

    private void onDaySelected() {
        int i = dayCombo.getSelectionIndex();
        auto = i <= 0;
        explicitDay = auto ? null : TimeLabels.dayAt(i, knownDays, LocalDate.now());
        lastExpandedFor = null;
        load();
    }

    /** Recorder callback: any thread, outside the UI. Only flags and posts. */
    private void onDayChanged(LocalDate day) {
        if (disposed) {
            return;
        }
        if (!knownDays.contains(day)) {
            daysStale = true;
        }
        LocalDate shown = shownDay;
        boolean relevant = shown == null || day.equals(shown) || daysStale || (auto && tracking != null
                && day.equals(LocalDate.now(tracking.clock())));
        if (relevant) {
            coalescer.changed();
        }
    }

    private Display displayOrNull() {
        try {
            Composite r = root;
            if (r != null && !r.isDisposed()) {
                return r.getDisplay();
            }
        } catch (SWTException e) {
            // disposed
        }
        return null;
    }

    /** Scheduler of the coalescer: one asyncExec that arms a one-shot timer (not polling). */
    private void schedule(long delayMillis, Runnable r) {
        Display d = displayOrNull();
        if (d == null) {
            return;
        }
        try {
            d.asyncExec(() -> {
                if (disposed) {
                    return;
                }
                if (delayMillis <= 0) {
                    r.run();
                } else {
                    d.timerExec((int) delayMillis, r);
                }
            });
        } catch (SWTException e) {
            // display disposed
        }
    }

    /** UI thread, from the coalescer. */
    private void refreshNow() {
        if (!disposed && !viewer.getControl().isDisposed()) {
            load();
        }
    }

    private void load() {
        final int gen = generation.incrementAndGet();
        final Tracking t = tracking;
        if (t == null) {
            return;
        }
        final LocalDate today = LocalDate.now(t.clock());
        final LocalDate day = auto || explicitDay == null ? today : explicitDay;
        final boolean wantDays = daysStale;
        daysStale = false;
        Job job = new Job("WorkAudit: read day") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                DayRecord rec = null;
                List<LocalDate> list = null;
                try {
                    rec = t.coordinator().read(day);
                    if (wantDays) {
                        list = t.coordinator().days();
                    }
                } catch (RuntimeException e) {
                    Activator.log("Reading a day failed", e); //$NON-NLS-1$
                }
                final DayRecord fr = rec;
                final List<LocalDate> fl = list;
                Display d = displayOrNull();
                if (d != null) {
                    try {
                        d.asyncExec(() -> apply(gen, day, today, fr, fl));
                    } catch (SWTException e) {
                        // display disposed
                    }
                }
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.setPriority(Job.SHORT);
        job.schedule();
    }

    /** UI thread. */
    private void apply(int gen, LocalDate day, LocalDate today, DayRecord rec, List<LocalDate> list) {
        if (disposed || gen != generation.get() || viewer.getControl().isDisposed()) {
            return;
        }
        if (list != null) {
            knownDays = list;
            fillCombo(list, day);
        }
        shownDay = day;
        DayRecord shown = rec == null ? new DayRecord(day, tracking.clock().getZone()) : rec;
        DayTreeModel old = model;
        List<String> open = old != null && day.equals(lastExpandedFor) ? expandedPaths(old) : null;
        DayTreeModel m = new DayTreeModel(shown, day.equals(today), order);
        model = m;
        viewer.getTree().setRedraw(false);
        try {
            viewer.setInput(m);
            if (open != null) {
                reexpand(m, open);
            } else if (shown.entityCount() <= EXPAND_ALL_LIMIT) {
                viewer.expandAll();
            } else {
                viewer.expandToLevel(1);
            }
        } finally {
            viewer.getTree().setRedraw(true);
        }
        lastExpandedFor = day;
        showEmpty(m.isEmpty() ? TimeLabels.EMPTY_TEXT : null);
        setContentDescription(TimeLabels.dayLabel(day) + " - " + shown.entityCount() + " saved"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    private void fillCombo(List<LocalDate> list, LocalDate day) {
        List<String> items = TimeLabels.dayChoices(list);
        dayCombo.setItems(items.toArray(new String[0]));
        int sel = 0;
        if (!auto && explicitDay != null) {
            int idx = list.indexOf(explicitDay);
            if (idx >= 0) {
                sel = idx + 1;
            } else {
                auto = true; // the chosen day no longer exists (cleared, pruned): back to today
                explicitDay = null;
            }
        }
        dayCombo.select(sel);
    }

    private void showEmpty(String text) {
        GridData gd = (GridData) emptyLabel.getLayoutData();
        boolean show = text != null;
        gd.exclude = !show;
        emptyLabel.setVisible(show);
        emptyLabel.setText(show ? text : ""); //$NON-NLS-1$
        root.layout(true, false);
    }

    private List<String> expandedPaths(DayTreeModel m) {
        List<String> l = new ArrayList<>();
        for (Object o : viewer.getExpandedElements()) {
            if (o instanceof Node n) {
                l.add(m.pathOf(n));
            }
        }
        l.sort((a, b) -> Integer.compare(a.length(), b.length()));
        return l;
    }

    private void reexpand(DayTreeModel m, List<String> paths) {
        // shallow first: expanding a node creates its children, so deeper nodes can then be found
        List<String> byDepth = new ArrayList<>(paths);
        byDepth.sort((a, b) -> Long.compare(a.chars().filter(c -> c == DayTreeModel.SEP).count(),
                b.chars().filter(c -> c == DayTreeModel.SEP).count()));
        for (String p : byDepth) {
            Node n = m.find(p);
            if (n != null) {
                viewer.setExpandedState(n, true);
            }
        }
    }

    // ---- visibility (IPartListener2 of the page, filtered to this view)

    private boolean isMe(IWorkbenchPartReference ref) {
        return ref != null && ref.getPart(false) == this;
    }

    @Override
    public void partVisible(IWorkbenchPartReference ref) {
        if (isMe(ref) && coalescer != null) {
            coalescer.setVisible(true);
            maybeFollowToday();
        }
    }

    @Override
    public void partHidden(IWorkbenchPartReference ref) {
        if (isMe(ref) && coalescer != null) {
            coalescer.setVisible(false);
        }
    }

    @Override
    public void partActivated(IWorkbenchPartReference ref) {
        if (isMe(ref) && coalescer != null) {
            coalescer.setVisible(true);
            maybeFollowToday();
        }
    }

    /** Day rollover without a timer: "Today (auto)" is recomputed when the user comes back to the view. */
    private void maybeFollowToday() {
        if (auto && tracking != null && !LocalDate.now(tracking.clock()).equals(shownDay)) {
            daysStale = true;
            coalescer.changed();
        }
    }

    @Override
    public void setFocus() {
        if (viewer != null && !viewer.getControl().isDisposed()) {
            viewer.getControl().setFocus();
            coalescer.setVisible(true);
            maybeFollowToday();
        }
    }

    // ---- export, clear, diagnostics

    private void exportCsv() {
        Tracking t = tracking;
        if (t == null) {
            return;
        }
        List<LocalDate> days = knownDays;
        if (days.isEmpty()) {
            MessageDialog.openInformation(getSite().getShell(), "WorkAudit", "Nothing is recorded yet."); //$NON-NLS-1$ //$NON-NLS-2$
            return;
        }
        LocalDate current = shownDay != null ? shownDay : days.get(0);
        ExportDialog dlg = new ExportDialog(getSite().getShell(), days, current, SettingsStore.get().csvBom());
        if (dlg.open() != org.eclipse.jface.window.Window.OK) {
            return;
        }
        final LocalDate from = dlg.from();
        final LocalDate to = dlg.to();
        final boolean bom = dlg.bom();
        FileDialog fd = new FileDialog(getSite().getShell(), SWT.SAVE);
        fd.setText("Export WorkAudit CSV"); //$NON-NLS-1$
        fd.setFilterExtensions(new String[] { "*.csv", "*.*" }); //$NON-NLS-1$ //$NON-NLS-2$
        fd.setFilterNames(new String[] { "CSV files (*.csv)", "All files" }); //$NON-NLS-1$ //$NON-NLS-2$
        fd.setFileName(TimeLabels.exportFileName(from, to));
        fd.setOverwrite(true);
        String file = fd.open();
        if (file == null) {
            return;
        }
        final Path target = Paths.get(file);
        final SortOrder so = order;
        final List<LocalDate> inRange = new ArrayList<>();
        for (LocalDate d : days) {
            if (!d.isBefore(from) && !d.isAfter(to)) {
                inRange.add(d);
            }
        }
        Collections.sort(inRange);
        Job job = new Job("WorkAudit: export CSV") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                String result;
                try {
                    List<DayRecord> recs = new ArrayList<>();
                    long entities = 0;
                    for (LocalDate d : inRange) {
                        DayRecord r = t.coordinator().read(d);
                        if (r != null) {
                            entities += r.entityCount();
                            if (entities > MAX_EXPORT_ENTITIES) {
                                throw new IOException("Too many entities for one file; choose a shorter range."); //$NON-NLS-1$
                            }
                            recs.add(r);
                        }
                    }
                    byte[] bytes = CsvExporter.toBytes(CsvExporter.export(recs, so), bom);
                    Files.write(target, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                            StandardOpenOption.WRITE);
                    result = "Exported " + entities + " rows from " + recs.size() + " day(s)."; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
                    postResult(result, false);
                } catch (IOException | RuntimeException e) {
                    String msg = e instanceof IOException && e.getMessage() != null && e.getMessage().startsWith("Too many") //$NON-NLS-1$
                            ? e.getMessage() : "The file could not be written (" + e.getClass().getSimpleName() + ")."; //$NON-NLS-1$ //$NON-NLS-2$
                    postResult(msg, true);
                }
                return Status.OK_STATUS;
            }
        };
        job.setUser(false);
        job.setPriority(Job.LONG);
        job.schedule();
    }

    private void postResult(String text, boolean error) {
        Display d = displayOrNull();
        if (d == null) {
            return;
        }
        try {
            d.asyncExec(() -> {
                if (disposed) {
                    return;
                }
                if (error) {
                    MessageDialog.openError(getSite().getShell(), "WorkAudit", text); //$NON-NLS-1$
                } else {
                    getViewSite().getActionBars().getStatusLineManager().setMessage(text);
                }
            });
        } catch (SWTException e) {
            // display disposed
        }
    }

    private void clear(boolean all) {
        Tracking t = tracking;
        LocalDate day = shownDay;
        if (t == null || (!all && day == null)) {
            return;
        }
        String q = all ? "Delete the WorkAudit log of ALL days? This cannot be undone." //$NON-NLS-1$
                : "Delete the WorkAudit log of " + day + "? This cannot be undone."; //$NON-NLS-1$ //$NON-NLS-2$
        if (!MessageDialog.openConfirm(getSite().getShell(), all ? "Clear all days" : "Clear day", q)) { //$NON-NLS-1$ //$NON-NLS-2$
            return;
        }
        Job job = new Job("WorkAudit: clear") { //$NON-NLS-1$
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    if (all) {
                        t.coordinator().clearAll();
                    } else {
                        t.coordinator().clearDay(day);
                    }
                } catch (RuntimeException e) {
                    Activator.log("Clear failed", e); //$NON-NLS-1$
                }
                daysStale = true;
                coalescer.changed();
                return Status.OK_STATUS;
            }
        };
        job.setSystem(true);
        job.schedule();
    }

    /** Names of the selected package rows, in selection order. */
    private List<String> selectedPackageNames() {
        List<String> names = new ArrayList<>();
        for (Object o : viewer.getStructuredSelection().toList()) {
            if (o instanceof Node n && n.kind() == Node.Kind.PACKAGE) {
                names.add(n.name());
            }
        }
        return names;
    }

    private void copyText(String text, String message) {
        Clipboard cb = new Clipboard(getSite().getShell().getDisplay());
        try {
            cb.setContents(new Object[] { text }, new Transfer[] { TextTransfer.getInstance() });
        } finally {
            cb.dispose();
        }
        getViewSite().getActionBars().getStatusLineManager().setMessage(message);
    }

    private void copyDiagnostics(boolean redact) {
        Tracking t = tracking;
        String text = t == null
                ? "WorkAudit diagnostics\ntracking installed: NO (see the Error Log)\n" + Activator.metrics().diagnostics() //$NON-NLS-1$
                : t.diagnosticsText(redact);
        Clipboard cb = new Clipboard(getSite().getShell().getDisplay());
        try {
            cb.setContents(new Object[] { text }, new Transfer[] { TextTransfer.getInstance() });
        } finally {
            cb.dispose();
        }
        getViewSite().getActionBars().getStatusLineManager().setMessage("Diagnostics copied to the clipboard."); //$NON-NLS-1$
    }

    @Override
    public void dispose() {
        disposed = true;
        if (coalescer != null) {
            coalescer.dispose();
        }
        generation.incrementAndGet();
        SettingsStore.removeListener(settingsListener);
        if (tracking != null) {
            tracking.removeChangeListener(changeListener);
        }
        try {
            getSite().getPage().removePartListener(this);
        } catch (RuntimeException e) {
            // page already disposed
        }
        super.dispose();
    }
}
