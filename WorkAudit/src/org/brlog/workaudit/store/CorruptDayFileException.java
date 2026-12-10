package org.brlog.workaudit.store;

/** A day file does not follow the format or violates a limit. The message never contains file content. */
public final class CorruptDayFileException extends Exception {
    private static final long serialVersionUID = 1L;

    public CorruptDayFileException(String message) {
        super(message);
    }
}
