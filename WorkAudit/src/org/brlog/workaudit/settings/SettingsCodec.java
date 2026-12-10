package org.brlog.workaudit.settings;

import java.util.function.UnaryOperator;

import org.brlog.workaudit.sort.SortOrder;

/**
 * Robust load of {@link Settings} from stored strings: every value is optional, garbage and out-of-range values are
 * clamped or replaced by the default, an over-long mapping text is replaced by the defaults. Never throws.
 */
public final class SettingsCodec {
    public static final String KEY_RETENTION = "retentionDays";
    public static final String KEY_MODE = "detectionMode";
    public static final String KEY_BOM = "csvBom";
    public static final String KEY_SORT = "sortOrder";
    public static final String KEY_TYPES = "typeMappings";

    private SettingsCodec() {
    }

    public static Settings defaults() {
        return fromStored(k -> null);
    }

    /** @param get returns the stored string for a key, or null when unset */
    public static Settings fromStored(UnaryOperator<String> get) {
        int retention = Retention.DEFAULT_DAYS;
        DetectionMode mode = DetectionMode.LENIENT;
        boolean bom = false;
        SortOrder sort = SortOrder.DEFAULT;
        String types = TypeMappingTable.defaultsText();
        try {
            retention = Retention.parse(get.apply(KEY_RETENTION));
            mode = DetectionMode.parse(get.apply(KEY_MODE));
            bom = "true".equalsIgnoreCase(trim(get.apply(KEY_BOM)));
            sort = SortOrder.parse(get.apply(KEY_SORT));
            String t = get.apply(KEY_TYPES);
            if (t != null && t.length() <= TypeMappingTable.MAX_TEXT) {
                types = t;
            }
        } catch (RuntimeException e) {
            // a broken preference store must never break recording: keep what was read so far plus defaults
        }
        return new Settings(retention, mode, bom, sort, types);
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
