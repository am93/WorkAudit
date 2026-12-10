package org.brlog.workaudit.export;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.Node;
import org.brlog.workaudit.sort.NodeSort;
import org.brlog.workaudit.sort.SortOrder;

/**
 * CSV export, one row per entity, columns exactly {@link #HEADER}. RFC 4180: CRLF line ends, fields containing a comma,
 * quote, CR, LF (or leading / trailing blanks) are quoted with doubled quotes. UTF-8. Formula injection: a text cell
 * that starts with {@code = + - @}, TAB or CR gets a single quote prefix (OWASP CSV injection guidance), so a
 * spreadsheet shows it as text. Timestamps are local ISO-8601 in the zone the day was recorded in, without offset.
 */
public final class CsvExporter {
    public static final String HEADER = "date,server,package,entity,type,first_edit,last_edit";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");
    private static final String EOL = "\r\n";

    private CsvExporter() {
    }

    /** All given days (ascending by date). */
    public static String export(Collection<DayRecord> days, SortOrder order) {
        StringBuilder sb = new StringBuilder(256 + days.size() * 256);
        try {
            write(sb, days, order);
        } catch (IOException e) {
            throw new IllegalStateException(e); // StringBuilder does not throw
        }
        return sb.toString();
    }

    /** The days whose date is within {@code from}..{@code to} inclusive. */
    public static String exportRange(Collection<DayRecord> days, LocalDate from, LocalDate to, SortOrder order) {
        List<DayRecord> in = new ArrayList<>();
        for (DayRecord d : days) {
            if (!d.date().isBefore(from) && !d.date().isAfter(to)) {
                in.add(d);
            }
        }
        return export(in, order);
    }

    public static void write(Appendable out, Collection<DayRecord> days, SortOrder order) throws IOException {
        out.append(HEADER).append(EOL);
        List<DayRecord> sorted = new ArrayList<>(days);
        sorted.sort(Comparator.comparing(DayRecord::date));
        for (DayRecord day : sorted) {
            String date = day.date().toString();
            for (Node s : NodeSort.sorted(day.servers(), order)) {
                for (Node p : NodeSort.sorted(s.children(), order)) {
                    for (Node e : NodeSort.sorted(p.children(), order)) {
                        out.append(date).append(',');
                        out.append(field(s.name())).append(',');
                        out.append(field(p.name())).append(',');
                        out.append(field(e.name())).append(',');
                        out.append(field(e.type().label())).append(',');
                        out.append(time(e.firstEdit(), day)).append(',');
                        out.append(time(e.lastEdit(), day)).append(EOL);
                    }
                }
            }
        }
    }

    /** UTF-8 bytes of {@code csv}; {@code bom} adds the byte order mark that makes Excel detect UTF-8. */
    public static byte[] toBytes(String csv, boolean bom) {
        byte[] body = csv.getBytes(StandardCharsets.UTF_8);
        if (!bom) {
            return body;
        }
        byte[] r = new byte[body.length + 3];
        r[0] = (byte) 0xEF;
        r[1] = (byte) 0xBB;
        r[2] = (byte) 0xBF;
        System.arraycopy(body, 0, r, 3, body.length);
        return r;
    }

    private static String time(long epochMillis, DayRecord day) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), day.zone()).format(TS);
    }

    /** Injection protection first, then RFC 4180 quoting. */
    public static String field(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        char c = s.charAt(0);
        if (c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r') {
            s = "'" + s;
        }
        boolean quote = s.charAt(0) == ' ' || s.charAt(s.length() - 1) == ' ';
        for (int i = 0; !quote && i < s.length(); i++) {
            char k = s.charAt(i);
            quote = k == ',' || k == '"' || k == '\r' || k == '\n';
        }
        if (!quote) {
            return s;
        }
        return '"' + s.replace("\"", "\"\"") + '"';
    }
}
