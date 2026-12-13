/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.remembermanagers;

import org.junit.jupiter.api.Test;
import rife.authentication.exceptions.RememberManagerException;
import rife.authentication.remembermanagers.exceptions.CreateRememberIdErrorException;
import rife.authentication.sessionvalidators.MemorySessionValidator;

import static org.junit.jupiter.api.Assertions.*;

public class TestMemoryRemember {
    @Test
    void testRememberedLogins()
    throws RememberManagerException {
        var manager = new MemoryRemember();
        var first = manager.createRememberId(27);
        var second = manager.createRememberId(27);
        var other = manager.createRememberId(8);
        assertNotEquals(first, second);
        assertEquals(27, manager.getRememberedUserId(first));
        assertEquals(8, manager.getRememberedUserId(other));
        assertEquals(-1, manager.getRememberedUserId("unknown"));
        assertEquals(-1, manager.getRememberedUserId(null));

        assertTrue(manager.eraseRememberId(first));
        assertFalse(manager.eraseRememberId(first));
        assertEquals(-1, manager.getRememberedUserId(first));

        assertTrue(manager.eraseUserRememberIds(27));
        assertFalse(manager.eraseUserRememberIds(27));
        assertEquals(-1, manager.getRememberedUserId(second));
        assertEquals(8, manager.getRememberedUserId(other));

        manager.eraseAllRememberIds();
        assertEquals(-1, manager.getRememberedUserId(other));

        assertThrows(CreateRememberIdErrorException.class, () -> manager.createRememberId(-1));
        assertThrows(IllegalArgumentException.class, () -> manager.setRememberPurgeScale(0));
    }

    @Test
    void testExpiredLoginsArentRemembered()
    throws RememberManagerException {
        var manager = new MemoryRemember();
        manager.setRememberPurgeFrequency(0);
        var id = manager.createRememberId(3);
        manager.setRememberDuration(0);
        assertEquals(-1, manager.getRememberedUserId(id));

        manager.setRememberDuration(60_000);
        assertEquals(3, manager.getRememberedUserId(id));
        manager.setRememberDuration(0);
        manager.purgeRememberIds();
        manager.setRememberDuration(60_000);
        assertEquals(-1, manager.getRememberedUserId(id));
    }

    @Test
    void testTheMemoryValidatorRemembersInMemory() {
        assertInstanceOf(MemoryRemember.class, new MemorySessionValidator().getRememberManager());
    }
}
