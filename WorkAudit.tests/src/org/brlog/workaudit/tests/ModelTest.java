package org.brlog.workaudit.tests;

import static org.brlog.workaudit.tests.Fixtures.ref;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.DayRecord.Outcome;
import org.brlog.workaudit.model.EntityRef;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.model.Node;
import org.junit.jupiter.api.Test;

class ModelTest {
    private static DayRecord day() {
        return new DayRecord(LocalDate.of(2026, 12, 10), Fixtures.UTC);
    }

    @Test
    void entityEditedOnceHasFirstEqualLast() {
        DayRecord d = day();
        d.record(ref("a:b"), EntityType.FLOW_SERVICE, 1000);
        Node e = d.server("dev-is.example.test:6555").child("MyPackage").child("a:b");
        assertEquals(1000, e.firstEdit());
        assertEquals(1000, e.lastEdit());
    }

    @Test
    void editedTenTimesKeepsOnlyFirstAndLast() {
        DayRecord d = day();
        for (int i = 0; i < 10; i++) {
            d.record(ref("a:b"), EntityType.UNKNOWN, 1000 + i * 10L);
        }
        Node e = d.server("dev-is.example.test:6555").child("MyPackage").child("a:b");
        assertEquals(1000, e.firstEdit());
        assertEquals(1090, e.lastEdit());
        assertEquals(1, d.entityCount());
    }

    @Test
    void timesPropagateToPackageAndServerAsMinMax() {
        DayRecord d = day();
        d.record(ref("s1", "P1", "e1"), EntityType.UNKNOWN, 500);
        d.record(ref("s1", "P1", "e2"), EntityType.UNKNOWN, 900);
        d.record(ref("s1", "P2", "e3"), EntityType.UNKNOWN, 100);
        d.record(ref("s1", "P1", "e1"), EntityType.UNKNOWN, 2000);
        Node s = d.server("s1");
        assertEquals(100, s.firstEdit());
        assertEquals(2000, s.lastEdit());
        assertEquals(500, s.child("P1").firstEdit());
        assertEquals(2000, s.child("P1").lastEdit());
        assertEquals(100, s.child("P2").firstEdit());
        assertEquals(100, d.firstEdit());
        assertEquals(2000, d.lastEdit());
    }

    @Test
    void clockStepBackwardsNeverMakesFirstExceedLast() {
        DayRecord d = day();
        d.record(ref("x"), EntityType.UNKNOWN, 5000);
        d.record(ref("x"), EntityType.UNKNOWN, 3000);
        Node e = d.server("dev-is.example.test:6555").child("MyPackage").child("x");
        assertEquals(3000, e.firstEdit());
        assertEquals(5000, e.lastEdit());
    }

    @Test
    void typeIsUpgradedFromUnknownButNeverDowngraded() {
        DayRecord d = day();
        d.record(ref("x"), EntityType.UNKNOWN, 1);
        d.record(ref("x"), EntityType.TRIGGER, 2);
        d.record(ref("x"), EntityType.UNKNOWN, 3);
        assertEquals(EntityType.TRIGGER,
                d.server("dev-is.example.test:6555").child("MyPackage").child("x").type());
    }

    @Test
    void entityCapDropsNewEntitiesButUpdatesKnownOnes() {
        DayRecord d = day();
        for (int i = 0; i < DayRecord.MAX_ENTITIES; i++) {
            assertEquals(Outcome.RECORDED, d.record(ref("e" + i), EntityType.UNKNOWN, 10));
        }
        assertEquals(Outcome.DROPPED_CAP, d.record(ref("one-too-many"), EntityType.UNKNOWN, 10));
        assertEquals(Outcome.RECORDED, d.record(ref("e0"), EntityType.UNKNOWN, 99));
        assertEquals(DayRecord.MAX_ENTITIES, d.entityCount());
        assertEquals(99, d.server("dev-is.example.test:6555").child("MyPackage").child("e0").lastEdit());
    }

