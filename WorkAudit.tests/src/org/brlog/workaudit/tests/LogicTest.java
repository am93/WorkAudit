package org.brlog.workaudit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.brlog.workaudit.logic.DayTreeModel;
import org.brlog.workaudit.logic.EditorRegistry;
import org.brlog.workaudit.logic.IdentityResolver;
import org.brlog.workaudit.logic.RefreshCoalescer;
import org.brlog.workaudit.logic.TimeLabels;
import org.brlog.workaudit.logic.TooltipCache;
import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.model.Node;
import org.brlog.workaudit.settings.TypeMappingTable;
import org.brlog.workaudit.sort.SortOrder;
import org.brlog.workaudit.tracking.EditTracker;
import org.junit.jupiter.api.Test;

/** Pure helpers behind the Eclipse integration: caches, registry, coalescer, labels, tree content. */
class LogicTest {
    private static final String FLOW_TIP = "dev-is.example.test:6555@MyPackage/my.ns.pub:getThing";
    private static final String FLOW_ID = "com.softwareag.is.floweditor.MultiPageFlowEditor";

    // ---- TooltipCache

    @Test
    void tooltipCacheHitsAndNegativeResultsAreCached() {
        TooltipCache c = new TooltipCache(8);
        assertTrue(c.parse(FLOW_TIP).isPresent());
        assertTrue(c.parse(FLOW_TIP).isPresent());
        assertTrue(c.parse("not a tooltip").isEmpty());
        assertTrue(c.parse("not a tooltip").isEmpty());
        assertEquals(2, c.parses());
        assertEquals(2, c.hits());
    }

    @Test
    void tooltipCacheIsBounded() {
        TooltipCache c = new TooltipCache(4);
        for (int i = 0; i < 100; i++) {
            c.parse("h:1@P/n:e" + i);
        }
        assertEquals(4, c.size());
        c.clear();
        assertEquals(0, c.size());
    }

    @Test
    void tooltipCacheNullAndBadCapacity() {
        TooltipCache c = new TooltipCache(2);
        assertTrue(c.parse(null).isEmpty());
        assertEquals(0, c.size());
        assertThrows(IllegalArgumentException.class, () -> new TooltipCache(0));
    }

    // ---- IdentityResolver

    @Test
    void resolverReadsEntityAndTypeFromTooltipAndEditorId() {
        IdentityResolver r = new IdentityResolver(new TooltipCache(8));
        EditTracker.Identity id = r.resolve(TypeMappingTable.defaults(), FLOW_ID, "x.Part", "x.Input", FLOW_TIP, null);
        assertNotNull(id);
        assertEquals("my.ns.pub:getThing", id.entity().entity());
        assertEquals("MyPackage", id.entity().pkg());
        assertEquals(EntityType.FLOW_SERVICE, id.type());
    }

    @Test
    void resolverFallsBackToInputTooltip() {
        IdentityResolver r = new IdentityResolver(new TooltipCache(8));
        EditTracker.Identity id = r.resolve(TypeMappingTable.defaults(), "other", "c", "i", "Untitled 1", FLOW_TIP);
        assertNotNull(id);
        assertEquals("MyPackage", id.entity().pkg());
        assertEquals(EntityType.UNKNOWN, id.type());
    }

    @Test
    void resolverReturnsNullForNonServerEditors() {
        IdentityResolver r = new IdentityResolver(new TooltipCache(8));
        assertNull(r.resolve(TypeMappingTable.defaults(), "org.eclipse.ui.DefaultTextEditor", "c", "i",
                "/proj/readme.txt", "/proj/readme.txt"));
        assertNull(r.resolve(TypeMappingTable.defaults(), "id", "c", "i", null, null));
    }

