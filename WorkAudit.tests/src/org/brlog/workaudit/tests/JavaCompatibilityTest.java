package org.brlog.workaudit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Everything shipped must load on a Java 17 runtime: class file major version <= 61. */
class JavaCompatibilityTest {
    private static final int MAX_MAJOR = 61;

    static int majorVersion(Class<?> c) throws IOException {
        String res = c.getName().replace('.', '/') + ".class";
        try (InputStream in = c.getClassLoader().getResourceAsStream(res)) {
            assertNotNull(in, "class resource not found: " + res);
            DataInputStream d = new DataInputStream(in);
            assertEquals(0xCAFEBABE, d.readInt(), "not a class file: " + res);
            d.readUnsignedShort();
            return d.readUnsignedShort();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "org.brlog.workaudit.Activator", "org.brlog.workaudit.metrics.Metrics",
            "org.brlog.workaudit.metrics.EditorDiagnostics", "org.brlog.workaudit.model.DayRecord",
            "org.brlog.workaudit.model.EntityRef", "org.brlog.workaudit.model.Node",
            "org.brlog.workaudit.parse.TooltipParser", "org.brlog.workaudit.tracking.EditRecorder",
            "org.brlog.workaudit.tracking.EditTracker", "org.brlog.workaudit.tracking.SaveDetector",
            "org.brlog.workaudit.store.DayStore", "org.brlog.workaudit.store.DayFileCodec",
            "org.brlog.workaudit.store.PersistCoordinator", "org.brlog.workaudit.export.CsvExporter",
            "org.brlog.workaudit.sort.NodeSort", "org.brlog.workaudit.settings.Retention",
            "org.brlog.workaudit.settings.TypeMappingTable" })
    void classesTargetJava17OrOlder(String className) throws Exception {
        int major = majorVersion(Class.forName(className));
        assertTrue(major <= MAX_MAJOR, className + " has class file major version " + major + " (> 61 = Java 17)");
        assertTrue(major >= 52, className + " unexpectedly old: " + major);
    }

    @Test
    void testClassesThemselvesTargetJava17OrOlder() throws Exception {
        assertTrue(majorVersion(JavaCompatibilityTest.class) <= MAX_MAJOR);
    }
}
