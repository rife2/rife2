/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers.exceptions;

import rife.authentication.exceptions.TokenManagerException;

import java.io.Serial;

public class GetTokenErrorException extends TokenManagerException {
    @Serial private static final long serialVersionUID = 6190283355147200912L;

    public GetTokenErrorException(Throwable cause) {
        super("Unable to retrieve a token.", cause);
    }
}
