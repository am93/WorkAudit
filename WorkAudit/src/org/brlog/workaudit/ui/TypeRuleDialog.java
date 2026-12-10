package org.brlog.workaudit.ui;

import java.util.Locale;

import org.brlog.workaudit.logic.TypeRuleRow;
import org.brlog.workaudit.settings.TypeMappingTable;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/** Edit one type mapping rule; OK is enabled only while the input is valid. */
final class TypeRuleDialog extends Dialog {
    static final String[] TARGET_LABELS = { "Editor id", "Editor class", "Input class", "Any of them" }; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    static final TypeMappingTable.Target[] TARGETS = { TypeMappingTable.Target.ID, TypeMappingTable.Target.CLASS,
            TypeMappingTable.Target.INPUT, TypeMappingTable.Target.ANY };

    private final TypeRuleRow initial;
    private Combo target;
    private Combo match;
    private Text text;
    private Text label;
    private Label message;
    private TypeRuleRow result;

    TypeRuleDialog(Shell parent, TypeRuleRow initial) {
        super(parent);
        this.initial = initial;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(initial == null ? "Add type rule" : "Edit type rule"); //$NON-NLS-1$ //$NON-NLS-2$
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite c = (Composite) super.createDialogArea(parent);
        Composite body = new Composite(c, SWT.NONE);
        body.setLayout(new GridLayout(2, false));
        body.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        new Label(body, SWT.NONE).setText("&Look at:"); //$NON-NLS-1$
        target = new Combo(body, SWT.READ_ONLY | SWT.DROP_DOWN);
        target.setItems(TARGET_LABELS);
        new Label(body, SWT.NONE).setText("&Match:"); //$NON-NLS-1$
        match = new Combo(body, SWT.READ_ONLY | SWT.DROP_DOWN);
        for (TypeRuleRow.Match m : TypeRuleRow.Match.values()) {
            match.add(m.label());
        }
        new Label(body, SWT.NONE).setText("&Text:"); //$NON-NLS-1$
        text = new Text(body, SWT.BORDER | SWT.SINGLE);
        text.setTextLimit(TypeRuleRow.MAX_TEXT);
        text.setToolTipText("Plain text, case-insensitive; no wildcards"); //$NON-NLS-1$
        new Label(body, SWT.NONE).setText("T&ype:"); //$NON-NLS-1$
        label = new Text(body, SWT.BORDER | SWT.SINGLE);
        label.setTextLimit(org.brlog.workaudit.model.EntityType.MAX_LABEL);
        label.setToolTipText("Type label shown in the view, for example: flow service"); //$NON-NLS-1$
        for (Control ctl : new Control[] { target, match, text, label }) {
            ctl.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            if (ctl instanceof Text t) {
                ((GridData) t.getLayoutData()).widthHint = 320;
            }
        }
        message = new Label(body, SWT.WRAP);
        message.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));

        if (initial != null) {
            for (int i = 0; i < TARGETS.length; i++) {
                if (TARGETS[i] == initial.target()) {
                    target.select(i);
                }
            }
            match.select(initial.match().ordinal());
            text.setText(initial.text());
            label.setText(initial.label());
        } else {
            target.select(0);
            match.select(0);
        }
        text.addListener(SWT.Modify, e -> validate());
        label.addListener(SWT.Modify, e -> validate());
        return c;
    }

    @Override
    protected Control createContents(Composite parent) {
        Control c = super.createContents(parent);
        validate();
        return c;
    }

    private void validate() {
        String err = TypeRuleRow.validate(TARGETS[Math.max(0, target.getSelectionIndex())],
                TypeRuleRow.Match.values()[Math.max(0, match.getSelectionIndex())], text.getText(), label.getText());
        message.setText(err == null ? "" : err); //$NON-NLS-1$
        if (getButton(OK) != null) {
            getButton(OK).setEnabled(err == null);
        }
    }

    @Override
    protected void okPressed() {
        result = new TypeRuleRow(TARGETS[target.getSelectionIndex()],
                TypeRuleRow.Match.values()[match.getSelectionIndex()], text.getText().trim().toLowerCase(Locale.ROOT),
                label.getText().trim());
        super.okPressed();
    }

    TypeRuleRow result() {
        return result;
    }
}
