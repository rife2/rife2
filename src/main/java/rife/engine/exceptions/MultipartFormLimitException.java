/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine.exceptions;

import java.io.Serial;

/**
 * Thrown when a multipart request has too many parts, or too much text
 * outside its files. RIFE2 answers the request with {@code 400}.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class MultipartFormLimitException extends MultipartRequestException {
    @Serial
    private static final long serialVersionUID = 6120387791045582731L;

    public MultipartFormLimitException(String message) {
        super(message);
    }
}
