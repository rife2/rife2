/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud.exceptions;

import java.io.Serial;

/**
 * Thrown by the handler of a custom action to refuse performing it.
 * <p>The message is shown to the user as a warning, and the transaction
 * that the handler runs in is rolled back, so whatever the handler already
 * stored in the database is taken back too.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see rife.crud.CrudActionHandler
 * @since 1.11.0
 */
public class ActionRefusedException extends CrudException {
    @Serial private static final long serialVersionUID = -2930187356517742215L;

    /**
     * Creates a refusal with the message that the user gets to read.
     *
     * @param message the message that says why the action isn't performed
     * @since 1.11.0
     */
    public ActionRefusedException(String message) {
        super(message);
        if (null == message || message.isBlank()) throw new IllegalArgumentException("message can't be blank.");
    }
}
