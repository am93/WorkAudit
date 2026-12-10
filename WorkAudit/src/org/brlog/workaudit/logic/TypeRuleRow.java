package org.brlog.workaudit.logic;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.settings.TypeMappingTable;

/**
 * One row of the type mapping table editor: where to look (editor id, class, input class, any of them), how to match
 * (equals, starts with, contains) a literal text, and the type label. Serialises to the stored rule line
 * {@code target:pattern = label}. Users never type wildcards (they are rejected), so no pattern language, and no regex,
 * is exposed; the matcher stays linear.
 */
public record TypeRuleRow(TypeMappingTable.Target target, Match match, String text, String label) {
    public enum Match {
        EQUALS("equals"), STARTS_WITH("starts with"), CONTAINS("contains");

        private final String label;

        Match(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public static final int MAX_TEXT = 150;

    /** @return null when acceptable, else a message */
    public static String validate(TypeMappingTable.Target target, Match match, String text, String label) {
        if (target == null || match == null) {
            return "Choose what to look at and how to match.";
        }
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) {
            return "Enter the text to match.";
        }
        if (t.length() > MAX_TEXT) {
            return "The text is longer than " + MAX_TEXT + " characters.";
        }
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '*' || c == '?') {
                return "Wildcards are not needed: use 'equals', 'starts with' or 'contains'.";
            }
            if (c == '=' || c < 0x20 || c == 0x7f) {
                return "The text must not contain '=' or control characters.";
            }
        }
        String l = label == null ? "" : label.trim();
        if (!EntityType.isValidLabel(l)) {
            return "Invalid type label (1.." + EntityType.MAX_LABEL + " characters, letters, digits, blank, - _ . / +).";
        }
        return null;
    }

    public String toLine() {
        String t = text.trim().toLowerCase(Locale.ROOT);
        String pattern = switch (match) {
        case EQUALS -> t;
        case STARTS_WITH -> t + "*";
        case CONTAINS -> "*" + t + "*";
        };
        return target.name().toLowerCase(Locale.ROOT) + ":" + pattern + " = " + label.trim();
    }

    /** Rows of the rules in {@code text} (comments, blank and invalid lines skipped); patterns with inner wildcards become CONTAINS of the inner text. */
    public static List<TypeRuleRow> parseAll(String text) {
        List<TypeRuleRow> rows = new ArrayList<>();
        if (text == null) {
            return rows;
        }
        int n = 0;
        for (TypeMappingTable.Rule r : TypeMappingTable.verbatim(text).rules()) {
            if (++n > TypeMappingTable.MAX_RULES) {
                break;
            }
            String p = r.pattern();
            boolean lead = p.startsWith("*");
            boolean trail = p.endsWith("*");
            String core = p.substring(lead ? 1 : 0, p.length() - (trail && p.length() > (lead ? 1 : 0) ? 1 : 0));
            Match m = lead ? Match.CONTAINS : trail ? Match.STARTS_WITH : Match.EQUALS;
            if (core.indexOf('*') >= 0 || core.indexOf('?') >= 0) {
                core = core.replace("*", "").replace("?", "");
                m = Match.CONTAINS;
            }
            if (core.isEmpty()) {
                continue;
            }
            rows.add(new TypeRuleRow(r.target(), m, core, r.type().label()));
        }
        return rows;
    }

    public static String toText(List<TypeRuleRow> rows) {
        StringBuilder sb = new StringBuilder();
        for (TypeRuleRow r : rows) {
            sb.append(r.toLine()).append('\n');
        }
        return sb.toString();
    }
}
