package org.brlog.workaudit.settings;

/** How strictly a dirty -> clean transition counts as a save. */
public enum DetectionMode {
    /** Confirmed saves (a save command was executing) and unexplained clean transitions; discards are excluded. */
    LENIENT,
    /** Only transitions during a save command count. */
    STRICT;

    public static DetectionMode parse(String s) {
        return s != null && STRICT.name().equalsIgnoreCase(s.trim()) ? STRICT : LENIENT;
    }
}
