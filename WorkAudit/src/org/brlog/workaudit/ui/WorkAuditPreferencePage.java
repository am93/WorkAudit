package org.brlog.workaudit.ui;

import java.util.ArrayList;
import java.util.List;

import org.brlog.workaudit.Activator;
import org.brlog.workaudit.logic.TypeRuleRow;
import org.brlog.workaudit.settings.DetectionMode;
import org.brlog.workaudit.settings.Retention;
import org.brlog.workaudit.settings.Settings;
import org.brlog.workaudit.settings.TypeMappingTable;
import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.jface.resource.ImageDescriptor;
import org.eclipse.jface.resource.ResourceLocator;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;

/** Preferences: retention, detection mode, CSV BOM and the type mapping table. */
public class WorkAuditPreferencePage extends PreferencePage implements IWorkbenchPreferencePage {
    private Text retention;
    private Button lenient;
    private Button strict;
    private Button bom;
    private TableViewer table;
    private Button addButton;
    private Button editButton;
    private Button removeButton;
    private final List<TypeRuleRow> rows = new ArrayList<>();
    private boolean defaultsRequested;
    private Image headerImage;

    @Override
    public void init(IWorkbench workbench) {
    }

    @Override
    protected Control createContents(Composite parent) {
        SettingsStore.ensureLoaded();
        Settings s = SettingsStore.get();
        Composite c = new Composite(parent, SWT.NONE);
        c.setLayout(new GridLayout(1, false));

        Label header = new Label(c, SWT.WRAP);
        header.setText("WorkAudit logs, per day, which Integration Server assets you saved in this IDE.\n" //$NON-NLS-1$
                + "Data stays on this computer."); //$NON-NLS-1$
        try {
            ImageDescriptor d = ResourceLocator.imageDescriptorFromBundle(Activator.PLUGIN_ID, "icons/workaudit.png") //$NON-NLS-1$
                    .orElse(null);
            if (d != null) {
                headerImage = d.createImage(false);
                if (headerImage != null) {
                    header.setImage(headerImage);
                }
            }
        } catch (RuntimeException e) {
            // decoration only
        }
        header.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

        Composite r = new Composite(c, SWT.NONE);
        r.setLayout(new GridLayout(2, false));
        r.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        Label rl = new Label(r, SWT.NONE);
        rl.setText("&Keep the log for (days, " + Retention.MIN_DAYS + ".." + Retention.MAX_DAYS + "):"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        retention = new Text(r, SWT.BORDER | SWT.SINGLE);
        retention.setTextLimit(3);
        retention.setText(Integer.toString(s.retentionDays()));
        retention.setToolTipText("Older days are deleted. Today counts as day 1."); //$NON-NLS-1$
        GridData rg = new GridData(SWT.LEFT, SWT.CENTER, false, false);
        rg.widthHint = 50;
        retention.setLayoutData(rg);
        retention.addListener(SWT.Modify, e -> validate());

        Group mode = new Group(c, SWT.NONE);
        mode.setText("Save detection"); //$NON-NLS-1$
        mode.setLayout(new GridLayout(1, false));
        mode.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        lenient = new Button(mode, SWT.RADIO);
        lenient.setText("&Lenient (default): count every dirty to clean change that is not a revert, undo or redo"); //$NON-NLS-1$
        strict = new Button(mode, SWT.RADIO);
        strict.setText("S&trict: count only while a Save, Save All or Save As command runs"); //$NON-NLS-1$
        lenient.setSelection(s.mode() == DetectionMode.LENIENT);
        strict.setSelection(s.mode() == DetectionMode.STRICT);

        bom = new Button(c, SWT.CHECK);
        bom.setText("Excel-friendly UTF-8 &BOM in exported CSV files"); //$NON-NLS-1$
        bom.setSelection(s.csvBom());

        Group types = new Group(c, SWT.NONE);
        types.setText("Type mapping (first matching rule wins; no match gives \"unknown\")"); //$NON-NLS-1$
        types.setLayout(new GridLayout(2, false));
        types.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        table = new TableViewer(types, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE | SWT.V_SCROLL | SWT.H_SCROLL);
        table.getTable().setHeaderVisible(true);
        table.getTable().setLinesVisible(true);
        GridData tg = new GridData(SWT.FILL, SWT.FILL, true, true);
        tg.heightHint = 180;
        table.getTable().setLayoutData(tg);
        addColumn("Look at", 110, r1 -> TypeRuleDialog.TARGET_LABELS[indexOf(r1.target())]); //$NON-NLS-1$
        addColumn("Match", 90, r1 -> r1.match().label()); //$NON-NLS-1$
        addColumn("Text", 260, TypeRuleRow::text); //$NON-NLS-1$
        addColumn("Type", 120, TypeRuleRow::label); //$NON-NLS-1$
        table.setContentProvider(ArrayContentProvider.getInstance());
        rows.addAll(TypeRuleRow.parseAll(s.typeMappingText()));
        table.setInput(rows);

        Composite buttons = new Composite(types, SWT.NONE);
        buttons.setLayout(new GridLayout(1, false));
        buttons.setLayoutData(new GridData(SWT.FILL, SWT.TOP, false, false));
        addButton = button(buttons, "&Add...", this::add); //$NON-NLS-1$
        editButton = button(buttons, "&Edit...", this::edit); //$NON-NLS-1$
        removeButton = button(buttons, "&Remove", this::remove); //$NON-NLS-1$
        button(buttons, "Reset to &defaults", this::reset); //$NON-NLS-1$
        table.addSelectionChangedListener(e -> updateButtons());
        table.addDoubleClickListener(e -> edit());
        updateButtons();

        Label note = new Label(c, SWT.WRAP);
        note.setText("Only the flow editor id is verified; the other defaults are guesses. Use \"Copy Diagnostics\" in the" //$NON-NLS-1$
                + " WorkAudit view to see real editor ids and classes."); //$NON-NLS-1$
        note.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        validate();
        return c;
    }

    private interface Text1 {
        String of(TypeRuleRow r);
    }

    private void addColumn(String title, int width, Text1 f) {
        TableViewerColumn col = new TableViewerColumn(table, SWT.NONE);
        col.getColumn().setText(title);
        col.getColumn().setWidth(width);
        col.setLabelProvider(new ColumnLabelProvider() {
            @Override
            public String getText(Object element) {
                return f.of((TypeRuleRow) element);
            }
        });
    }

    private static int indexOf(TypeMappingTable.Target t) {
        for (int i = 0; i < TypeRuleDialog.TARGETS.length; i++) {
            if (TypeRuleDialog.TARGETS[i] == t) {
                return i;
            }
        }
        return 3;
    }

    private Button button(Composite p, String text, Runnable r) {
        Button b = new Button(p, SWT.PUSH);
        b.setText(text);
        b.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));
        b.addListener(SWT.Selection, e -> r.run());
        return b;
    }

    private void updateButtons() {
        boolean sel = !table.getSelection().isEmpty();
        editButton.setEnabled(sel);
        removeButton.setEnabled(sel);
        addButton.setEnabled(rows.size() < TypeMappingTable.MAX_RULES);
    }

    private TypeRuleRow selected() {
        var sel = table.getStructuredSelection();
        return sel.isEmpty() ? null : (TypeRuleRow) sel.getFirstElement();
    }

    private void add() {
        TypeRuleDialog d = new TypeRuleDialog(getShell(), null);
        if (d.open() == org.eclipse.jface.window.Window.OK && rows.size() < TypeMappingTable.MAX_RULES) {
            rows.add(0, d.result()); // new rules go first: first match wins
            table.refresh();
            updateButtons();
        }
    }

    private void edit() {
        TypeRuleRow cur = selected();
        if (cur == null) {
            return;
        }
        TypeRuleDialog d = new TypeRuleDialog(getShell(), cur);
        if (d.open() == org.eclipse.jface.window.Window.OK) {
            rows.set(rows.indexOf(cur), d.result());
            table.refresh();
        }
    }

    private void remove() {
        TypeRuleRow cur = selected();
        if (cur != null) {
            rows.remove(cur);
            table.refresh();
            updateButtons();
        }
    }

    private void reset() {
        rows.clear();
        rows.addAll(TypeRuleRow.parseAll(TypeMappingTable.defaultsText()));
        defaultsRequested = true;
        table.refresh();
        updateButtons();
    }

    private void validate() {
        String err = Retention.validate(retention.getText());
        setErrorMessage(err);
        setValid(err == null);
    }

    @Override
    protected void performDefaults() {
        retention.setText(Integer.toString(Retention.DEFAULT_DAYS));
        lenient.setSelection(true);
        strict.setSelection(false);
        bom.setSelection(false);
        reset();
        super.performDefaults();
    }

    @Override
    public boolean performOk() {
        if (Retention.validate(retention.getText()) != null) {
            return false;
        }
        int days = Retention.parse(retention.getText());
        DetectionMode m = strict.getSelection() ? DetectionMode.STRICT : DetectionMode.LENIENT;
        String text = TypeRuleRow.toText(rows);
        // equal to the built-in defaults: store nothing, so that the defaults stay the defaults
        boolean isDefault = defaultsRequested
                && text.equals(TypeRuleRow.toText(TypeRuleRow.parseAll(TypeMappingTable.defaultsText())));
        SettingsStore.save(days, m, bom.getSelection(), isDefault ? null : text);
        return true;
    }

    @Override
    public void dispose() {
        if (headerImage != null) {
            headerImage.dispose();
            headerImage = null;
        }
        super.dispose();
    }
}
