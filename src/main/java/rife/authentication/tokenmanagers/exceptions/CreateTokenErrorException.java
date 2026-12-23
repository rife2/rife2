/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers.exceptions;

import rife.authentication.exceptions.TokenManagerException;

import java.io.Serial;

public class CreateTokenErrorException extends TokenManagerException {
    @Serial private static final long serialVersionUID = 4425710928375610023L;

    private final long userId_;

    public CreateTokenErrorException(long userId, Throwable cause) {
        super("Unable to create a token for the user with id '" + userId + "'.", cause);

        userId_ = userId;
    }

    public long getUserId() {
        return userId_;
    }
}
