package org.brlog.workaudit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.brlog.workaudit.settings.DetectionMode;
import org.brlog.workaudit.settings.Settings;
import org.brlog.workaudit.settings.SettingsCodec;
import org.brlog.workaudit.settings.TypeMappingTable;
import org.brlog.workaudit.sort.SortOrder;
import org.junit.jupiter.api.Test;

class SettingsCodecTest {
    private static Settings load(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return SettingsCodec.fromStored(m::get);
    }

    @Test
    void defaultsAreLenientThirtyDaysNoBomNameSort() {
        Settings s = SettingsCodec.defaults();
        assertEquals(30, s.retentionDays());
        assertEquals(DetectionMode.LENIENT, s.mode());
        assertFalse(s.csvBom());
        assertEquals(SortOrder.NAME_ASC, s.sortOrder());
        assertEquals(TypeMappingTable.defaultsText(), s.typeMappingText());
        assertEquals(TypeMappingTable.defaults().rules().size(), s.typeTable().rules().size());
    }

    @Test
    void retentionIsClampedAndGarbageGivesDefault() {
        assertEquals(1, load(SettingsCodec.KEY_RETENTION, "0").retentionDays());
        assertEquals(1, load(SettingsCodec.KEY_RETENTION, "-5").retentionDays());
        assertEquals(366, load(SettingsCodec.KEY_RETENTION, "9999").retentionDays());
        assertEquals(30, load(SettingsCodec.KEY_RETENTION, "abc").retentionDays());
        assertEquals(30, load(SettingsCodec.KEY_RETENTION, "").retentionDays());
        assertEquals(45, load(SettingsCodec.KEY_RETENTION, " 45 ").retentionDays());
    }

    @Test
    void modeBomAndSortParseLeniently() {
        assertEquals(DetectionMode.STRICT, load(SettingsCodec.KEY_MODE, "strict").mode());
        assertEquals(DetectionMode.LENIENT, load(SettingsCodec.KEY_MODE, "banana").mode());
        assertTrue(load(SettingsCodec.KEY_BOM, "TRUE").csvBom());
        assertFalse(load(SettingsCodec.KEY_BOM, "yes").csvBom());
        assertEquals(SortOrder.LAST_EDIT_NEWEST, load(SettingsCodec.KEY_SORT, "LAST_EDIT_NEWEST").sortOrder());
        assertEquals(SortOrder.NAME_ASC, load(SettingsCodec.KEY_SORT, "nonsense").sortOrder());
    }

    @Test
    void typeMappingsAreStoredVerbatimAndCapped() {
        Settings s = load(SettingsCodec.KEY_TYPES, "id:mine = custom");
        assertEquals(1, s.typeTable().rules().size());
        assertEquals(0, load(SettingsCodec.KEY_TYPES, "").typeTable().rules().size()); // user removed everything
        String huge = "id:a = b\n".repeat(TypeMappingTable.MAX_TEXT);
        assertEquals(TypeMappingTable.defaultsText(), load(SettingsCodec.KEY_TYPES, huge).typeMappingText());
    }

    @Test
    void invalidRuleLinesAreSkipped() {
        Settings s = load(SettingsCodec.KEY_TYPES, "id:ok = fine\nnot a rule\nid:* = bad pattern");
        assertEquals(1, s.typeTable().rules().size());
    }

    @Test
    void aThrowingStoreStillGivesUsableSettings() {
        Settings s = SettingsCodec.fromStored(k -> {
            throw new IllegalStateException("broken store");
        });
        assertEquals(30, s.retentionDays());
        assertEquals(DetectionMode.LENIENT, s.mode());
    }
}
