/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import rife.config.RifeConfig;
import rife.engine.exceptions.MultipartInvalidUploadDirectoryException;

import java.io.File;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.function.Function;

/**
 * Where uploaded files are stored and how large they can be, for the routes of
 * a {@link Router}.
 * <p>Whatever isn't set is taken from the routers that this one is grouped in,
 * and finally from the {@linkplain RifeConfig.EngineConfig engine
 * configuration} at the time of the request.
 *
 * @see Router#uploads
 * @see Router#uploadSettings
 * @since 1.11.0
 */
public final class UploadSettings {
    private final Router router_;

    private Path directory_ = null;
    private Long sizeLimit_ = null;
    private Long totalSizeLimit_ = null;
    private Boolean sizeCheck_ = null;
    private Boolean sizeException_ = null;
    private Integer partLimit_ = null;
    private Long textSizeLimit_ = null;

    /**
     * Creates settings that don't belong to a router, and take what isn't set
     * from the engine configuration.
     *
     * @since 1.11.0
     */
    public UploadSettings() {
        this(null);
    }

    UploadSettings(Router router) {
        router_ = router;
    }

    private void ensureChangeable() {
        if (router_ != null) {
            router_.ensurePreDeployment();
        }
    }

    // null when neither the router nor the ones around it have it set
    private <T> T find(Function<UploadSettings, T> setting) {
        var value = setting.apply(this);
        if (value != null || null == router_ || null == router_.parent_) {
            return value;
        }
        return router_.parent_.uploadSettings_.find(setting);
    }

    /**
     * Sets the directory that uploaded files are stored in while their
     * request is handled.
     * <p>RIFE2 creates it when it doesn't exist yet, so that only the user
     * that runs the application can use it, and gives each process its own
     * directory inside it.
     *
     * @param directory the upload directory
     * @return this instance
     * @see RifeConfig.EngineConfig#setFileUploadPath
     * @since 1.11.0
     */
    public UploadSettings directory(Path directory) {
        if (null == directory) throw new IllegalArgumentException("directory can't be null");
        ensureChangeable();
        directory_ = directory;
        return this;
    }

    /**
     * Sets how large an uploaded file can be.
     * <p>All the files of a request together can then be ten times as large,
     * unless {@link #totalSizeLimit} is set for the same router or a closer
     * one.
     *
     * @param bytes the limit in bytes
     * @return this instance
     * @see RifeConfig.EngineConfig#setFileUploadSizeLimit
     * @since 1.11.0
     */
    public UploadSettings sizeLimit(long bytes) {
        ensureChangeable();
        sizeLimit_ = bytes;
        return this;
    }

    /**
     * Sets how large all the uploaded files of a request can be together.
     *
     * @param bytes the limit in bytes; or a negative number for ten times the
     *              limit of a single file
     * @return this instance
     * @see RifeConfig.EngineConfig#setFileUploadTotalSizeLimit
     * @since 1.11.0
     */
    public UploadSettings totalSizeLimit(long bytes) {
        ensureChangeable();
        totalSizeLimit_ = bytes;
        return this;
    }

    /**
     * Sets whether the size of the files is checked at all.
     *
     * @param check {@code true} to check the limits of a single file and of
     *              all files together; or {@code false} to accept any size
     * @return this instance
     * @see RifeConfig.EngineConfig#setFileUploadSizeCheck
     * @since 1.11.0
     */
    public UploadSettings sizeCheck(boolean check) {
        ensureChangeable();
        sizeCheck_ = check;
        return this;
    }

    /**
     * Sets what happens to a file that's too large.
     *
     * @param exception {@code true} to refuse the request with status
     *                  {@code 413}; or {@code false} to drop the file, for
     *                  which {@link UploadedFile#wasSizeExceeded()} is
     *                  {@code true}
     * @return this instance
     * @see RifeConfig.EngineConfig#setFileUploadSizeException
     * @since 1.11.0
     */
    public UploadSettings sizeException(boolean exception) {
        ensureChangeable();
        sizeException_ = exception;
        return this;
    }

    /**
     * Sets how many values and files a multipart form can have.
     *
     * @param parts the limit; or a negative number for none
     * @return this instance
     * @see RifeConfig.EngineConfig#setMultipartPartLimit
     * @since 1.11.0
     */
    public UploadSettings partLimit(int parts) {
        ensureChangeable();
        partLimit_ = parts;
        return this;
    }

