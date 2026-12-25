/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import rife.engine.exceptions.MultipartInvalidUploadDirectoryException;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Gives each process its own directory inside an upload directory, with a file
 * that stays locked for as long as the process runs. The operating system
 * releases that lock however the process ends, which is how the uploads that a
 * killed process left can be told from the ones that are still in use.
 */
final class UploadDirectories {
    static final String LOCK_FILE = "lock";

    private static final String PROCESS_PROPERTY = "rife.engine.uploads.process";
    private static final Pattern NAME = Pattern.compile("[0-9a-f]{32}-[0-9a-f]{32}");
    private static final String FILE_PREFIX = "upl";
    private static final String FILE_SUFFIX = ".tmp";
    private static final int ATTEMPTS = 10;

    private static final int SETGID = 02000;
    private static final int READABLE = 0755;
    private static final int READABLE_BY_OTHERS = 0005;
    private static final int PRIVATE = 0700;

    // the channels are kept, since closing one releases its lock
    record Owned(Path directory, FileChannel channel) {
        void close() {
            if (channel != null) {
                try {
                    channel.close();
                } catch (IOException e) {
                    // the lock is gone with the file that it was on
                }
            }
        }

        boolean isUsable() {
            return Files.isRegularFile(directory.resolve(LOCK_FILE), LinkOption.NOFOLLOW_LINKS);
        }
    }

    static final Map<Path, Owned> OWNED = new ConcurrentHashMap<>();
    private static final Set<Path> CLEANED = ConcurrentHashMap.newKeySet();

    private UploadDirectories() {
    }

    static File createFile(Path uploads)
    throws IOException {
        return File.createTempFile(FILE_PREFIX, FILE_SUFFIX, owned(uploads.toAbsolutePath().normalize()).toFile());
    }

    private static Path owned(Path uploads)
    throws IOException {
        var owned = OWNED.get(uploads);
        // something that cleans up temporary directories can have removed it
        if (null == owned || !owned.isUsable()) {
            synchronized (UploadDirectories.class) {
                owned = OWNED.get(uploads);
                if (null == owned || !owned.isUsable()) {
                    createUploads(uploads);
                    // not only the one that's replaced, since each keeps a file open
                    OWNED.values().removeIf(gone -> {
                        if (gone.isUsable()) {
                            return false;
                        }
                        gone.close();
                        return true;
                    });
                    OWNED.put(uploads, owned = create(uploads));
                }
            }
        }
        return owned.directory();
    }

    private static void createUploads(Path uploads) {
        if (!Files.exists(uploads)) {
            var parent = uploads.getParent();
            if (parent != null) {
                parent.toFile().mkdirs();
            }
            try {
                createPrivateDirectory(uploads);
            } catch (IOException e) {
                // another request can have created it, which is checked below
            }
        }

        if (!Files.isDirectory(uploads) || !uploads.toFile().canWrite()) {
            throw new MultipartInvalidUploadDirectoryException(uploads.toFile());
        }
    }

    // the files keep their usual permissions, since those stay with a file that
    // the application moves or copies
    private static void createPrivateDirectory(Path directory)
    throws IOException {
        try {
            Files.createDirectory(directory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (UnsupportedOperationException e) {
            Files.createDirectory(directory);
        }
    }

    // an upload directory that others can read stays that way, for instance for a
    // virus scanner that runs as another user, but only the application writes
    private static void shareLikeParent(Path directory) {
        var parent = directory.getParent();
        try {
            var mode = ((Integer) Files.getAttribute(parent, "unix:mode") & (SETGID | READABLE)) | PRIVATE;
            // Linux gives it the group of the process instead
            var group = Files.readAttributes(parent, PosixFileAttributes.class).group();
            if (!group.equals(Files.readAttributes(directory, PosixFileAttributes.class).group())) {
                try {
                    Files.getFileAttributeView(directory, PosixFileAttributeView.class).setGroup(group);
                } catch (IOException e) {
                    // the application isn't in that group
                    mode &= PRIVATE | READABLE_BY_OTHERS;
                }
            }
            // with the bit that also gives the files that group
            Files.setAttribute(directory, "unix:mode", mode);
        } catch (IOException | RuntimeException e) {
            // it stays private, and Windows gives it the access of its parent
        }
    }

    private static Owned create(Path uploads)
    throws IOException {
        for (var i = 0; i < ATTEMPTS; i++) {
            var directory = uploads.resolve(processId() + "-" + id());
            createPrivateDirectory(directory);
            shareLikeParent(directory);
            var file = directory.resolve(LOCK_FILE);
            var channel = FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                // another process that starts can clean this up before it's locked
                if (channel.tryLock() != null && Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                    return new Owned(directory, channel);
                }
            } catch (IOException e) {
                // without locks, nothing can be cleaned up later either
                channel.close();
                return new Owned(directory, null);
            }
            channel.close();
        }
        throw new IOException("Unable to lock a directory for the uploads in '" + uploads + "'.");
    }

    private static String id() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    // each web application of a servlet container has its own copy of this
    // class, and opening and closing a lock file releases the lock that another
    // one in the same process has on it
    private static String processId() {
        return (String) System.getProperties().computeIfAbsent(PROCESS_PROPERTY, key -> id());
    }

    /**
     * Deletes what killed processes left behind, once for each upload
     * directory.
     */
    static void clean(Path uploads) {
        uploads = uploads.toAbsolutePath().normalize();
        if (!CLEANED.add(uploads) || !Files.isDirectory(uploads)) {
            return;
        }

        try (var directories = Files.newDirectoryStream(uploads, path -> NAME.matcher(path.getFileName().toString()).matches())) {
            for (var directory : directories) {
                // the property that the name starts with can have been cleared
                if (!directory.getFileName().toString().startsWith(processId()) &&
                    OWNED.values().stream().noneMatch(owned -> owned.directory().equals(directory)) &&
                    Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                    cleanProcess(directory);
                }
            }
        } catch (IOException | DirectoryIteratorException e) {
            // it's tried again when the next process starts
        }
    }

    private static void cleanProcess(Path directory) {
        var lock = directory.resolve(LOCK_FILE);
        try (var channel = FileChannel.open(lock, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            if (null == channel.tryLock()) {
                return;
            }
            try (var files = Files.newDirectoryStream(directory, FILE_PREFIX + "*" + FILE_SUFFIX)) {
                for (var file : files) {
                    if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                        Files.deleteIfExists(file);
                    }
                }
            }
            Files.deleteIfExists(lock);
        } catch (IOException | OverlappingFileLockException | DirectoryIteratorException e) {
            return;
        }
        try {
            Files.deleteIfExists(directory);
        } catch (IOException e) {
            // it has files that aren't uploads
        }
    }
}