    @Test
    void resolverUsesTheGivenTableNotDefaults() {
        IdentityResolver r = new IdentityResolver(new TooltipCache(8));
        TypeMappingTable custom = TypeMappingTable.verbatim("id:custom.editor = my type");
        EditTracker.Identity id = r.resolve(custom, "custom.editor", "c", "i", FLOW_TIP, null);
        assertEquals("my type", id.type().label());
        EditTracker.Identity none = r.resolve(custom, FLOW_ID, "c", "i", FLOW_TIP, null);
        assertEquals(EntityType.UNKNOWN, none.type()); // the verbatim table has no built-in guesses
        assertEquals(EntityType.UNKNOWN, r.resolve(null, FLOW_ID, "c", "i", FLOW_TIP, null).type());
    }

    // ---- EditorRegistry

    @Test
    void registryMapsBothWaysAndDetaches() {
        EditorRegistry<Object, Object> reg = new EditorRegistry<>();
        Object ref = new Object();
        Object part = new Object();
        assertTrue(reg.attach(ref, part));
        assertFalse(reg.attach(ref, new Object())); // idempotent
        assertSame(ref, reg.refOf(part));
        assertSame(part, reg.partOf(ref));
        assertSame(part, reg.detach(ref));
        assertNull(reg.refOf(part));
        assertNull(reg.detach(ref));
        assertEquals(0, reg.size());
    }

    @Test
    void registryIsBounded() {
        EditorRegistry<Object, Object> reg = new EditorRegistry<>(3);
        for (int i = 0; i < 5; i++) {
            reg.attach(new Object(), new Object());
        }
        assertEquals(3, reg.size());
        assertEquals(2, reg.rejected());
    }

    @Test
    void registryUsesIdentityNotEquals() {
        EditorRegistry<String, String> reg = new EditorRegistry<>();
        String a = new String("same");
        String b = new String("same");
        assertTrue(reg.attach(a, "p1"));
        assertTrue(reg.attach(b, "p2"));
        assertEquals(2, reg.size());
        assertEquals(2, reg.clear().size());
        assertEquals(0, reg.size());
    }

    // ---- RefreshCoalescer

    private static final class Harness {
        final AtomicLong now = new AtomicLong(10_000);
        final List<Long> delays = new ArrayList<>();
        final List<Runnable> queued = new ArrayList<>();
        final AtomicInteger actions = new AtomicInteger();
        final RefreshCoalescer c = new RefreshCoalescer(500, now::get, (d, r) -> {
            delays.add(d);
            queued.add(r);
        }, actions::incrementAndGet);

        void runQueued() {
            List<Runnable> l = new ArrayList<>(queued);
            queued.clear();
            l.forEach(Runnable::run);
        }
    }

    @Test
    void coalescerBurstCausesOneScheduleAndOneRefresh() {
        Harness h = new Harness();
        h.c.setVisible(true);
        for (int i = 0; i < 50; i++) {
            h.c.changed();
        }
        assertEquals(1, h.queued.size());
        h.runQueued();
        assertEquals(1, h.actions.get());
        assertFalse(h.c.isStale());
    }

    @Test
    void coalescerDoesNothingWhileHiddenAndRefreshesOnVisible() {
        Harness h = new Harness();
        h.c.changed();
        h.c.changed();
        assertEquals(0, h.queued.size());
        assertTrue(h.c.isStale());
        h.c.setVisible(true);
        assertEquals(1, h.queued.size());
        h.runQueued();
        assertEquals(1, h.actions.get());
    }

    @Test
    void coalescerHiddenAfterScheduleSkipsTheRun() {
        Harness h = new Harness();
        h.c.setVisible(true);
        h.c.changed();
        h.c.setVisible(false);
        h.runQueued();
        assertEquals(0, h.actions.get());
        assertTrue(h.c.isStale()); // remembered
        h.c.setVisible(true);
        h.runQueued();
        assertEquals(1, h.actions.get());
    }

    @Test
    void coalescerDelaysWithinMinInterval() {
        Harness h = new Harness();
        h.c.setVisible(true);
        h.c.changed();
        h.runQueued(); // first refresh at t=10000
        h.now.addAndGet(100);
        h.c.changed();
        assertEquals(400L, h.delays.get(h.delays.size() - 1));
        h.now.addAndGet(100_000);
        h.runQueued();
        h.now.addAndGet(100_000);
        h.c.changed();
        assertEquals(0L, h.delays.get(h.delays.size() - 1));
    }

