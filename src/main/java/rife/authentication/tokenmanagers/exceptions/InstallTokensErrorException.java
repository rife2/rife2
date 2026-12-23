/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers.exceptions;

import rife.authentication.exceptions.TokenManagerException;

import java.io.Serial;

public class InstallTokensErrorException extends TokenManagerException {
    @Serial private static final long serialVersionUID = 2170113286129904311L;

    public InstallTokensErrorException(Throwable cause) {
        super("Can't install the token database structure.", cause);
    }
}
