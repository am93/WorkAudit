package org.brlog.workaudit.ui;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.handlers.HandlerUtil;

/** Opens the WorkAudit view (command {@code org.brlog.workaudit.showView}, reachable through Quick Access). */
public final class ShowViewHandler extends AbstractHandler {
    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        IWorkbenchWindow w = HandlerUtil.getActiveWorkbenchWindowChecked(event);
        IWorkbenchPage page = w.getActivePage();
        if (page != null) {
            try {
                page.showView(WorkAuditView.ID);
            } catch (PartInitException e) {
                throw new ExecutionException("Cannot open the WorkAudit view", e); //$NON-NLS-1$
            }
        }
        return null;
    }
}
