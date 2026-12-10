package org.brlog.workaudit.store;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.brlog.workaudit.metrics.Metrics;
import org.brlog.workaudit.model.DayRecord;
import org.brlog.workaudit.settings.Retention;

/**
 * One small file per day ({@code day-yyyy-MM-dd.smd}) in a directory (the bundle's state location in production, a
 * temporary directory in tests). The file name is the authority for the date. Files are owner-only, written
 * atomically, and never followed through symlinks. A corrupt file is moved to {@code <name>.bad} (at most
 * {@link #MAX_BAD_FILES} copies are kept) and treated as missing: nothing here ever throws on bad content.
 */
public final class DayStore {
    public static final String PREFIX = "day-";
    public static final String SUFFIX = ".smd";
    public static final String BAD_SUFFIX = ".bad";
    public static final int MAX_BAD_FILES = 10;
    /** Temp files older than this are leftovers of a crash. */
    private static final long STALE_TMP_SECONDS = 3600;

    private final Path dir;
    private final StoreLog log;
    private final Metrics metrics;

    public DayStore(Path dir, StoreLog log, Metrics metrics) {
        this.dir = dir;
        this.log = log == null ? StoreLog.NONE : log;
        this.metrics = metrics == null ? new Metrics() : metrics;
    }

    public Path directory() {
        return dir;
    }

    public static String fileName(LocalDate day) {
        return PREFIX + day + SUFFIX;
    }

    /** @return the date encoded in {@code fileName}, or null when it is not a day file name */
    static LocalDate parseFileName(String fileName) {
        if (!fileName.startsWith(PREFIX) || !fileName.endsWith(SUFFIX)) {
            return null;
        }
        String d = fileName.substring(PREFIX.length(), fileName.length() - SUFFIX.length());
        if (d.length() != 10) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(d);
            return fileName(date).equals(fileName) ? date : null;
        } catch (DateTimeException e) {
            return null;
        }
    }

    private Path path(LocalDate day) {
        return dir.resolve(fileName(day));
    }

    /** @return the days that have a (regular) file, ascending */
    public List<LocalDate> listDays() {
        List<LocalDate> days = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return days;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, PREFIX + "*" + SUFFIX)) {
            for (Path p : ds) {
                LocalDate d = parseFileName(p.getFileName().toString());
                if (d != null && isRegular(p)) {
                    days.add(d);
                }
            }
        } catch (IOException | RuntimeException e) {
            log.log("WorkAudit: cannot list the day files", e);
        }
        Collections.sort(days);
        return days;
    }

    private static boolean isRegular(Path p) {
        try {
            return Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile();
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * @return the stored day, or empty when there is no file or its CONTENT was corrupt (then it is quarantined as
     *         {@code .bad})
     * @throws IOException when the file cannot be read right now (locked, access denied, ...): the file is left
     *         untouched because a transient error says nothing about its content; the caller must retry later and
     *         must not treat the day as empty
     */
    public Optional<DayRecord> load(LocalDate day) throws IOException {
        Path p = path(day);
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        try {
            byte[] bytes = PrivateFiles.readBounded(p, DayFileCodec.MAX_FILE_BYTES);
            DayRecord r = DayFileCodec.decode(bytes, day);
            metrics.load();
            return Optional.of(r);
        } catch (CorruptDayFileException | RuntimeException e) {
            metrics.corruptFile();
            log.log("WorkAudit: day file " + p.getFileName() + " is unreadable, kept as .bad", e);
            quarantine(p);
            return Optional.empty();
        }
    }

    private void quarantine(Path p) {
        try {
            Path bad = p.resolveSibling(p.getFileName() + BAD_SUFFIX);
            Files.move(p, bad, StandardCopyOption.REPLACE_EXISTING);
            PrivateFiles.restrictToOwner(bad);
            trimBadFiles();
        } catch (IOException | RuntimeException e) {
            log.log("WorkAudit: cannot quarantine a corrupt day file", e);
        }
    }

    private void trimBadFiles() {
        List<Path> bad = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*" + BAD_SUFFIX)) {
            for (Path p : ds) {
                bad.add(p);
            }
        } catch (IOException e) {
            return;
        }
        if (bad.size() <= MAX_BAD_FILES) {
            return;
        }
        bad.sort((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()));
        for (int i = 0; i < bad.size() - MAX_BAD_FILES; i++) {
            try {
                Files.deleteIfExists(bad.get(i));
            } catch (IOException e) {
                // best effort
            }
        }
    }

    /** Writes the day (an empty day deletes its file). */
    public void save(DayRecord day) throws IOException {
        if (day.isEmpty()) {
            delete(day.date());
            return;
        }
        byte[] bytes = DayFileCodec.encode(day);
        if (bytes.length > DayFileCodec.MAX_FILE_BYTES) {
            throw new IOException("day file would exceed " + DayFileCodec.MAX_FILE_BYTES + " bytes");
        }
        long t0 = System.nanoTime();
        PrivateFiles.createPrivateDirectories(dir);
        PrivateFiles.writeAtomically(path(day.date()), bytes);
        metrics.write(System.nanoTime() - t0, bytes.length);
    }

    /** @return true when a file was deleted */
    public boolean delete(LocalDate day) {
        try {
            return Files.deleteIfExists(path(day));
        } catch (IOException e) {
            log.log("WorkAudit: cannot delete a day file", e);
            return false;
        }
    }

    /** Deletes all day files (not the .bad copies); @return the number deleted */
    public int deleteAll() {
        int n = 0;
        for (LocalDate d : listDays()) {
            if (delete(d)) {
                n++;
            }
        }
        return n;
    }

    /**
     * Retention: keeps the last {@code retentionDays} days up to and including {@code today}; older day files are
     * deleted. Files dated after today (clock moved back, other time zone) are kept.
     *
     * @return the number of files deleted
     */
    public int prune(LocalDate today, int retentionDays) {
        LocalDate oldest = Retention.oldestKept(today, retentionDays);
        int n = 0;
        for (LocalDate d : listDays()) {
            if (d.isBefore(oldest) && delete(d)) {
                n++;
            }
        }
        if (n > 0) {
            metrics.pruned(n);
        }
        return n;
    }

    /** Deletes {@code *.tmp} files of crashed writes that are older than an hour. */
    public int cleanStaleTempFiles(Instant now) {
        int n = 0;
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, PREFIX + "*.tmp")) {
            for (Path p : ds) {
                try {
                    BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class,
                            LinkOption.NOFOLLOW_LINKS);
                    if (a.isRegularFile() && a.lastModifiedTime().toInstant().plusSeconds(STALE_TMP_SECONDS).isBefore(now)
                            && Files.deleteIfExists(p)) {
                        n++;
                    }
                } catch (IOException e) {
                    // skip
                }
            }
        } catch (IOException e) {
            log.log("WorkAudit: cannot clean temporary files", e);
        }
        return n;
    }
}
