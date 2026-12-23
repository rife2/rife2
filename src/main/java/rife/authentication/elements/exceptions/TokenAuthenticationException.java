/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.elements.exceptions;

import rife.engine.exceptions.EngineException;

import java.io.Serial;

public class TokenAuthenticationException extends EngineException {
    @Serial private static final long serialVersionUID = 3308174460291837465L;

    public TokenAuthenticationException(String message) {
        super(message);
    }
}