    /**
     * Sets how large everything outside the files of a multipart form can be.
     *
     * @param bytes the limit in bytes; or a negative number for none
     * @return this instance
     * @see RifeConfig.EngineConfig#setMultipartTextSizeLimit
     * @since 1.11.0
     */
    public UploadSettings textSizeLimit(long bytes) {
        ensureChangeable();
        textSizeLimit_ = bytes;
        return this;
    }

    /**
     * Retrieves the directory that uploaded files are stored in.
     *
     * @return the upload directory
     * @throws MultipartInvalidUploadDirectoryException when the configured one
     * isn't a valid path
     * @see #directory
     * @since 1.11.0
     */
    public Path getDirectory() {
        var directory = find(s -> s.directory_);
        if (directory != null) {
            return directory;
        }
        var path = RifeConfig.engine().getFileUploadPath();
        try {
            return Path.of(path);
        } catch (InvalidPathException e) {
            throw new MultipartInvalidUploadDirectoryException(new File(path));
        }
    }

    /**
     * Retrieves how large an uploaded file can be.
     *
     * @return the limit in bytes
     * @see #sizeLimit
     * @since 1.11.0
     */
    public long getSizeLimit() {
        var limit = find(s -> s.sizeLimit_);
        return limit != null ? limit : RifeConfig.engine().getFileUploadSizeLimit();
    }

    /**
     * Retrieves how large all the uploaded files of a request can be together.
     *
     * @return the limit in bytes
     * @see #totalSizeLimit
     * @since 1.11.0
     */
    public long getTotalSizeLimit() {
        // a limit for a file is closer than a total that's set further out,
        // which could refuse every file that the closer one allows
        var limit = find(s -> s.totalSizeLimit_ != null ? s.totalSizeLimit_ : s.sizeLimit_ != null ? Long.valueOf(-1) : null);
        if (null == limit) {
            return RifeConfig.engine().getFileUploadTotalSizeLimit();
        }
        if (limit >= 0) {
            return limit;
        }
        var size = getSizeLimit();
        return size > Long.MAX_VALUE / 10 ? Long.MAX_VALUE : size * 10;
    }

    /**
     * Indicates whether the size of the files is checked.
     *
     * @return {@code true} when it is; or {@code false} otherwise
     * @see #sizeCheck
     * @since 1.11.0
     */
    public boolean getSizeCheck() {
        var check = find(s -> s.sizeCheck_);
        return check != null ? check : RifeConfig.engine().getFileUploadSizeCheck();
    }

    /**
     * Indicates whether a request with a file that's too large is refused.
     *
     * @return {@code true} when it is; or {@code false} when the file is
     * dropped
     * @see #sizeException
     * @since 1.11.0
     */
    public boolean getSizeException() {
        var exception = find(s -> s.sizeException_);
        return exception != null ? exception : RifeConfig.engine().getFileUploadSizeException();
    }

    /**
     * Retrieves how many values and files a multipart form can have.
     *
     * @return the limit; or a negative number when there's none
     * @see #partLimit
     * @since 1.11.0
     */
    public int getPartLimit() {
        var limit = find(s -> s.partLimit_);
        return limit != null ? limit : RifeConfig.engine().getMultipartPartLimit();
    }

    /**
     * Retrieves how large everything outside the files of a multipart form can
     * be.
     *
     * @return the limit in bytes; or a negative number when there's none
     * @see #textSizeLimit
     * @since 1.11.0
     */
    public long getTextSizeLimit() {
        var limit = find(s -> s.textSizeLimit_);
        return limit != null ? limit : RifeConfig.engine().getMultipartTextSizeLimit();
    }

    /**
     * Creates an empty file for an upload.
     * <p>This is an internal method, not intended to be used outside RIFE2.
     *
     * @return the file that was created
     * @throws IOException when the file can't be created
     * @since 1.11.0
     */
    public File createFile()
    throws IOException {
        return UploadDirectories.createFile(getDirectory());
    }

    // what killed processes left in the directories of a router and its groups
    static void cleanDirectories(Router router) {
        try {
            UploadDirectories.clean(router.uploadSettings_.getDirectory());
        } catch (MultipartInvalidUploadDirectoryException e) {
            // it's only a problem for a site that gets uploads
        }
        router.groups_.forEach(UploadSettings::cleanDirectories);
    }
}
