package org.brlog.workaudit.model;

/**
 * Identity of an edited entity: {@code server} is the lower-case {@code host:port}, {@code pkg} the Integration Server
 * package, {@code entity} the part after the package (namespace path and name, e.g. {@code my.ns.pub:getThing}).
 */
public record EntityRef(String server, String pkg, String entity) {
    public static final int MAX_SERVER = 261;
    public static final int MAX_PACKAGE = 256;
    public static final int MAX_ENTITY = 512;

    public EntityRef {
        check(server, MAX_SERVER, "server");
        check(pkg, MAX_PACKAGE, "package");
        check(entity, MAX_ENTITY, "entity");
    }

    private static void check(String s, int max, String what) {
        if (s == null || s.isEmpty() || s.length() > max) {
            throw new IllegalArgumentException(what + " must be 1.." + max + " characters");
        }
    }
}
