package org.brlog.workaudit.parse;

import java.util.Locale;
import java.util.Optional;

import org.brlog.workaudit.model.EntityRef;

/**
 * Hand-written single-pass parser (no regular expressions) for the editor tooltip of an Integration Server asset:
 * {@code host:port@Package/ns.path:name}. Adapted from the TooltipParser of SafetyLight (same author): the same host,
 * port and control-character rules, but the result also keeps the part after the package (the entity).
 *
 * <p>VERIFIED from one real sample only (flow editor): {@code dev-is.example.test:6555@MyPackage/my.ns.pub:getThing}.
 * Everything that does not match yields {@link Optional#empty()}: other editors, other tooltip formats, garbage.
 */
public final class TooltipParser {
    /** Inputs whose first line is longer than this are rejected without being scanned. */
    public static final int MAX_LENGTH = 1024;

    private TooltipParser() {
    }

    /**
     * Only the first line of {@code s} is parsed; surrounding blanks are ignored. The package ends at the first
     * {@code /} after the {@code @}, the entity is everything after that slash (trimmed, may contain spaces and
     * further slashes).
     *
     * @return the entity, or empty when {@code s} is not of the expected form
     */
    public static Optional<EntityRef> parse(String s) {
        String line = firstLine(s);
        if (line == null) {
            return Optional.empty();
        }
        s = line.trim();
        int n = s.length();
        if (n == 0) {
            return Optional.empty();
        }
        for (int k = 0; k < n; k++) {
            char c = s.charAt(k);
            if (c < 0x20 || c == 0x7f || (c >= 0x80 && c <= 0x9f)) {
                return Optional.empty();
            }
        }
        int i;
        String host;
        if (s.charAt(0) == '[') {
            int close = s.indexOf(']');
            if (close < 0 || !validIpv6(s, 1, close)) {
                return Optional.empty();
            }
            host = s.substring(0, close + 1);
            i = close + 1;
        } else {
            int colon = s.indexOf(':');
            if (colon <= 0 || !validDnsOrIpv4(s, 0, colon)) {
                return Optional.empty();
            }
            host = s.substring(0, colon);
            i = colon;
        }
        if (i >= n || s.charAt(i) != ':') {
            return Optional.empty();
        }
        i++;
        int port = 0;
        int digits = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                break;
            }
            port = port * 10 + (c - '0');
            if (++digits > 5) {
                return Optional.empty();
            }
            i++;
        }
        if (digits == 0 || port < 1 || port > 65535) {
            return Optional.empty();
        }
        if (i >= n || s.charAt(i) != '@') {
            return Optional.empty();
        }
        i++;
        int slash = s.indexOf('/', i);
        if (slash < 0) {
            return Optional.empty();
        }
        String pkg = s.substring(i, slash).trim();
        String entity = s.substring(slash + 1).trim();
        if (pkg.isEmpty() || entity.isEmpty() || pkg.length() > EntityRef.MAX_PACKAGE
                || entity.length() > EntityRef.MAX_ENTITY) {
            return Optional.empty();
        }
        String server = host.toLowerCase(Locale.ROOT) + ':' + port;
        if (server.length() > EntityRef.MAX_SERVER) {
            return Optional.empty();
        }
        return Optional.of(new EntityRef(server, pkg, entity));
    }

    /**
     * @return the text up to the first line break (CR or LF), or null when the input is null or the first line is
     *         longer than {@link #MAX_LENGTH}
     */
    private static String firstLine(String s) {
        if (s == null) {
            return null;
        }
        int n = s.length();
        int limit = Math.min(n, MAX_LENGTH + 1);
        for (int k = 0; k < limit; k++) {
            char c = s.charAt(k);
            if (c == '\n' || c == '\r') {
                return s.substring(0, k);
            }
        }
        return n > MAX_LENGTH ? null : s;
    }

    private static boolean validDnsOrIpv4(String s, int from, int to) {
        int len = to - from;
        if (len < 1 || len > 253) {
            return false;
        }
        int labelLen = 0;
        char prev = '.';
        for (int k = from; k < to; k++) {
            char c = s.charAt(k);
            if (c == '.') {
                if (labelLen == 0 || prev == '-') {
                    return false;
                }
                labelLen = 0;
            } else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_') {
                labelLen++;
            } else if (c == '-') {
                if (labelLen == 0) {
                    return false;
                }
                labelLen++;
            } else {
                return false;
            }
            if (labelLen > 63) {
                return false;
            }
            prev = c;
        }
        return labelLen > 0 && prev != '-';
    }

    /** Plausibility check of the text between the brackets: hex digits, ':' and '.', at least two colons. */
    private static boolean validIpv6(String s, int from, int to) {
        int len = to - from;
        if (len < 2 || len > 45) {
            return false;
        }
        int colons = 0;
        int run = 0;
        for (int k = from; k < to; k++) {
            char c = s.charAt(k);
            if (c == ':') {
                colons++;
                run++;
                if (run > 2) {
                    return false;
                }
            } else {
                run = 0;
                boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
                if (!hex && c != '.') {
                    return false;
                }
            }
        }
        return colons >= 2;
    }
}
