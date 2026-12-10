package org.brlog.workaudit.store;

/** Receives problems of the store (the plug-in log in production). Must never log entity or server names. */
@FunctionalInterface
public interface StoreLog {
    StoreLog NONE = (message, cause) -> {
    };

    void log(String message, Throwable cause);
}
