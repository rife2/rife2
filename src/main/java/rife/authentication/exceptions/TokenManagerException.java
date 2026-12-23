/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.exceptions;

import java.io.Serial;

public class TokenManagerException extends RuntimeException {
    @Serial private static final long serialVersionUID = 7239163102277481134L;

    public TokenManagerException(String message) {
        super(message);
    }

    public TokenManagerException(String message, Throwable cause) {
        super(message, cause);
    }

    public TokenManagerException(Throwable cause) {
        super(cause);
    }
}
