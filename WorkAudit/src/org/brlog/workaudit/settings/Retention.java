package org.brlog.workaudit.settings;

import java.time.LocalDate;

/** Retention setting: keep the last N calendar days (today included). */
public final class Retention {
    public static final int MIN_DAYS = 1;
    public static final int MAX_DAYS = 366;
    public static final int DEFAULT_DAYS = 30;

    private Retention() {
    }

    public static boolean isValid(int days) {
        return days >= MIN_DAYS && days <= MAX_DAYS;
    }

    /** @return {@code days} limited to the valid range */
    public static int clamp(int days) {
        return days < MIN_DAYS ? MIN_DAYS : Math.min(days, MAX_DAYS);
    }

    /** Lenient parse for stored preferences: null, blank, garbage or out-of-range text gives the default / clamp. */
    public static int parse(String text) {
        if (text == null) {
            return DEFAULT_DAYS;
        }
        String t = text.trim();
        if (t.isEmpty() || t.length() > 6) {
            return DEFAULT_DAYS;
        }
        try {
            return clamp(Integer.parseInt(t));
        } catch (NumberFormatException e) {
            return DEFAULT_DAYS;
        }
    }

    /** @return null when {@code text} is acceptable in the preference page, otherwise a message */
    public static String validate(String text) {
        String msg = "Enter a whole number from " + MIN_DAYS + " to " + MAX_DAYS;
        if (text == null) {
            return msg;
        }
        String t = text.trim();
        if (t.isEmpty() || t.length() > 3) {
            return msg;
        }
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) < '0' || t.charAt(i) > '9') {
                return msg;
            }
        }
        return isValid(Integer.parseInt(t)) ? null : msg;
    }

    /** @return the oldest date that is kept when today is {@code today}: today minus (days - 1) */
    public static LocalDate oldestKept(LocalDate today, int days) {
        return today.minusDays(clamp(days) - 1L);
    }
}
