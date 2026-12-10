package org.brlog.workaudit.tests;

import static org.brlog.workaudit.tests.Fixtures.ref;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.brlog.workaudit.metrics.Metrics;
import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.model.EntityRef;
import org.brlog.workaudit.model.EntityType;
import org.brlog.workaudit.model.Node;
import org.brlog.workaudit.store.CorruptDayFileException;
import org.brlog.workaudit.store.DayFileCodec;
import org.brlog.workaudit.store.DayStore;
import org.brlog.workaudit.store.PersistCoordinator;
import org.brlog.workaudit.store.StoreLog;
import org.brlog.workaudit.tracking.EditRecorder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StoreTest {
    private static final LocalDate D = LocalDate.of(2026, 12, 10);
    private static final ZoneId LJ = ZoneId.of("Europe/Ljubljana");

    @TempDir
    Path tmp;

    private static DayRecord sample() {
        DayRecord d = new DayRecord(D, LJ);
        d.record(ref("a.b:c"), EntityType.FLOW_SERVICE, 1_000, 2_000);
        d.record(ref("a.b:d"), EntityType.UNKNOWN, 1_500);
        d.record(ref("s2:5555", "Pkg Two", "x.y:z"), EntityType.DOCUMENT_TYPE, 3_000, 4_000);
        return d;
    }

    private static void assertSameContent(DayRecord x, DayRecord y) {
        assertEquals(x.date(), y.date());
        assertEquals(x.zone(), y.zone());
        assertEquals(x.entityCount(), y.entityCount());
        x.forEachEntity((r, n) -> {
            Node m = y.server(r.server()).child(r.pkg()).child(r.entity());
            assertEquals(n.firstEdit(), m.firstEdit());
            assertEquals(n.lastEdit(), m.lastEdit());
            assertEquals(n.type(), m.type());
        });
    }

    // ---- codec ----

    @Test
    void codecRoundTrip() throws Exception {
        DayRecord d = sample();
        assertSameContent(d, DayFileCodec.decode(DayFileCodec.encode(d), D));
    }

    @Test
    void codecEscapesTabsNewlinesPercentAndControls() throws Exception {
        DayRecord d = new DayRecord(D, LJ);
        d.record(ref("na\tme%41\nx\u0001"), EntityType.UNKNOWN, 5);
        byte[] bytes = DayFileCodec.encode(d);
        String text = new String(bytes, StandardCharsets.UTF_8);
        assertEquals(1, text.lines().filter(l -> l.startsWith("E\t")).count());
        assertSameContent(d, DayFileCodec.decode(bytes, D));
    }

    @Test
    void codecKeepsUnicode() throws Exception {
        DayRecord d = new DayRecord(D, LJ);
        d.record(ref("srv:1", "Paket čšž", "ns:über €"), EntityType.UNKNOWN, 5);
        assertSameContent(d, DayFileCodec.decode(DayFileCodec.encode(d), D));
    }

    private static CorruptDayFileException corrupt(String text) {
        return assertThrows(CorruptDayFileException.class,
                () -> DayFileCodec.decode(text.getBytes(StandardCharsets.UTF_8), D));
    }

    private static final String HEAD = "WORKAUDIT-DAY\t1\nDATE\t2026-12-10\nZONE\tUTC\n";

    @Test
    void codecAcceptsAMinimalValidFile() throws Exception {
        DayRecord d = DayFileCodec.decode((HEAD + "S\ts:1\nP\tp\nE\te\tflow service\t1\t2\nEND\t1\n")
                .getBytes(StandardCharsets.UTF_8), D);
        assertEquals(1, d.entityCount());
    }

    @Test
    void codecRejectsStructuralDamage() {
        corrupt("");
        corrupt("garbage\n");
        corrupt("WORKAUDIT-DAY\t2\nDATE\t2026-12-10\nZONE\tUTC\nEND\t0\n");
        corrupt(HEAD); // no END (truncated)
        corrupt(HEAD + "END\t0"); // no final line end
        corrupt(HEAD + "S\ts:1\nP\tp\nE\te\tt\t1\t2\nEND\t2\n"); // count mismatch
        corrupt(HEAD + "P\tp\nEND\t0\n"); // package without server
        corrupt(HEAD + "S\ts:1\nE\te\tt\t1\t2\nEND\t1\n"); // entity without package
        corrupt(HEAD + "S\ts:1\nP\tp\nE\te\tt\t1\t2\nEND\t1\nS\tx\n"); // data after END
        corrupt(HEAD + "X\ty\nEND\t0\n"); // unknown line
        corrupt(HEAD + "S\ts:1\nS\ts:1\nEND\t0\n"); // duplicate server
        corrupt(HEAD + "S\ts:1\nP\tp\nP\tp\nEND\t0\n"); // duplicate package
        corrupt(HEAD + "S\ts:1\nP\tp\nE\te\tt\t1\t2\nE\te\tt\t1\t2\nEND\t2\n"); // duplicate entity
    }

    @Test
    void codecRejectsBadValues() {
        corrupt("WORKAUDIT-DAY\t1\nDATE\t2026-13-45\nZONE\tUTC\nEND\t0\n");
        corrupt("WORKAUDIT-DAY\t1\nDATE\t2026-12-09\nZONE\tUTC\nEND\t0\n"); // not the expected day
        corrupt(HEAD + "S\ts:1\nP\tp\nE\te\tt\t5\t2\nEND\t1\n"); // first after last
        corrupt(HEAD + "S\ts:1\nP\tp\nE\te\tt\t-1\t2\nEND\t1\n");
        corrupt(HEAD + "S\ts:1\nP\tp\nE\te\tt\t1\tabc\nEND\t1\n");
        corrupt(HEAD + "S\ts:1\nP\tp\nE\te\tt\t1\t99999999999999\nEND\t1\n");
        corrupt(HEAD + "S\ts:1\nP\tp\nE\te\tt\t1\nEND\t1\n"); // too few fields
        corrupt(HEAD + "S\ts:1\nP\tp\nE\t\tt\t1\t2\nEND\t1\n"); // empty entity name
        corrupt(HEAD + "S\ts:1\nP\tp\nE\t%zz\tt\t1\t2\nEND\t1\n"); // bad escape
        corrupt(HEAD + "S\ts:1\nP\tp\nE\t%4\tt\t1\t2\nEND\t1\n"); // truncated escape
        corrupt(HEAD + "S\t" + "s".repeat(EntityRef.MAX_SERVER + 1) + "\nEND\t0\n"); // too long
        corrupt(HEAD + "S\ts\nP\tp\nE\te\tt\t1\t2" + "x".repeat(DayFileCodec.MAX_LINE_CHARS) + "\nEND\t1\n");
    }

    @Test
    void codecRejectsInvalidUtf8AndOversize() {
        byte[] bad = (HEAD + "S\ts\nP\tp\nE\te\tt\t1\t2\nEND\t1\n").getBytes(StandardCharsets.UTF_8);
        bad[HEAD.length() + 2] = (byte) 0xC3; // lone lead byte
        assertThrows(CorruptDayFileException.class, () -> DayFileCodec.decode(bad, D));
        assertThrows(CorruptDayFileException.class, () -> DayFileCodec.decode(new byte[DayFileCodec.MAX_FILE_BYTES + 1], D));
    }

    @Test
    void codecRejectsMoreThanTheEntityCap() {
        StringBuilder sb = new StringBuilder(HEAD).append("S\ts:1\nP\tp\n");
        for (int i = 0; i <= DayRecord.MAX_ENTITIES; i++) {
            sb.append("E\te").append(i).append("\tt\t1\t2\n");
        }
        sb.append("END\t").append(DayRecord.MAX_ENTITIES + 1).append('\n');
        corrupt(sb.toString());
    }

    @Test
    void unknownZoneFallsBackAndInvalidTypeBecomesUnknown() throws Exception {
        DayRecord d = DayFileCodec.decode(("WORKAUDIT-DAY\t1\nDATE\t2026-12-10\nZONE\tMars/Olympus\n"
                + "S\ts:1\nP\tp\nE\te\tbad,type\t1\t2\nEND\t1\n").getBytes(StandardCharsets.UTF_8), D);
        assertEquals(ZoneId.systemDefault(), d.zone());
        assertTrue(d.server("s:1").child("p").child("e").type().isUnknown());
    }

    // ---- store ----

    private DayStore store(Metrics m) {
        return new DayStore(tmp.resolve("state"), StoreLog.NONE, m);
    }

    @Test
    void saveLoadAndList() throws Exception {
        DayStore s = store(new Metrics());
        assertTrue(s.listDays().isEmpty());
        s.save(sample());
        DayRecord other = new DayRecord(D.minusDays(3), LJ);
        other.record(ref("x"), EntityType.UNKNOWN, 1);
        s.save(other);
        assertEquals(List.of(D.minusDays(3), D), s.listDays());
        assertSameContent(sample(), s.load(D).orElseThrow());
        assertTrue(s.load(D.plusDays(1)).isEmpty());
    }

    @Test
    void filesAndDirectoryAreOwnerOnlyOnPosix() throws Exception {
        if (!Files.getFileStore(tmp).supportsFileAttributeView("posix")) {
            return;
        }
        DayStore s = store(new Metrics());
        s.save(sample());
        assertEquals(PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(s.directory()));
        Set<PosixFilePermission> p = Files.getPosixFilePermissions(s.directory().resolve(DayStore.fileName(D)));
        assertEquals(PosixFilePermissions.fromString("rw-------"), p);
    }

    @Test
    void writeLeavesNoTempFileAndOverwritesAtomically() throws Exception {
        DayStore s = store(new Metrics());
        s.save(sample());
        DayRecord changed = sample();
        changed.record(ref("later"), EntityType.UNKNOWN, 9_000);
        s.save(changed);
        try (var st = Files.list(s.directory())) {
            assertEquals(List.of(DayStore.fileName(D)), st.map(p -> p.getFileName().toString()).toList());
        }
        assertEquals(4, s.load(D).orElseThrow().entityCount());
    }

    @Test
    void savingAnEmptyDayDeletesTheFile() throws Exception {
        DayStore s = store(new Metrics());
        s.save(sample());
        s.save(new DayRecord(D, LJ));
        assertTrue(s.listDays().isEmpty());
    }

    @Test
    void corruptFileIsQuarantinedAsBadAndTreatedAsMissing() throws Exception {
        Metrics m = new Metrics();
        List<String> logged = new ArrayList<>();
        DayStore s = new DayStore(tmp.resolve("state"), (msg, c) -> logged.add(msg), m);
        s.save(sample());
        Path f = s.directory().resolve(DayStore.fileName(D));
        Files.write(f, "WORKAUDIT-DAY\t1\nrubbish".getBytes(StandardCharsets.UTF_8));
        assertEquals(Optional.empty(), s.load(D));
        assertFalse(Files.exists(f));
        assertTrue(Files.exists(s.directory().resolve(DayStore.fileName(D) + ".bad")));
        assertEquals(1, m.corruptFileCount());
        assertEquals(1, logged.size());
        assertFalse(logged.get(0).contains("rubbish"));
        assertTrue(s.listDays().isEmpty());
    }

    @Test
    void badCopiesAreBounded() throws Exception {
        DayStore s = store(new Metrics());
        PersistDirs.mk(s.directory());
        for (int i = 0; i < DayStore.MAX_BAD_FILES + 5; i++) {
            LocalDate d = D.minusDays(i);
            Files.write(s.directory().resolve(DayStore.fileName(d)), new byte[] { 1, 2, 3 });
            s.load(d);
        }
        try (var st = Files.list(s.directory())) {
            assertEquals(DayStore.MAX_BAD_FILES, st.filter(p -> p.toString().endsWith(".bad")).count());
        }
    }

    @Test
    void oversizedFileIsRejectedWithoutReadingIt() throws Exception {
        DayStore s = store(new Metrics());
        PersistDirs.mk(s.directory());
        Path f = s.directory().resolve(DayStore.fileName(D));
        try (var ch = Files.newByteChannel(f, java.nio.file.StandardOpenOption.CREATE_NEW,
                java.nio.file.StandardOpenOption.WRITE)) {
            ch.position(DayFileCodec.MAX_FILE_BYTES + 10L);
            ch.write(java.nio.ByteBuffer.wrap(new byte[] { 0 }));
        }
        assertTrue(s.load(D).isEmpty());
        assertTrue(Files.exists(s.directory().resolve(DayStore.fileName(D) + ".bad")));
    }

    @Test
    void symlinkedDayFileIsNotFollowed() throws Exception {
        DayStore s = store(new Metrics());
        PersistDirs.mk(s.directory());
        Path real = tmp.resolve("real.smd");
        Files.write(real, DayFileCodec.encode(sample()));
        Path link = s.directory().resolve(DayStore.fileName(D));
        try {
            Files.createSymbolicLink(link, real);
        } catch (UnsupportedOperationException | IOException e) {
            return; // no symlinks here (Windows without privilege)
        }
        assertTrue(s.listDays().isEmpty(), "a symlink is not a regular day file");
        assertTrue(s.load(D).isEmpty());
        assertTrue(Files.exists(real), "the target of the link is untouched");
    }

    @Test
    void foreignFilesAreIgnored() throws Exception {
        DayStore s = store(new Metrics());
        PersistDirs.mk(s.directory());
        Files.write(s.directory().resolve("day-2026-12-10.smd.tmp"), new byte[] { 1 });
        Files.write(s.directory().resolve("day-2026-13-10.smd"), new byte[] { 1 });
        Files.write(s.directory().resolve("day-26-1-1.smd"), new byte[] { 1 });
        Files.write(s.directory().resolve("notes.txt"), new byte[] { 1 });
        assertTrue(s.listDays().isEmpty());
    }

    @Test
    void retentionKeepsTheLastNDaysIncludingToday() throws Exception {
        DayStore s = store(new Metrics());
        LocalDate today = LocalDate.of(2026, 12, 10);
        for (int i = 0; i < 10; i++) {
            DayRecord d = new DayRecord(today.minusDays(i), LJ);
            d.record(ref("x"), EntityType.UNKNOWN, 1);
            s.save(d);
        }
        DayRecord future = new DayRecord(today.plusDays(2), LJ);
        future.record(ref("x"), EntityType.UNKNOWN, 1);
        s.save(future);
        assertEquals(5, s.prune(today, 5));
        List<LocalDate> left = s.listDays();
        assertEquals(today.minusDays(4), left.get(0));
        assertEquals(today.plusDays(2), left.get(left.size() - 1));
        assertEquals(6, left.size());
        assertEquals(0, s.prune(today, 5));
    }

    @Test
    void retentionOfOneKeepsOnlyToday() throws Exception {
        DayStore s = store(new Metrics());
        for (int i = 0; i < 3; i++) {
            DayRecord d = new DayRecord(D.minusDays(i), LJ);
            d.record(ref("x"), EntityType.UNKNOWN, 1);
            s.save(d);
        }
        s.prune(D, 1);
        assertEquals(List.of(D), s.listDays());
    }

    @Test
    void deleteAndDeleteAll() throws Exception {
        DayStore s = store(new Metrics());
        s.save(sample());
        assertTrue(s.delete(D));
        assertFalse(s.delete(D));
        s.save(sample());
        assertEquals(1, s.deleteAll());
    }

    @Test
    void staleTempFilesAreCleaned() throws Exception {
        DayStore s = store(new Metrics());
        PersistDirs.mk(s.directory());
        Path t = s.directory().resolve("day-2026-12-10.smd.1.tmp");
        Files.write(t, new byte[] { 1 });
        assertEquals(0, s.cleanStaleTempFiles(Instant.now()));
        assertEquals(1, s.cleanStaleTempFiles(Instant.now().plus(2, ChronoUnit.HOURS)));
        assertFalse(Files.exists(t));
    }

    @Test
    void storeMetricsCountWrites() throws Exception {
        Metrics m = new Metrics();
        DayStore s = store(m);
        s.save(sample());
        assertEquals(1, m.writeCount());
        assertTrue(m.writeBytesTotal() > 0);
    }

    @Test
    void encodedFileIsPlainUtf8Text() {
        String text = new String(DayFileCodec.encode(sample()), StandardCharsets.UTF_8);
        assertTrue(text.startsWith("WORKAUDIT-DAY\t1\nDATE\t2026-12-10\nZONE\tEurope/Ljubljana\n"));
        assertTrue(text.endsWith("END\t3\n"));
        assertArrayEquals(DayFileCodec.encode(sample()), DayFileCodec.encode(sample()));
    }

    // ---- coordinator ----

    private static final class PersistDirs {
        static void mk(Path dir) throws IOException {
            Files.createDirectories(dir);
        }
    }

    private PersistCoordinator coordinator(EditRecorder rec, DayStore st, Metrics m, int retention) {
        return new PersistCoordinator(rec, st, m, Fixtures.clock("2026-12-10T12:00:00Z", ZoneId.of("UTC")),
                () -> retention, StoreLog.NONE);
    }

    @Test
    void flushMergesTheStoredDayBeforeWritingSoNothingIsLost() throws Exception {
        Metrics m = new Metrics();
        DayStore st = store(m);
        DayRecord stored = new DayRecord(D, ZoneId.of("UTC"));
        stored.record(ref("before-restart"), EntityType.UNKNOWN, 100);
        st.save(stored);
        EditRecorder rec = new EditRecorder(Fixtures.clock("2026-12-10T12:00:00Z", ZoneId.of("UTC")));
        rec.recordSave(ref("after-restart"), EntityType.UNKNOWN);
        PersistCoordinator pc = coordinator(rec, st, m, 30);
        assertEquals(1, pc.flush());
        assertEquals(2, st.load(D).orElseThrow().entityCount());
        assertEquals(0, pc.flush());
    }

    @Test
    void failedWriteIsRetriedOnTheNextFlush() throws Exception {
        Metrics m = new Metrics();
        Path blocker = tmp.resolve("blocked");
        Files.write(blocker, new byte[] { 1 }); // a file where the state directory should be
        DayStore st = new DayStore(blocker.resolve("sub"), StoreLog.NONE, m);
        EditRecorder rec = new EditRecorder(Fixtures.clock("2026-12-10T12:00:00Z", ZoneId.of("UTC")));
        rec.recordSave(ref("x"), EntityType.UNKNOWN);
        PersistCoordinator pc = coordinator(rec, st, m, 30);
        assertEquals(0, pc.flush());
        assertEquals(1, m.writeFailureCount());
        assertTrue(rec.hasDirty());
    }

    @Test
    void flushAppliesRetention() throws Exception {
        Metrics m = new Metrics();
        DayStore st = store(m);
        for (int i = 0; i < 5; i++) {
            DayRecord d = new DayRecord(D.minusDays(i * 10L), ZoneId.of("UTC"));
            d.record(ref("x"), EntityType.UNKNOWN, 1);
            st.save(d);
        }
        EditRecorder rec = new EditRecorder(Fixtures.clock("2026-12-10T12:00:00Z", ZoneId.of("UTC")));
        PersistCoordinator pc = coordinator(rec, st, m, 15);
        pc.flush();
        assertEquals(List.of(D.minusDays(10), D), st.listDays());
        assertEquals(3, m.prunedDayCount());
    }

    @Test
    void readUsesMemoryForRecordedDaysAndTheFileForOthers() throws Exception {
        Metrics m = new Metrics();
        DayStore st = store(m);
        DayRecord old = new DayRecord(D.minusDays(1), ZoneId.of("UTC"));
        old.record(ref("old"), EntityType.UNKNOWN, 1);
        st.save(old);
        EditRecorder rec = new EditRecorder(Fixtures.clock("2026-12-10T12:00:00Z", ZoneId.of("UTC")));
        rec.recordSave(ref("today"), EntityType.UNKNOWN);
        PersistCoordinator pc = coordinator(rec, st, m, 30);
        assertEquals(1, pc.read(D).entityCount());
        assertEquals(1, pc.read(D.minusDays(1)).entityCount());
        assertEquals(null, pc.read(D.minusDays(5)));
        assertEquals(List.of(D, D.minusDays(1)), pc.days());
        assertEquals(1, rec.days().size(), "past days read for display are not retained in memory");
    }

    @Test
    void clearDayAndClearAllRemoveMemoryAndFiles() throws Exception {
        Metrics m = new Metrics();
        DayStore st = store(m);
        EditRecorder rec = new EditRecorder(Fixtures.clock("2026-12-10T12:00:00Z", ZoneId.of("UTC")));
        rec.recordSave(ref("today"), EntityType.UNKNOWN);
        PersistCoordinator pc = coordinator(rec, st, m, 30);
        pc.flush();
        assertEquals(List.of(D), st.listDays());
        pc.clearDay(D);
        assertTrue(st.listDays().isEmpty());
        assertTrue(pc.days().isEmpty());
        rec.recordSave(ref("again"), EntityType.UNKNOWN);
        pc.flush();
        assertEquals(1, pc.read(D).entityCount());
        pc.clearAll();
        assertTrue(st.listDays().isEmpty());
        assertTrue(rec.days().isEmpty());
    }

    @Test
    void unreadableFileIsNeitherQuarantinedNorOverwritten() throws Exception {
        if (!Files.getFileStore(tmp).supportsFileAttributeView("posix")) {
            return;
        }
        Metrics m = new Metrics();
        DayStore st = store(m);
        DayRecord stored = new DayRecord(D, ZoneId.of("UTC"));
        stored.record(ref("before"), EntityType.UNKNOWN, 100);
        st.save(stored);
        Path f = st.directory().resolve(DayStore.fileName(D));
        Files.setPosixFilePermissions(f, Set.of());
        if (Files.isReadable(f)) {
            Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rw-------"));
            return; // running as root: cannot simulate a locked file
        }
        try {
            EditRecorder rec = new EditRecorder(Fixtures.clock("2026-12-10T12:00:00Z", ZoneId.of("UTC")));
            rec.recordSave(ref("after"), EntityType.UNKNOWN);
            PersistCoordinator pc = coordinator(rec, st, m, 30);
            assertEquals(0, pc.flush());
            assertTrue(Files.exists(f));
            assertFalse(Files.exists(f.resolveSibling(f.getFileName() + ".bad")));
            assertTrue(rec.hasDirty());
            assertEquals(1, m.loadUnavailableCount());
            assertEquals(0, m.corruptFileCount());
            assertEquals(null, pc.read(D));
        } finally {
            Files.setPosixFilePermissions(f, PosixFilePermissions.fromString("rw-------"));
        }
        EditRecorder rec2 = new EditRecorder(Fixtures.clock("2026-12-10T12:00:00Z", ZoneId.of("UTC")));
        rec2.recordSave(ref("after"), EntityType.UNKNOWN);
        assertEquals(1, coordinator(rec2, st, m, 30).flush());
        assertEquals(2, st.load(D).orElseThrow().entityCount());
    }
}
