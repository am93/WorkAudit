package org.brlog.workaudit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.brlog.workaudit.logic.TypeRuleRow;
import org.brlog.workaudit.logic.TypeRuleRow.Match;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.settings.TypeMappingTable;
import org.brlog.workaudit.settings.TypeMappingTable.Target;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TypeRuleRowTest {
    @Test
    void serialisesTheThreeMatchKinds() {
        assertEquals("id:abc = flow service", new TypeRuleRow(Target.ID, Match.EQUALS, "ABC", "flow service").toLine());
        assertEquals("class:abc* = x", new TypeRuleRow(Target.CLASS, Match.STARTS_WITH, "abc", "x").toLine());
        assertEquals("any:*abc* = x", new TypeRuleRow(Target.ANY, Match.CONTAINS, "abc", "x").toLine());
        assertEquals("input:*abc* = x", new TypeRuleRow(Target.INPUT, Match.CONTAINS, "abc", "x").toLine());
    }

    @Test
    void serialisedRulesMatchAsDescribed() {
        TypeMappingTable t = TypeMappingTable.verbatim(TypeRuleRow.toText(List.of(
                new TypeRuleRow(Target.ID, Match.EQUALS, "exact.id", "a"),
                new TypeRuleRow(Target.CLASS, Match.STARTS_WITH, "com.x.", "b"),
                new TypeRuleRow(Target.INPUT, Match.CONTAINS, "mid", "c"))));
        assertEquals("a", t.resolve("EXACT.ID", null, null).label());
        assertEquals(EntityType.UNKNOWN, t.resolve("exact.id.more", null, null));
        assertEquals("b", t.resolve(null, "com.x.Foo", null).label());
        assertEquals(EntityType.UNKNOWN, t.resolve(null, "org.com.x.Foo", null));
        assertEquals("c", t.resolve(null, null, "a.mid.b").label());
    }

    @ParameterizedTest
    @ValueSource(strings = { "a*b", "a?b", "*", "a=b", "a\nb", "a\u0001b" })
    void rejectsWildcardsEqualsAndControlCharacters(String text) {
        assertNotNull(TypeRuleRow.validate(Target.ID, Match.EQUALS, text, "label"));
    }

    @Test
    void rejectsEmptyTooLongAndBadLabels() {
        assertNotNull(TypeRuleRow.validate(Target.ID, Match.EQUALS, "  ", "x"));
        assertNotNull(TypeRuleRow.validate(Target.ID, Match.EQUALS, "a".repeat(TypeRuleRow.MAX_TEXT + 1), "x"));
        assertNotNull(TypeRuleRow.validate(Target.ID, Match.EQUALS, "a", ""));
        assertNotNull(TypeRuleRow.validate(Target.ID, Match.EQUALS, "a", "bad=label"));
        assertNotNull(TypeRuleRow.validate(Target.ID, Match.EQUALS, "a", "x".repeat(41)));
        assertNotNull(TypeRuleRow.validate(null, Match.EQUALS, "a", "x"));
        assertNull(TypeRuleRow.validate(Target.ID, Match.EQUALS, "com.softwareag.is.x", "flow service"));
    }

    @Test
    void parseAllRoundTripsAndSkipsCommentsAndInvalidLines() {
        String text = "# comment\n\nid:one = a\nclass:two* = b\nany:*three* = c\nbroken line\n";
        List<TypeRuleRow> rows = TypeRuleRow.parseAll(text);
        assertEquals(3, rows.size());
        assertEquals(Match.EQUALS, rows.get(0).match());
        assertEquals(Match.STARTS_WITH, rows.get(1).match());
        assertEquals(Match.CONTAINS, rows.get(2).match());
        assertEquals("two", rows.get(1).text());
        assertEquals("id:one = a\nclass:two* = b\nany:*three* = c\n", TypeRuleRow.toText(rows));
    }

    @Test
    void defaultsAreRepresentableAsRows() {
        List<TypeRuleRow> rows = TypeRuleRow.parseAll(TypeMappingTable.defaultsText());
        assertTrue(rows.size() >= 5);
        assertEquals(TypeMappingTable.defaults().rules().size(), rows.size());
        TypeMappingTable back = TypeMappingTable.verbatim(TypeRuleRow.toText(rows));
        assertEquals(EntityType.FLOW_SERVICE,
                back.resolve("com.softwareag.is.floweditor.MultiPageFlowEditor", null, null));
    }

    @Test
    void parseAllHandlesNullAndCapsRules() {
        assertTrue(TypeRuleRow.parseAll(null).isEmpty());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 250; i++) {
            sb.append("id:r").append(i).append(" = t\n");
        }
        assertTrue(TypeRuleRow.parseAll(sb.toString()).size() <= TypeMappingTable.MAX_RULES);
    }

    @Test
    void verbatimTableHasNoBuiltInGuessesWhileOfAppendsThem() {
        String user = "id:mine = custom";
        assertEquals(1, TypeMappingTable.verbatim(user).rules().size());
        assertTrue(TypeMappingTable.of(user).rules().size() > 1);
        assertEquals(0, TypeMappingTable.verbatim("").rules().size());
        assertEquals(0, TypeMappingTable.verbatim(null).rules().size());
    }
}
