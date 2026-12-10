package org.brlog.workaudit.logic;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.brlog.workaudit.model.Node;

/** Label formatting of the view (pure). */
public final class TimeLabels {
    /** First entry of the day selector: follows the current day. */
    public static final String AUTO_TODAY = "Today (auto)";
    public static final String EMPTY_TEXT = "Nothing recorded for this day.";
    public static final String[] COLUMNS = { "Name", "Type", "First edit", "Last edit" };

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT);

    private TimeLabels() {
    }

    /** Time only when the viewed day is today, date and time otherwise; empty for "no edit". */
    public static String time(long epochMillis, ZoneId zone, boolean viewingToday) {
        if (epochMillis == Long.MAX_VALUE || epochMillis == Long.MIN_VALUE) {
            return "";
        }
        var t = Instant.ofEpochMilli(epochMillis).atZone(zone);
        return (viewingToday ? TIME : DATE_TIME).format(t);
    }

    /** Text of one column (0 name, 1 type, 2 first edit, 3 last edit) for a node. */
    public static String column(Node n, int column, ZoneId zone, boolean viewingToday) {
        switch (column) {
        case 0:
            return n.name();
        case 1:
            return n.kind() == Node.Kind.ENTITY ? n.type().label() : "";
        case 2:
            return time(n.firstEdit(), zone, viewingToday);
        case 3:
            return time(n.lastEdit(), zone, viewingToday);
        default:
            return "";
        }
    }

    public static String dayLabel(LocalDate d) {
        return d + " (" + d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + ")";
    }

    /** Combo entries: the auto entry, then the days as given (newest first). */
    public static List<String> dayChoices(List<LocalDate> days) {
        List<String> l = new ArrayList<>(days.size() + 1);
        l.add(AUTO_TODAY);
        for (LocalDate d : days) {
            l.add(dayLabel(d));
        }
        return l;
    }

    /** The day behind combo index {@code index}; index 0 (and out-of-range) is {@code today}. */
    public static LocalDate dayAt(int index, List<LocalDate> days, LocalDate today) {
        return index >= 1 && index <= days.size() ? days.get(index - 1) : today;
    }

    /** Suggested file name of an export. */
    public static String exportFileName(LocalDate from, LocalDate to) {
        return from.equals(to) ? "workaudit-" + from + ".csv" : "workaudit-" + from + "_to_" + to + ".csv";
    }
}
