package org.brlog.workaudit.store;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;

import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.EntityRef;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.model.Node;

/**
 * Version 1 of the day file: UTF-8 text, LF line ends, tab separated, hand written (no libraries).
 *
 * <pre>
 * WORKAUDIT-DAY TAB 1
 * DATE TAB yyyy-MM-dd
 * ZONE TAB zone-id
 * S TAB server                         (a server; its packages follow)
 * P TAB package                        (a package of the last S; its entities follow)
 * E TAB entity TAB type TAB first TAB last      (epoch millis)
 * END TAB entityCount
 * </pre>
 *
 * Names are percent-encoded for {@code %}, TAB and control characters. Server and package times are not stored: they
 * are derived (min first, max last), so the file cannot contradict itself. Decoding is strict: wrong header, unknown
 * line, duplicate, count mismatch (truncation), bad number, first > last, date different from the expected one, or any
 * exceeded limit throw {@link CorruptDayFileException}.
 */
public final class DayFileCodec {
    public static final String MAGIC = "WORKAUDIT-DAY";
    public static final int VERSION = 1;
    /** Largest accepted day file. */
    public static final int MAX_FILE_BYTES = 8 * 1024 * 1024;
    public static final int MAX_LINE_CHARS = 4096;
    /** Timestamps outside 1970..3000 are rejected. */
    public static final long MAX_MILLIS = 32_503_680_000_000L;

    private DayFileCodec() {
    }