    @Test
    void serverCapIsEnforced() {
        DayRecord d = day();
        for (int i = 0; i < DayRecord.MAX_SERVERS; i++) {
            d.record(ref("h" + i + ":1", "P", "e"), EntityType.UNKNOWN, 1);
        }
        assertEquals(Outcome.DROPPED_CAP, d.record(ref("extra:1", "P", "e"), EntityType.UNKNOWN, 1));
        assertEquals(DayRecord.MAX_SERVERS, d.servers().size());
    }

    @Test
    void copyIsDeepAndIndependent() {
        DayRecord d = day();
        d.record(ref("x"), EntityType.UNKNOWN, 1);
        DayRecord c = d.copy();
        d.record(ref("y"), EntityType.UNKNOWN, 2);
        assertEquals(1, c.entityCount());
        assertNotSame(d.servers().iterator().next(), c.servers().iterator().next());
    }

    @Test
    void mergeCombinesAndReportsDrops() {
        DayRecord a = day();
        DayRecord b = day();
        a.record(ref("x"), EntityType.UNKNOWN, 100);
        b.record(ref("x"), EntityType.FLOW_SERVICE, 50, 200);
        b.record(ref("y"), EntityType.UNKNOWN, 70);
        assertEquals(0, a.merge(b));
        assertEquals(2, a.entityCount());
        Node x = a.server("dev-is.example.test:6555").child("MyPackage").child("x");
        assertEquals(50, x.firstEdit());
        assertEquals(200, x.lastEdit());
        assertEquals(EntityType.FLOW_SERVICE, x.type());
    }

    @Test
    void emptyDayAndForEachEntityOrder() {
        DayRecord d = day();
        assertTrue(d.isEmpty());
        assertEquals(Long.MAX_VALUE, d.firstEdit());
        d.record(ref("b"), EntityType.UNKNOWN, 1);
        d.record(ref("a"), EntityType.UNKNOWN, 2);
        List<String> seen = new ArrayList<>();
        d.forEachEntity((r, n) -> seen.add(r.entity()));
        assertEquals(List.of("b", "a"), seen);
        assertFalse(d.isEmpty());
    }

    @Test
    void nodeLookupOfMissingChildIsNull() {
        DayRecord d = day();
        d.record(ref("x"), EntityType.UNKNOWN, 1);
        assertNull(d.server("nope"));
        assertNull(d.server("dev-is.example.test:6555").child("nope"));
        assertEquals(0, d.server("dev-is.example.test:6555").child("MyPackage").child("x").childCount());
    }

    @Test
    void dayRecordRequiresDateAndZone() {
        assertThrows(IllegalArgumentException.class, () -> new DayRecord(null, Fixtures.UTC));
        assertThrows(IllegalArgumentException.class, () -> new DayRecord(LocalDate.now(), null));
    }

    @Test
    void entityRefValidatesLengths() {
        assertThrows(IllegalArgumentException.class, () -> new EntityRef("", "p", "e"));
        assertThrows(IllegalArgumentException.class, () -> new EntityRef("s", null, "e"));
        assertThrows(IllegalArgumentException.class, () -> new EntityRef("s", "p", "e".repeat(EntityRef.MAX_ENTITY + 1)));
    }

    @Test
    void entityTypeLabels() {
        assertEquals("flow service", EntityType.of("  Flow Service ").label());
        assertSame(EntityType.UNKNOWN, EntityType.of("unknown"));
        assertSame(EntityType.UNKNOWN, EntityType.of(null));
        assertSame(EntityType.UNKNOWN, EntityType.of("bad,label"));
        assertSame(EntityType.UNKNOWN, EntityType.of("x".repeat(41)));
        assertFalse(EntityType.isValidLabel("a\nb"));
        assertTrue(EntityType.isValidLabel("rest v2/x_y-z"));
        assertEquals(EntityType.FLOW_SERVICE, EntityType.of("flow service"));
    }
}
