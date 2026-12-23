/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers.exceptions;

import rife.authentication.exceptions.TokenManagerException;

import java.io.Serial;

public class PurgeTokensErrorException extends TokenManagerException {
    @Serial private static final long serialVersionUID = 5930112847562001938L;

    public PurgeTokensErrorException(Throwable cause) {
        super("Unable to purge the expired tokens.", cause);
    }
}
