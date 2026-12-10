package org.brlog.workaudit.model;

/** Outcome of classifying one dirty-state notification of an editor. */
public enum SaveVerdict {
    /** dirty -> clean while a save command (save, save all, save as) was executing: certainly a save. */
    SAVED_CONFIRMED(true),
    /** dirty -> clean with no revert/undo in flight: assumed to be a save (close prompt, other save paths). */
    SAVED_HEURISTIC(true),
    /** clean -> dirty. */
    NOW_DIRTY(false),
    /** the state did not change (a repeated notification, e.g. from a multi-page editor). */
    NO_CHANGE(false),
    /** dirty -> clean while revert, undo or redo was executing: not a save. */
    IGNORED_DISCARD(false),
    /** dirty -> clean shortly after becoming dirty (initialisation flicker): not a save. */
    IGNORED_FLICKER(false),
    /** clean notification for an editor never seen dirty / not attached. */
    IGNORED_UNTRACKED(false),
    /** the workbench is shutting down. */
    IGNORED_SHUTDOWN(false);

    private final boolean save;

    SaveVerdict(boolean save) {
        this.save = save;
    }

    public boolean isSave() {
        return save;
    }
}
