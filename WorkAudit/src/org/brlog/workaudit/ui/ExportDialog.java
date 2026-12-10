package org.brlog.workaudit.ui;

import java.time.LocalDate;
import java.util.List;

import org.brlog.workaudit.logic.TimeLabels;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;

/** Small dialog: export the selected day or a range of recorded days, with the Excel BOM option. */
final class ExportDialog extends Dialog {
    private final List<LocalDate> days; // newest first
    private final LocalDate current;
    private final boolean bomDefault;
    private Button single;
    private Button range;
    private Combo fromCombo;
    private Combo toCombo;
    private Button bomButton;
    private LocalDate from;
    private LocalDate to;
    private boolean bom;

    ExportDialog(Shell parent, List<LocalDate> days, LocalDate current, boolean bomDefault) {
        super(parent);
        this.days = days;
        this.current = current;
        this.bomDefault = bomDefault;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText("Export CSV"); //$NON-NLS-1$
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite c = (Composite) super.createDialogArea(parent);
        Composite body = new Composite(c, SWT.NONE);
        body.setLayout(new GridLayout(2, false));
        body.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        single = new Button(body, SWT.RADIO);
        single.setText("&Selected day: " + current); //$NON-NLS-1$
        single.setSelection(true);
        single.setLayoutData(new GridData(SWT.LEFT, SWT.CENTER, false, false, 2, 1));
        range = new Button(body, SWT.RADIO);
        range.setText("Date &range"); //$NON-NLS-1$
        range.setLayoutData(new GridData(SWT.LEFT, SWT.CENTER, false, false, 2, 1));

        new Label(body, SWT.NONE).setText("&From:"); //$NON-NLS-1$
        fromCombo = newDayCombo(body);
        new Label(body, SWT.NONE).setText("&To:"); //$NON-NLS-1$
        toCombo = newDayCombo(body);
        int ci = Math.max(0, days.indexOf(current));
        fromCombo.select(days.size() - 1); // oldest
        toCombo.select(0); // newest
        if (days.size() > 0 && ci >= 0) {
            fromCombo.select(ci);
            toCombo.select(ci);
        }
        Runnable sync = () -> {
            fromCombo.setEnabled(range.getSelection());
            toCombo.setEnabled(range.getSelection());
        };
        single.addListener(SWT.Selection, e -> sync.run());
        range.addListener(SWT.Selection, e -> sync.run());
        sync.run();

        bomButton = new Button(body, SWT.CHECK);
        bomButton.setText("Excel-friendly UTF-8 &BOM"); //$NON-NLS-1$
        bomButton.setToolTipText("Adds a byte order mark so that Excel opens the file as UTF-8"); //$NON-NLS-1$
        bomButton.setSelection(bomDefault);
        bomButton.setLayoutData(new GridData(SWT.LEFT, SWT.CENTER, false, false, 2, 1));
        return c;
    }

    private Combo newDayCombo(Composite p) {
        Combo cb = new Combo(p, SWT.READ_ONLY | SWT.DROP_DOWN);
        for (LocalDate d : days) {
            cb.add(TimeLabels.dayLabel(d));
        }
        cb.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        return cb;
    }

    @Override
    protected void okPressed() {
        if (range.getSelection()) {
            LocalDate a = days.get(fromCombo.getSelectionIndex());
            LocalDate b = days.get(toCombo.getSelectionIndex());
            from = a.isAfter(b) ? b : a; // order of the two choices does not matter
            to = a.isAfter(b) ? a : b;
        } else {
            from = current;
            to = current;
        }
        bom = bomButton.getSelection();
        super.okPressed();
    }

    LocalDate from() {
        return from;
    }

    LocalDate to() {
        return to;
    }

    boolean bom() {
        return bom;
    }
}
