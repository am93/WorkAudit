package org.brlog.workaudit.ui;

import org.brlog.workaudit.tracking.EditTracker;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.commands.IExecutionListener;
import org.eclipse.core.commands.NotHandledException;

/**
 * Feeds the command stream to the tracker. {@code preExecute} is called for every command of the workbench: it is a
 * string switch and a push on a tiny list, no allocation beyond the list entry.
 */
final class CommandWatcher implements IExecutionListener {
    private final EditTracker tracker;

    CommandWatcher(EditTracker tracker) {
        this.tracker = tracker;
    }

    @Override
    public void preExecute(String commandId, ExecutionEvent event) {
        tracker.commandStarted(commandId);
    }

    @Override
    public void postExecuteSuccess(String commandId, Object returnValue) {
        tracker.commandEnded(commandId);
    }

    @Override
    public void postExecuteFailure(String commandId, ExecutionException exception) {
        tracker.commandEnded(commandId);
    }

    @Override
    public void notHandled(String commandId, NotHandledException exception) {
        tracker.commandEnded(commandId);
    }
}
