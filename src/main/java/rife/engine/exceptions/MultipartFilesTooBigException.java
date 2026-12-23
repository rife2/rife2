/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine.exceptions;

import java.io.Serial;

/**
 * Thrown when all the uploaded files of a request are too large together.
 * RIFE2 answers the request with {@code 413}.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class MultipartFilesTooBigException extends MultipartRequestException {
    @Serial
    private static final long serialVersionUID = -2750916643318204957L;

    private final long sizeLimit_;

    public MultipartFilesTooBigException(long sizeLimit) {
        super("The size of all the uploaded files together exceeds " + sizeLimit + " which is the maximum.");

        sizeLimit_ = sizeLimit;
    }

    public long getSizeLimit() {
        return sizeLimit_;
    }
}
