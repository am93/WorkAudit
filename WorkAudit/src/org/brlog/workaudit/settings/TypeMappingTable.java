package org.brlog.workaudit.settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import org.brlog.workaudit.model.EntityType;

/**
 * Configurable table mapping an editor to a type label. One rule per line: {@code target:pattern = label}, where
 * target is {@code id} (editor id), {@code class} (editor class name), {@code input} (editor input class name) or
 * {@code any} (all three), pattern is a case-insensitive glob ({@code *} any characters, {@code ?} one character) and
 * label is the type label ({@link EntityType#isValidLabel}). Lines starting with {@code #} and blank lines are ignored.
 * The first matching rule wins; user rules come before the built-in defaults; no match gives
 * {@link EntityType#UNKNOWN}. No regular expressions (no ReDoS); matching is linear in the text length.
 *
 * <p>Only the flow editor id is VERIFIED (one real sample). Every other default is a GUESS from naming conventions
 * and must be corrected with real data from "Copy diagnostics".
 */
public final class TypeMappingTable {
    public static final int MAX_RULES = 200;
    public static final int MAX_LINE = 300;
    public static final int MAX_TEXT = 40_000;

    /** What a rule is matched against. */
    public enum Target {
        ID, CLASS, INPUT, ANY
    }

    /** One parsed rule. */
    public record Rule(Target target, String pattern, EntityType type) {
    }

    private static final String DEFAULTS = String.join("\n",
            "# VERIFIED (real sample): the flow editor",
            "id:com.softwareag.is.floweditor.MultiPageFlowEditor = flow service",
            "# UNVERIFIED guesses from naming conventions, please replace with real ids from 'Copy diagnostics'",
            "any:*floweditor* = flow service",
            "any:*javaservice* = java service",
            "any:*documenttype* = document type",
            "any:*doctype* = document type",
            "any:*adapterservice* = adapter service",
            "any:*adapterconnection* = adapter connection",
            "any:*connection* = adapter connection",
            "any:*trigger* = trigger");

    private final List<Rule> rules;

    private TypeMappingTable(List<Rule> rules) {
        this.rules = Collections.unmodifiableList(rules);
    }

    /** The built-in defaults as editable text (the preference page's initial value). */
    public static String defaultsText() {
        return DEFAULTS;
    }

    /** Table with only the defaults. */
    public static TypeMappingTable defaults() {
        return of("");
    }

    /** User rules from {@code userText} (invalid lines skipped), followed by the defaults. */
    public static TypeMappingTable of(String userText) {
        List<Rule> all = new ArrayList<>();
        parseInto(userText, all, null);
        parseInto(DEFAULTS, all, null);
        return new TypeMappingTable(all);
    }

    /**
     * Exactly the rules of {@code text} (invalid lines skipped) WITHOUT the defaults appended: used for the stored,
     * user-editable table, so a user can remove a built-in guess.
     */
    public static TypeMappingTable verbatim(String text) {
        List<Rule> all = new ArrayList<>();
        parseInto(text, all, null);
        return new TypeMappingTable(all);
    }

    /** @return one message per invalid line (empty list when the text is fully valid) */
    public static List<String> validate(String text) {
        List<String> errors = new ArrayList<>();
        parseInto(text, new ArrayList<>(), errors);
        return errors;
    }

    private static void parseInto(String text, List<Rule> out, List<String> errors) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (text.length() > MAX_TEXT) {
            if (errors != null) {
                errors.add("text longer than " + MAX_TEXT + " characters");
            }
            return;
        }
        int lineNo = 0;
        int count = 0;
        for (String raw : text.split("\r?\n|\r", -1)) {
            lineNo++;
            String line = raw.trim();
            if (line.isEmpty() || line.charAt(0) == '#') {
                continue;
            }
            String problem = null;
            Rule rule = null;
            if (line.length() > MAX_LINE) {
                problem = "line too long";
            } else if (++count > MAX_RULES) {
                problem = "more than " + MAX_RULES + " rules";
            } else {
                int eq = line.lastIndexOf('=');
                int colon = line.indexOf(':');
                if (eq < 0 || colon < 0 || colon > eq) {
                    problem = "expected target:pattern = label";
                } else {
                    Target t = target(line.substring(0, colon).trim());
                    String pattern = line.substring(colon + 1, eq).trim();
                    String label = line.substring(eq + 1).trim();
                    if (t == null) {
                        problem = "target must be id, class, input or any";
                    } else if (pattern.isEmpty() || pattern.length() > 200 || pattern.chars().allMatch(c -> c == '*')) {
                        problem = "pattern must be 1..200 characters and not only '*'";
                    } else if (!EntityType.isValidLabel(label)) {
                        problem = "invalid type label";
                    } else {
                        rule = new Rule(t, pattern.toLowerCase(Locale.ROOT), EntityType.of(label));
                    }
                }
            }
            if (rule != null) {
                out.add(rule);
            } else if (errors != null) {
                errors.add("line " + lineNo + ": " + problem);
            }
        }
    }

    private static Target target(String s) {
        switch (s.toLowerCase(Locale.ROOT)) {
        case "id":
            return Target.ID;
        case "class":
            return Target.CLASS;
        case "input":
            return Target.INPUT;
        case "any":
            return Target.ANY;
        default:
            return null;
        }
    }

    public List<Rule> rules() {
        return rules;
    }

    /** @return the type of the first matching rule, or {@link EntityType#UNKNOWN}; null arguments never match */
    public EntityType resolve(String editorId, String editorClass, String inputClass) {
        String id = lower(editorId);
        String cls = lower(editorClass);
        String in = lower(inputClass);
        for (Rule r : rules) {
            boolean hit;
            switch (r.target()) {
            case ID:
                hit = glob(r.pattern(), id);
                break;
            case CLASS:
                hit = glob(r.pattern(), cls);
                break;
            case INPUT:
                hit = glob(r.pattern(), in);
                break;
            default:
                hit = glob(r.pattern(), id) || glob(r.pattern(), cls) || glob(r.pattern(), in);
                break;
            }
            if (hit) {
                return r.type();
            }
        }
        return EntityType.UNKNOWN;
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }

    /** Iterative glob matcher with single-star backtracking: O(text length * number of stars) worst case, no recursion. */
    static boolean glob(String pattern, String text) {
        if (text == null) {
            return false;
        }
        int p = 0;
        int t = 0;
        int star = -1;
        int mark = 0;
        int pl = pattern.length();
        int tl = text.length();
        while (t < tl) {
            if (p < pl && (pattern.charAt(p) == '?' || pattern.charAt(p) == text.charAt(t))) {
                p++;
                t++;
            } else if (p < pl && pattern.charAt(p) == '*') {
                star = p++;
                mark = t;
            } else if (star >= 0) {
                p = star + 1;
                t = ++mark;
            } else {
                return false;
            }
        }
        while (p < pl && pattern.charAt(p) == '*') {
            p++;
        }
        return p == pl;
    }
}
