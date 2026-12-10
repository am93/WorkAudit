package org.brlog.workaudit.model;

import java.util.Locale;
import java.util.Objects;

/**
 * Type label of an entity ("flow service", "document type", ...). The label is free text chosen by the (configurable)
 * mapping table, so the type is a small validated value class and not an enum. Labels are stored lower-case.
 */
public final class EntityType {
    public static final int MAX_LABEL = 40;

    public static final EntityType UNKNOWN = new EntityType("unknown");
    public static final EntityType FLOW_SERVICE = new EntityType("flow service");
    public static final EntityType JAVA_SERVICE = new EntityType("java service");
    public static final EntityType DOCUMENT_TYPE = new EntityType("document type");
    public static final EntityType ADAPTER_SERVICE = new EntityType("adapter service");
    public static final EntityType ADAPTER_CONNECTION = new EntityType("adapter connection");
    public static final EntityType TRIGGER = new EntityType("trigger");

    private final String label;

    private EntityType(String label) {
        this.label = label;
    }

    /** @return the type for {@code label}, or {@link #UNKNOWN} when the label is null or not valid */
    public static EntityType of(String label) {
        if (!isValidLabel(label)) {
            return UNKNOWN;
        }
        String n = label.trim().toLowerCase(Locale.ROOT);
        return n.equals(UNKNOWN.label) ? UNKNOWN : new EntityType(n);
    }

    /** Valid: 1..40 characters after trimming, letters, digits, space, '-', '_', '.', '/', '+' only. */
    public static boolean isValidLabel(String label) {
        if (label == null) {
            return false;
        }
        String t = label.trim();
        int n = t.length();
        if (n == 0 || n > MAX_LABEL) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            char c = t.charAt(i);
            boolean ok = Character.isLetterOrDigit(c) || c == ' ' || c == '-' || c == '_' || c == '.' || c == '/'
                    || c == '+';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    public String label() {
        return label;
    }

    public boolean isUnknown() {
        return this.label.equals(UNKNOWN.label);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof EntityType && ((EntityType) o).label.equals(label);
    }

    @Override
    public int hashCode() {
        return Objects.hash(label);
    }

    @Override
    public String toString() {
        return label;
    }
}