    @Test
    void coalescerFirstRefreshIsImmediate() {
        Harness h = new Harness();
        h.c.setVisible(true);
        h.c.changed();
        assertEquals(0L, h.delays.get(0));
    }

    @Test
    void coalescerDisposedIgnoresEverything() {
        Harness h = new Harness();
        h.c.setVisible(true);
        h.c.changed();
        h.c.dispose();
        h.runQueued();
        h.c.changed();
        h.c.setVisible(true);
        assertEquals(0, h.actions.get());
        assertEquals(0, h.queued.size());
    }

    @Test
    void coalescerRunWithoutChangeIsNoOp() {
        Harness h = new Harness();
        h.c.setVisible(true);
        h.c.run();
        assertEquals(0, h.actions.get());
        assertEquals(0, h.c.refreshCount());
    }

    // ---- TimeLabels

    @Test
    void timeIsTimeOnlyForTodayAndDateTimeOtherwise() {
        long t = java.time.Instant.parse("2026-03-04T05:06:07Z").toEpochMilli();
        assertEquals("05:06:07", TimeLabels.time(t, ZoneOffset.UTC, true));
        assertEquals("2026-03-04 05:06:07", TimeLabels.time(t, ZoneOffset.UTC, false));
        assertEquals("07:06:07", TimeLabels.time(t, ZoneOffset.ofHours(2), true));
        assertEquals("", TimeLabels.time(Long.MAX_VALUE, ZoneOffset.UTC, true));
    }

    @Test
    void columnTextForNodes() {
        DayRecord d = new DayRecord(LocalDate.of(2026, 3, 4), ZoneOffset.UTC);
        long t = java.time.Instant.parse("2026-03-04T05:06:07Z").toEpochMilli();
        d.record(Fixtures.ref("a:b"), EntityType.FLOW_SERVICE, t);
        Node server = d.servers().iterator().next();
        Node entity = server.children().iterator().next().children().iterator().next();
        assertEquals("a:b", TimeLabels.column(entity, 0, ZoneOffset.UTC, true));
        assertEquals("flow service", TimeLabels.column(entity, 1, ZoneOffset.UTC, true));
        assertEquals("", TimeLabels.column(server, 1, ZoneOffset.UTC, true));
        assertEquals("05:06:07", TimeLabels.column(entity, 2, ZoneOffset.UTC, true));
        assertEquals("2026-03-04 05:06:07", TimeLabels.column(server, 3, ZoneOffset.UTC, false));
        assertEquals("", TimeLabels.column(entity, 9, ZoneOffset.UTC, true));
    }

    @Test
    void dayChoicesStartWithAutoAndMapBack() {
        List<LocalDate> days = List.of(LocalDate.of(2026, 3, 4), LocalDate.of(2026, 3, 3));
        List<String> items = TimeLabels.dayChoices(days);
        assertEquals(3, items.size());
        assertEquals(TimeLabels.AUTO_TODAY, items.get(0));
        assertEquals("2026-03-04 (Wed)", items.get(1));
        LocalDate today = LocalDate.of(2026, 3, 5);
        assertEquals(today, TimeLabels.dayAt(0, days, today));
        assertEquals(days.get(1), TimeLabels.dayAt(2, days, today));
        assertEquals(today, TimeLabels.dayAt(99, days, today));
        assertEquals(today, TimeLabels.dayAt(-1, days, today));
    }

    @Test
    void exportFileNames() {
        LocalDate a = LocalDate.of(2026, 3, 4);
        assertEquals("workaudit-2026-03-04.csv", TimeLabels.exportFileName(a, a));
        assertEquals("workaudit-2026-03-04_to_2026-03-06.csv", TimeLabels.exportFileName(a, a.plusDays(2)));
    }

    // ---- DayTreeModel