    public static byte[] encode(DayRecord day) {
        StringBuilder sb = new StringBuilder(256 + day.entityCount() * 96);
        sb.append(MAGIC).append('\t').append(VERSION).append('\n');
        sb.append("DATE\t").append(day.date()).append('\n');
        sb.append("ZONE\t").append(day.zone().getId()).append('\n');
        for (Node s : day.servers()) {
            sb.append("S\t");
            escape(s.name(), sb);
            sb.append('\n');
            for (Node p : s.children()) {
                sb.append("P\t");
                escape(p.name(), sb);
                sb.append('\n');
                for (Node e : p.children()) {
                    sb.append("E\t");
                    escape(e.name(), sb);
                    sb.append('\t').append(e.type().label()).append('\t').append(e.firstEdit()).append('\t')
                            .append(e.lastEdit()).append('\n');
                }
            }
        }
        sb.append("END\t").append(day.entityCount()).append('\n');
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** @param expected the date from the file name; the header must agree */
    public static DayRecord decode(byte[] bytes, LocalDate expected) throws CorruptDayFileException {
        if (bytes.length == 0 || bytes.length > MAX_FILE_BYTES) {
            throw new CorruptDayFileException("size out of range");
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new CorruptDayFileException("not valid UTF-8");
        }
        if (text.charAt(text.length() - 1) != '\n') {
            throw new CorruptDayFileException("truncated (no final line end)");
        }
        int pos = 0;
        int lineNo = 0;
        DayRecord day = null;
        LocalDate date = null;
        String currentServer = null;
        String currentPackage = null;
        Set<String> servers = new HashSet<>();
        Set<String> packages = new HashSet<>();
        boolean sawVersion = false;
        boolean sawEnd = false;
        int entities = 0;
        while (pos < text.length()) {
            int eol = text.indexOf('\n', pos);
            if (eol - pos > MAX_LINE_CHARS) {
                throw new CorruptDayFileException("line too long");
            }
            String line = text.substring(pos, eol);
            pos = eol + 1;
            lineNo++;
            if (sawEnd) {
                throw new CorruptDayFileException("data after END");
            }
            String[] f = line.split("\t", -1);
            if (lineNo == 1) {
                if (f.length != 2 || !MAGIC.equals(f[0]) || !String.valueOf(VERSION).equals(f[1])) {
                    throw new CorruptDayFileException("bad header or unsupported version");
                }
                sawVersion = true;
                continue;
            }
            if (!sawVersion) {
                throw new CorruptDayFileException("no header");
            }
            if (lineNo == 2) {
                if (f.length != 2 || !"DATE".equals(f[0])) {
                    throw new CorruptDayFileException("DATE line expected");
                }
                try {
                    date = LocalDate.parse(f[1]);
                } catch (DateTimeException e) {
                    throw new CorruptDayFileException("bad date");
                }
                if (expected != null && !expected.equals(date)) {
                    throw new CorruptDayFileException("date does not match the file name");
                }
                continue;
            }
            if (lineNo == 3) {
                if (f.length != 2 || !"ZONE".equals(f[0])) {
                    throw new CorruptDayFileException("ZONE line expected");
                }
                ZoneId zone;
                try {
                    zone = ZoneId.of(f[1]);
                } catch (DateTimeException e) {
                    zone = ZoneId.systemDefault(); // zone unknown to this JDK: keep the data
                }
                day = new DayRecord(date, zone);
                continue;
            }
            switch (f[0]) {
            case "S":
                if (f.length != 2) {
                    throw new CorruptDayFileException("bad S line");
                }
                currentServer = name(f[1], EntityRef.MAX_SERVER);
                if (!servers.add(currentServer)) {
                    throw new CorruptDayFileException("duplicate server");
                }
                currentPackage = null;
                packages.clear();
                break;
            case "P":
                if (f.length != 2 || currentServer == null) {
                    throw new CorruptDayFileException("bad P line");
                }
                currentPackage = name(f[1], EntityRef.MAX_PACKAGE);
                if (!packages.add(currentPackage)) {
                    throw new CorruptDayFileException("duplicate package");
                }
                break;
            case "E":
                if (f.length != 5 || currentPackage == null) {
                    throw new CorruptDayFileException("bad E line");
                }
                if (++entities > DayRecord.MAX_ENTITIES) {
                    throw new CorruptDayFileException("too many entities");
                }
                String entity = name(f[1], EntityRef.MAX_ENTITY);
                long first = millis(f[3]);
                long last = millis(f[4]);
                if (first > last) {
                    throw new CorruptDayFileException("first after last");
                }
                EntityRef ref = new EntityRef(currentServer, currentPackage, entity);
                if (day.record(ref, EntityType.of(f[2]), first, last) != DayRecord.Outcome.RECORDED) {
                    throw new CorruptDayFileException("limit exceeded or duplicate entity");
                }
                if (day.entityCount() != entities) {
                    throw new CorruptDayFileException("duplicate entity");
                }
                break;
            case "END":
                if (f.length != 2 || !String.valueOf(entities).equals(f[1])) {
                    throw new CorruptDayFileException("END count mismatch");
                }
                sawEnd = true;
                break;
            default:
                throw new CorruptDayFileException("unknown line type");
            }
        }
        if (day == null || !sawEnd) {
            throw new CorruptDayFileException("truncated (no END)");
        }
        return day;
    }

    private static long millis(String s) throws CorruptDayFileException {
        if (s.isEmpty() || s.length() > 14) {
            throw new CorruptDayFileException("bad timestamp");
        }
        long v = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                throw new CorruptDayFileException("bad timestamp");
            }
            v = v * 10 + (c - '0');
        }
        if (v > MAX_MILLIS) {
            throw new CorruptDayFileException("timestamp out of range");
        }
        return v;
    }

    private static String name(String encoded, int max) throws CorruptDayFileException {
        String s = unescape(encoded);
        if (s.isEmpty() || s.length() > max) {
            throw new CorruptDayFileException("bad name length");
        }
        return s;
    }

    static void escape(String s, StringBuilder out) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' || c < 0x20 || c == 0x7f || (c >= 0x80 && c <= 0x9f)) {
                out.append('%').append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 15, 16));
            } else {
                out.append(c);
            }
        }
    }

    static String unescape(String s) throws CorruptDayFileException {
        if (s.indexOf('%') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '%') {
                sb.append(c);
                continue;
            }
            if (i + 2 >= s.length()) {
                throw new CorruptDayFileException("bad escape");
            }
            int hi = hex(s.charAt(i + 1));
            int lo = hex(s.charAt(i + 2));
            if (hi < 0 || lo < 0) {
                throw new CorruptDayFileException("bad escape");
            }
            sb.append((char) (hi * 16 + lo));
            i += 2;
        }
        return sb.toString();
    }

    private static int hex(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
    }
}
