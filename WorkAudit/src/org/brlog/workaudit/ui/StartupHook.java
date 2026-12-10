package org.brlog.workaudit.ui;

import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IStartup;
import org.eclipse.ui.PlatformUI;

/**
 * Early startup: recording must work without the view being opened. Runs on a worker thread; does nothing itself but
 * hand over to the UI thread, where {@link Tracking#install} attaches listeners (cheap: registrations and a scan of
 * the realised editors, no file I/O).
 */
public final class StartupHook implements IStartup {
    @Override
    public void earlyStartup() {
        if (!PlatformUI.isWorkbenchRunning()) {
            return;
        }
        Display d = PlatformUI.getWorkbench().getDisplay();
        if (d != null && !d.isDisposed()) {
            d.asyncExec(() -> Tracking.install(PlatformUI.getWorkbench()));
        }
    }
}
