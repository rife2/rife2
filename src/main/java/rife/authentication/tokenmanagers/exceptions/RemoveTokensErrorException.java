/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers.exceptions;

import rife.authentication.exceptions.TokenManagerException;

import java.io.Serial;

public class RemoveTokensErrorException extends TokenManagerException {
    @Serial private static final long serialVersionUID = 5528390417702231846L;

    public RemoveTokensErrorException(Throwable cause) {
        super("Can't remove the token database structure.", cause);
    }
}
