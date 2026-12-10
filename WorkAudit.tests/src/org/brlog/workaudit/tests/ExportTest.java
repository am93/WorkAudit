package org.brlog.workaudit.tests;

import static org.brlog.workaudit.tests.Fixtures.ref;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.brlog.workaudit.export.CsvExporter;
import org.brlog.workaudit.metrics.EditorDiagnostics;
import org.brlog.workaudit.metrics.EditorDiagnostics.EditorInfo;
import org.brlog.workaudit.metrics.Metrics;
import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.model.SaveVerdict;
import org.brlog.workaudit.sort.SortOrder;
import org.junit.jupiter.api.Test;

class ExportTest {
    private static final ZoneId LJ = ZoneId.of("Europe/Ljubljana");

    private static long ms(String iso) {
        return Instant.parse(iso).toEpochMilli();
    }

    private static DayRecord day() {
        DayRecord d = new DayRecord(LocalDate.of(2026, 12, 10), LJ);
        d.record(ref("b:two"), EntityType.FLOW_SERVICE, ms("2026-12-10T08:00:05Z"), ms("2026-12-10T09:30:00Z"));
        d.record(ref("a:one"), EntityType.DOCUMENT_TYPE, ms("2026-12-10T07:00:00Z"));
        return d;
    }

    @Test
    void headerAndRowsExact() {
        String csv = CsvExporter.export(List.of(day()), SortOrder.NAME_ASC);
        String[] lines = csv.split("\r\n", -1);
        assertEquals("date,server,package,entity,type,first_edit,last_edit", lines[0]);
        assertEquals("2026-12-10,dev-is.example.test:6555,MyPackage,a:one,document type,"
                + "2026-12-10T08:00:00,2026-12-10T08:00:00", lines[1]);
        assertEquals("2026-12-10,dev-is.example.test:6555,MyPackage,b:two,flow service,"
                + "2026-12-10T09:00:05,2026-12-10T10:30:00", lines[2]);
        assertEquals("", lines[3]);
        assertEquals(4, lines.length);
    }

    @Test
    void timestampsAreLocalToTheDaysZoneWithoutOffset() {
        DayRecord d = new DayRecord(LocalDate.of(2026, 7, 1), ZoneId.of("America/New_York"));
        d.record(ref("x"), EntityType.UNKNOWN, ms("2026-07-01T12:00:00Z"));
        assertTrue(CsvExporter.export(List.of(d), SortOrder.NAME_ASC).contains(",2026-07-01T08:00:00,2026-07-01T08:00:00\r\n"));
    }

    @Test
    void sortOrderAppliesToTheRows() {
        String csv = CsvExporter.export(List.of(day()), SortOrder.FIRST_EDIT_NEWEST);
        assertTrue(csv.indexOf("b:two") < csv.indexOf("a:one"));
        csv = CsvExporter.export(List.of(day()), SortOrder.NAME_DESC);
        assertTrue(csv.indexOf("b:two") < csv.indexOf("a:one"));
    }