    private static DayRecord sample() {
        DayRecord d = new DayRecord(LocalDate.of(2026, 3, 4), ZoneOffset.UTC);
        d.record(Fixtures.ref("b:1", "P1", "z:last"), EntityType.UNKNOWN, 3000);
        d.record(Fixtures.ref("b:1", "P1", "a:first"), EntityType.UNKNOWN, 1000);
        d.record(Fixtures.ref("b:1", "P1", "m:mid"), EntityType.UNKNOWN, 2000);
        d.record(Fixtures.ref("b:1", "P0", "x:y"), EntityType.UNKNOWN, 9000);
        d.record(Fixtures.ref("a:2", "P9", "q:r"), EntityType.UNKNOWN, 500);
        return d;
    }

    private static List<String> names(Object[] nodes) {
        List<String> l = new ArrayList<>();
        for (Object o : nodes) {
            l.add(((Node) o).name());
        }
        return l;
    }

    @Test
    void treeSortsEveryLevelByName() {
        DayTreeModel m = new DayTreeModel(sample(), false, SortOrder.NAME_ASC);
        assertEquals(List.of("a:2", "b:1"), names(m.roots()));
        Node b = (Node) m.roots()[1];
        assertEquals(List.of("P0", "P1"), names(m.children(b)));
        Node p1 = (Node) m.children(b)[1];
        assertEquals(List.of("a:first", "m:mid", "z:last"), names(m.children(p1)));
        m.setOrder(SortOrder.NAME_DESC);
        assertEquals(List.of("b:1", "a:2"), names(m.roots()));
    }

    @Test
    void treeSortsByFirstAndLastEdit() {
        DayTreeModel m = new DayTreeModel(sample(), false, SortOrder.FIRST_EDIT_OLDEST);
        assertEquals(List.of("a:2", "b:1"), names(m.roots())); // a:2 first edit 500
        Node b = (Node) m.roots()[1];
        assertEquals(List.of("P1", "P0"), names(m.children(b))); // P1 first 1000, P0 first 9000
        m.setOrder(SortOrder.LAST_EDIT_NEWEST);
        assertEquals(List.of("b:1", "a:2"), names(m.roots()));
        Node b2 = (Node) m.roots()[0];
        assertEquals(List.of("P0", "P1"), names(m.children(b2))); // P0 last 9000
    }

    @Test
    void treeChildrenAreSortedLazily() {
        DayTreeModel m = new DayTreeModel(sample(), false, SortOrder.NAME_ASC);
        m.roots();
        assertEquals(0, m.sortedNodeCount());
        m.children((Node) m.roots()[0]);
        assertEquals(1, m.sortedNodeCount());
        m.children((Node) m.roots()[0]); // cached
        assertEquals(1, m.sortedNodeCount());
        m.setOrder(SortOrder.NAME_DESC);
        assertEquals(0, m.sortedNodeCount());
    }

    @Test
    void treeEntityHasNoChildrenAndEmptyDayIsEmpty() {
        DayTreeModel m = new DayTreeModel(sample(), true, null);
        assertEquals(SortOrder.DEFAULT, m.order());
        Node s = (Node) m.roots()[0];
        Node p = (Node) m.children(s)[0];
        Node e = (Node) m.children(p)[0];
        assertFalse(m.hasChildren(e));
        assertEquals(0, m.children(e).length);
        assertTrue(m.hasChildren(s));
        DayTreeModel empty = new DayTreeModel(new DayRecord(LocalDate.of(2026, 1, 1), ZoneOffset.UTC), true, null);
        assertTrue(empty.isEmpty());
        assertEquals(0, empty.roots().length);
    }

    @Test
    void treePathsSurviveANewSnapshot() {
        DayTreeModel m = new DayTreeModel(sample(), false, SortOrder.NAME_ASC);
        Node b = (Node) m.roots()[1];
        Node p1 = (Node) m.children(b)[1];
        String path = m.pathOf(p1);
        assertEquals("b:1" + DayTreeModel.SEP + "P1", path);
        DayTreeModel next = new DayTreeModel(sample(), false, SortOrder.NAME_ASC);
        Node found = next.find(path);
        assertNotNull(found);
        assertEquals("P1", found.name());
        assertNull(next.find("nope"));
        assertNull(next.find("b:1" + DayTreeModel.SEP + "nope"));
    }
}
