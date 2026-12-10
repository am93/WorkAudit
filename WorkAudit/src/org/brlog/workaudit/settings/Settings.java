package org.brlog.workaudit.settings;

import org.brlog.workaudit.sort.SortOrder;

/**
 * Immutable snapshot of all user settings. Always valid (see {@link SettingsCodec}); the table is compiled once so the
 * save path only reads fields.
 */
public final class Settings {
    private final int retentionDays;
    private final DetectionMode mode;
    private final boolean csvBom;
    private final SortOrder sortOrder;
    private final String typeMappingText;
    private final TypeMappingTable typeTable;

    Settings(int retentionDays, DetectionMode mode, boolean csvBom, SortOrder sortOrder, String typeMappingText) {
        this.retentionDays = Retention.clamp(retentionDays);
        this.mode = mode == null ? DetectionMode.LENIENT : mode;
        this.csvBom = csvBom;
        this.sortOrder = sortOrder == null ? SortOrder.DEFAULT : sortOrder;
        this.typeMappingText = typeMappingText == null ? "" : typeMappingText;
        this.typeTable = TypeMappingTable.verbatim(this.typeMappingText);
    }

    public int retentionDays() {
        return retentionDays;
    }

    public DetectionMode mode() {
        return mode;
    }

    public boolean csvBom() {
        return csvBom;
    }

    public SortOrder sortOrder() {
        return sortOrder;
    }

    public String typeMappingText() {
        return typeMappingText;
    }

    public TypeMappingTable typeTable() {
        return typeTable;
    }
}
