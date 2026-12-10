package org.brlog.workaudit.tests;

import static org.brlog.workaudit.tests.Fixtures.ref;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.model.Node;
import org.brlog.workaudit.settings.DetectionMode;
import org.brlog.workaudit.settings.Retention;
import org.brlog.workaudit.settings.TypeMappingTable;
import org.brlog.workaudit.sort.NodeSort;
import org.brlog.workaudit.sort.SortOrder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SortSettingsTest {
    /** entities: b first=10 last=50, a first=20 last=30, C first=5 last=40, d first=20 last=30 (tie with a). */
    private static List<Node> nodes() {
        DayRecord d = new DayRecord(LocalDate.of(2026, 1, 1), Fixtures.UTC);
        d.record(ref("b"), EntityType.UNKNOWN, 10, 50);
        d.record(ref("a"), EntityType.UNKNOWN, 20, 30);
        d.record(ref("C"), EntityType.UNKNOWN, 5, 40);
        d.record(ref("d"), EntityType.UNKNOWN, 20, 30);
        return List.copyOf(d.server("dev-is.example.test:6555").child("MyPackage").children());
    }

    private static String names(SortOrder o) {
        return NodeSort.sorted(nodes(), o).stream().map(Node::name).collect(Collectors.joining(","));
    }

    @Test
    void nameAscendingIsCaseInsensitive() {
        assertEquals("a,b,C,d", names(SortOrder.NAME_ASC));
    }

    @Test
    void nameDescending() {
        assertEquals("d,C,b,a", names(SortOrder.NAME_DESC));
    }

    @Test
    void firstEditOldestFirstWithNameTieBreak() {
        assertEquals("C,b,a,d", names(SortOrder.FIRST_EDIT_OLDEST));
    }

    @Test
    void firstEditNewestFirstWithNameTieBreak() {
        assertEquals("a,d,b,C", names(SortOrder.FIRST_EDIT_NEWEST));
    }

    @Test
    void lastEditOldestFirst() {
        assertEquals("a,d,C,b", names(SortOrder.LAST_EDIT_OLDEST));
    }

    @Test
    void lastEditNewestFirst() {
        assertEquals("b,C,a,d", names(SortOrder.LAST_EDIT_NEWEST));
    }

    @Test
    void sortDoesNotModifyInputAndNullOrderMeansDefault() {
        List<Node> in = nodes();
        String before = in.stream().map(Node::name).collect(Collectors.joining(","));
        NodeSort.sorted(in, SortOrder.NAME_DESC);
        assertEquals(before, in.stream().map(Node::name).collect(Collectors.joining(",")));
        assertEquals("a,b,C,d", NodeSort.sorted(in, null).stream().map(Node::name).collect(Collectors.joining(",")));
    }

    @Test
    void sortOrderParseAndSixValues() {
        assertEquals(6, SortOrder.values().length);
        assertEquals(SortOrder.LAST_EDIT_NEWEST, SortOrder.parse(" LAST_EDIT_NEWEST "));
        assertEquals(SortOrder.NAME_ASC, SortOrder.parse("garbage"));
        assertEquals(SortOrder.NAME_ASC, SortOrder.parse(null));
    }

    @Test
    void retentionBounds() {
        assertTrue(Retention.isValid(1));
        assertTrue(Retention.isValid(366));
        assertFalse(Retention.isValid(0));
        assertFalse(Retention.isValid(367));
        assertEquals(1, Retention.clamp(-5));
        assertEquals(366, Retention.clamp(10_000));
        assertEquals(30, Retention.DEFAULT_DAYS);
    }

    @Test
    void retentionParseIsLenient() {
        assertEquals(30, Retention.parse(null));
        assertEquals(30, Retention.parse(""));
        assertEquals(30, Retention.parse("abc"));
        assertEquals(30, Retention.parse("99999999999"));
        assertEquals(366, Retention.parse("1000"));
        assertEquals(7, Retention.parse(" 7 "));
        assertEquals(1, Retention.parse("0"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "0", "367", "-1", "abc", "1.5", "1000", " " })
    void retentionValidateRejects(String s) {
        assertNotNull(Retention.validate(s));
    }

    @ParameterizedTest
    @ValueSource(strings = { "1", "30", "366", " 45 " })
    void retentionValidateAccepts(String s) {
        assertNull(Retention.validate(s));
    }

    @Test
    void oldestKeptCountsTodayAsFirstDay() {
        LocalDate today = LocalDate.of(2026, 3, 1);
        assertEquals(today, Retention.oldestKept(today, 1));
        assertEquals(LocalDate.of(2026, 2, 1), Retention.oldestKept(today, 29));
    }

    @Test
    void detectionModeParse() {
        assertEquals(DetectionMode.STRICT, DetectionMode.parse(" strict "));
        assertEquals(DetectionMode.LENIENT, DetectionMode.parse("whatever"));
        assertEquals(DetectionMode.LENIENT, DetectionMode.parse(null));
    }

    // ---- type mapping ----

    @Test
    void flowEditorIdIsVerifiedDefault() {
        TypeMappingTable t = TypeMappingTable.defaults();
        assertEquals(EntityType.FLOW_SERVICE,
                t.resolve("com.softwareag.is.floweditor.MultiPageFlowEditor", "x.Y", "z.Input"));
    }

    @Test
    void unknownEditorGivesUnknown() {
        assertTrue(TypeMappingTable.defaults().resolve("org.eclipse.ui.DefaultTextEditor", "a.B", "c.D").isUnknown());
        assertTrue(TypeMappingTable.defaults().resolve(null, null, null).isUnknown());
    }

    @Test
    void userRulesComeBeforeDefaults() {
        TypeMappingTable t = TypeMappingTable.of("id:com.softwareag.is.floweditor.* = custom flow");
        assertEquals("custom flow", t.resolve("com.softwareag.is.floweditor.MultiPageFlowEditor", "", "").label());
    }

    @Test
    void classAndInputTargets() {
        TypeMappingTable t = TypeMappingTable.of("class:*.MyDocEditor = document type\ninput:*SpecInput = specification");
        assertEquals("document type", t.resolve("id", "a.b.MyDocEditor", "x").label());
        assertEquals("specification", t.resolve("id", "a.B", "q.SpecInput").label());
        assertTrue(t.resolve("a.b.MyDocEditor", "a.B", "x").isUnknown());
    }

    @Test
    void anyTargetMatchesIdClassOrInput() {
        TypeMappingTable t = TypeMappingTable.of("any:*zzz* = special");
        assertEquals("special", t.resolve("a.zzz", "", "").label());
        assertEquals("special", t.resolve("", "a.ZZZ", "").label());
        assertEquals("special", t.resolve("", "", "Zzz").label());
    }

    @Test
    void matchingIsCaseInsensitive() {
        assertEquals("trigger", TypeMappingTable.defaults().resolve("A.TRIGGER.Editor", "", "").label());
    }

    @Test
    void invalidLinesAreReportedAndSkipped() {
        String text = "# comment\n\nid:a = ok\nnonsense\nbad:x = y\nid:* = star\nid:b = bad,label\nid: = empty";
        List<String> errors = TypeMappingTable.validate(text);
        assertEquals(5, errors.size());
        assertTrue(errors.get(0).startsWith("line 4"));
        TypeMappingTable t = TypeMappingTable.of(text);
        assertEquals("ok", t.resolve("a", "", "").label());
    }

    @Test
    void ruleAndTextLimits() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < TypeMappingTable.MAX_RULES + 5; i++) {
            sb.append("id:p").append(i).append(" = t\n");
        }
        assertFalse(TypeMappingTable.validate(sb.toString()).isEmpty());
        assertFalse(TypeMappingTable.validate("x".repeat(TypeMappingTable.MAX_TEXT + 1)).isEmpty());
        assertTrue(TypeMappingTable.validate(TypeMappingTable.defaultsText()).isEmpty());
    }

    @Test
    void globIsLinearAndHandlesManyStars() {
        String text = "a".repeat(5000);
        long t0 = System.nanoTime();
        TypeMappingTable t = TypeMappingTable.of("id:*a*a*a*a*a*b = never");
        assertTrue(t.resolve(text, "", "").isUnknown());
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 2000, "glob must not blow up");
    }
}
