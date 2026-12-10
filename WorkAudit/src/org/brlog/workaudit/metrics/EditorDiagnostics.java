package org.brlog.workaudit.metrics;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Text for "Copy diagnostics": what each open editor reports (editor id, editor class, input class, tooltip, dirty
 * flag, the type the mapping table resolved), so that real data can be used to correct the type mapping. It contains
 * exactly what the tab shows (tooltip with host:port, package and entity name); {@code redactHosts} replaces the
 * {@code host:port} in tooltips by {@code server1}, {@code server2}, ... Control characters are replaced, strings are
 * capped, the list is capped. Pure, no Eclipse dependency.
 */
public final class EditorDiagnostics {
    public static final int MAX_EDITORS = 200;
    public static final int MAX_FIELD = 300;

    /** What the Phase 2 code reads from one editor reference (without creating the part). */
    public record EditorInfo(String editorId, String editorClass, String inputClass, String tooltip, boolean dirty,
            boolean realized, String resolvedType) {
    }

    private EditorDiagnostics() {
    }

    public static String format(List<EditorInfo> editors, boolean redactHosts) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("Open editors: ").append(editors.size());
        if (editors.size() > MAX_EDITORS) {
            sb.append(" (first ").append(MAX_EDITORS).append(" shown)");
        }
        sb.append(redactHosts ? ", hosts redacted" : ", hosts NOT redacted").append('\n');
        Map<String, String> hosts = new HashMap<>();
        int n = 0;
        for (EditorInfo e : editors) {
            if (++n > MAX_EDITORS) {
                break;
            }
            sb.append('#').append(n).append(" id=").append(clean(e.editorId())).append(" class=")
                    .append(clean(e.editorClass())).append(" input=").append(clean(e.inputClass())).append(" dirty=")
                    .append(e.dirty()).append(" realized=").append(e.realized()).append(" type=")
                    .append(clean(e.resolvedType())).append(" tooltip=")
                    .append(clean(redactHosts ? redact(e.tooltip(), hosts) : e.tooltip())).append('\n');
        }
        return sb.toString();
    }

    /** Replaces the text before the first '@' of the first line by serverN when it looks like host:port. */
    static String redact(String tooltip, Map<String, String> hosts) {
        if (tooltip == null) {
            return null;
        }
        int at = tooltip.indexOf('@');
        int eol = indexOfLineEnd(tooltip);
        if (at <= 0 || (eol >= 0 && at > eol)) {
            return tooltip;
        }
        String host = tooltip.substring(0, at);
        String alias = hosts.get(host);
        if (alias == null) {
            alias = "server" + (hosts.size() + 1);
            hosts.put(host, alias);
        }
        return alias + tooltip.substring(at);
    }

    private static int indexOfLineEnd(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n' || c == '\r') {
                return i;
            }
        }
        return -1;
    }

    static String clean(String s) {
        if (s == null) {
            return "(null)";
        }
        String t = s.length() > MAX_FIELD ? s.substring(0, MAX_FIELD) + "..." : s;
        StringBuilder sb = new StringBuilder(t.length() + 8);
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '\n') {
                sb.append("\\n");
            } else if (c == '\r') {
                sb.append("\\r");
            } else if (c < 0x20 || c == 0x7f) {
                sb.append('?');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
