/*
 * Copyright (c) 2023 Łukasz Pęgiel (VerticalTabs, MIT License)
 * Copyright (c) 2026 am93
 *
 * The technique (private directory, temp file with CREATE_NEW semantics and owner-only mode, force, atomic move with
 * fallback, POSIX permission helpers) is adapted from VerticalTabs' StateFileStore; the code is rewritten for byte
 * arrays and NOFOLLOW_LINKS reads. See NOTICE.
 */
package org.brlog.workaudit.store;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

/** Owner-only, atomic, symlink-safe file helpers. On non-POSIX file systems (Windows) the profile ACL applies. */
final class PrivateFiles {
    private static final Set<PosixFilePermission> OWNER_DIR = PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> OWNER_FILE = PosixFilePermissions.fromString("rw-------");

    private PrivateFiles() {
    }

    /** Creates the directory (and missing parents); new ones are owner-only (700) where POSIX is supported. */
    static void createPrivateDirectories(Path dir) throws IOException {
        if (Files.isDirectory(dir)) {
            return;
        }
        try {
            FileAttribute<Set<PosixFilePermission>> attr = PosixFilePermissions.asFileAttribute(OWNER_DIR);
            Files.createDirectories(dir, attr);
        } catch (UnsupportedOperationException e) {
            Files.createDirectories(dir);
        }
    }

    /** Best effort chmod 700 / 600 where POSIX permissions are supported. */
    static void restrictToOwner(Path p) {
        try {
            Files.setPosixFilePermissions(p, Files.isDirectory(p) ? OWNER_DIR : OWNER_FILE);
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            // not POSIX or not ours: best effort only
        }
    }

    /**
     * Writes {@code bytes} to a uniquely named temp file next to {@code target} (random name, CREATE_NEW, mode 600 on
     * POSIX, never follows a planted symlink), forces it to disk and renames it over the target.
     */
    static void writeAtomically(Path target, byte[] bytes) throws IOException {
        Path parent = target.toAbsolutePath().getParent();
        Path tmp = Files.createTempFile(parent, target.getFileName().toString() + ".", ".tmp");
        boolean moved = false;
        try {
            try (FileChannel ch = FileChannel.open(tmp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING,
                    LinkOption.NOFOLLOW_LINKS)) {
                ByteBuffer buf = ByteBuffer.wrap(bytes);
                while (buf.hasRemaining()) {
                    ch.write(buf);
                }
                ch.force(true);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) {
                Files.deleteIfExists(tmp);
            }
        }
    }

    /**
     * Reads a regular file without following symlinks. Anything that is not a regular file and files larger than
     * {@code max} are reported as {@link CorruptDayFileException}; a plain {@link IOException} (locked file, access
     * denied by an antivirus scanner, ...) is transient and says nothing about the content.
     */
    static byte[] readBounded(Path file, long max) throws IOException, CorruptDayFileException {
        BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!a.isRegularFile()) {
            throw new CorruptDayFileException("not a regular file");
        }
        if (a.size() > max) {
            throw new CorruptDayFileException("file too large");
        }
        try (SeekableByteChannel ch = Files.newByteChannel(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            long size = ch.size();
            if (size > max) {
                throw new CorruptDayFileException("file too large");
            }
            ByteBuffer buf = ByteBuffer.allocate((int) size);
            while (buf.hasRemaining()) {
                if (ch.read(buf) < 0) {
                    break;
                }
            }
            if (buf.hasRemaining()) {
                throw new IOException("file shrank while reading");
            }
            return buf.array();
        }
    }
}