    @Test
    void rangeSelectsDaysInclusiveAndOrdersByDate() {
        DayRecord d1 = new DayRecord(LocalDate.of(2026, 12, 8), LJ);
        d1.record(ref("one"), EntityType.UNKNOWN, 1);
        DayRecord d2 = new DayRecord(LocalDate.of(2026, 12, 9), LJ);
        d2.record(ref("two"), EntityType.UNKNOWN, 1);
        DayRecord d3 = new DayRecord(LocalDate.of(2026, 12, 10), LJ);
        d3.record(ref("three"), EntityType.UNKNOWN, 1);
        String csv = CsvExporter.exportRange(List.of(d3, d1, d2), LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 10),
                SortOrder.NAME_ASC);
        assertFalse(csv.contains("one"));
        assertTrue(csv.indexOf("two") < csv.indexOf("three"));
    }

    @Test
    void emptyExportIsJustTheHeader() {
        assertEquals("date,server,package,entity,type,first_edit,last_edit\r\n",
                CsvExporter.export(List.of(), SortOrder.NAME_ASC));
    }

    @Test
    void fieldEscapingAndInjectionProtection() {
        String[][] cases = { { "plain", "plain" }, { "a,b", "\"a,b\"" }, { "say \"hi\"", "\"say \"\"hi\"\"\"" },
                { "=1+1", "'=1+1" }, { "+cmd", "'+cmd" }, { "-2", "'-2" }, { "@SUM(A1)", "'@SUM(A1)" },
                { "ok-dash", "ok-dash" }, { "x=y", "x=y" } };
        for (String[] c : cases) {
            assertEquals(c[1], CsvExporter.field(c[0]), c[0]);
        }
    }

    @Test
    void tabCrLfAndBlankEdgeCases() {
        assertEquals("'\tx", CsvExporter.field("\tx"));
        assertEquals("\"'\rx\"", CsvExporter.field("\rx"));
        assertEquals("\"a\nb\"", CsvExporter.field("a\nb"));
        assertEquals("\" pad\"", CsvExporter.field(" pad"));
        assertEquals("\"pad \"", CsvExporter.field("pad "));
        assertEquals("", CsvExporter.field(""));
        assertEquals("", CsvExporter.field(null));
        assertEquals("\"'=a,b\"", CsvExporter.field("=a,b"));
    }

    @Test
    void maliciousEntityNameCannotBecomeAFormulaOrBreakTheRow() {
        DayRecord d = new DayRecord(LocalDate.of(2026, 12, 10), LJ);
        d.record(ref("srv:1", "=HYPERLINK(\"http://x\")", "@evil,\"q\"\r\n=2+2"), EntityType.UNKNOWN, 1);
        String csv = CsvExporter.export(List.of(d), SortOrder.NAME_ASC);
        assertTrue(csv.contains(",\"'=HYPERLINK(\"\"http://x\"\")\","));
        assertTrue(csv.contains("\"'@evil,\"\"q\"\"\r\n=2+2\""));
    }

    @Test
    void utf8WithAndWithoutBom() {
        byte[] plain = CsvExporter.toBytes("č\r\n", false);
        assertEquals(4, plain.length);
        byte[] bom = CsvExporter.toBytes("č\r\n", true);
        assertEquals(7, bom.length);
        assertEquals((byte) 0xEF, bom[0]);
        assertEquals("č\r\n", new String(bom, 3, 4, StandardCharsets.UTF_8));
    }

    // ---- diagnostics and metrics ----

    @Test
    void editorDiagnosticsListsWhatTheTabShowsAndSanitises() {
        List<EditorInfo> l = List.of(
                new EditorInfo("com.softwareag.is.floweditor.MultiPageFlowEditor", "a.B", "c.D",
                        "h:5555@Pkg/ns:name\nsecond", true, true, "flow service"),
                new EditorInfo(null, "x", "y", "tip\u0007", false, false, "unknown"));
        String s = EditorDiagnostics.format(l, false);
        assertTrue(s.contains("id=com.softwareag.is.floweditor.MultiPageFlowEditor"));
        assertTrue(s.contains("tooltip=h:5555@Pkg/ns:name\\nsecond"));
        assertTrue(s.contains("id=(null)"));
        assertTrue(s.contains("tooltip=tip?"));
        assertEquals(3, s.split("\n").length);
    }

    @Test
    void editorDiagnosticsCanRedactHosts() {
        List<EditorInfo> l = List.of(new EditorInfo("i", "c", "k", "dev:5555@Pkg/a:b", false, true, "t"),
                new EditorInfo("i", "c", "k", "prod:5555@Pkg/a:c", false, true, "t"),
                new EditorInfo("i", "c", "k", "dev:5555@Pkg/a:d", false, true, "t"));
        String s = EditorDiagnostics.format(l, true);
        assertFalse(s.contains("dev:5555"));
        assertFalse(s.contains("prod:5555"));
        assertTrue(s.contains("tooltip=server1@Pkg/a:b"));
        assertTrue(s.contains("tooltip=server2@Pkg/a:c"));
        assertTrue(s.contains("tooltip=server1@Pkg/a:d"));
    }

    @Test
    void editorDiagnosticsAreCapped() {
        EditorInfo e = new EditorInfo("i", "c", "k", "x".repeat(1000), false, true, "t");
        String s = EditorDiagnostics.format(java.util.Collections.nCopies(500, e), false);
        assertEquals(EditorDiagnostics.MAX_EDITORS + 1, s.split("\n").length);
        assertTrue(s.length() < 200 * 700);
    }

    @Test
    void metricsDiagnosticsHaveNoNames() {
        Metrics m = new Metrics();
        m.event(SaveVerdict.SAVED_HEURISTIC);
        m.cleanTransition(null);
        m.addNanos(2_000_000);
        m.write(3_000_000, 1234);
        String d = m.diagnostics();
        assertTrue(d.contains("dirty notifications: 1"));
        assertTrue(d.contains("SAVED_HEURISTIC=1"));
        assertTrue(d.contains("written 1 (1234 bytes, 3 ms total)"));
        assertTrue(d.contains("(none)=1"));
        assertTrue(d.contains("avg 2000 us/notification"));
    }

    @Test
    void metricsBoundTheNumberOfCommandIds() {
        Metrics m = new Metrics();
        for (int i = 0; i < Metrics.MAX_COMMAND_IDS + 20; i++) {
            m.cleanTransition("cmd" + i);
        }
        assertTrue(m.cleanTransitions(Metrics.OTHER_COMMAND) >= 20);
        assertEquals(0, m.cleanTransitions("cmd" + (Metrics.MAX_COMMAND_IDS + 19)));
    }
}
