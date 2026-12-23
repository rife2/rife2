/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.remembermanagers;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ArgumentsSource;
import rife.authentication.exceptions.RememberManagerException;
import rife.authentication.remembermanagers.databasedrivers.generic;
import rife.config.RifeConfig;
import rife.database.Datasource;
import rife.database.DbQueryManager;
import rife.database.RowProcessor;
import rife.database.TestDatasources;
import rife.database.queries.Insert;
import rife.database.queries.Select;
import rife.database.queries.Update;
import rife.tools.ExceptionUtils;
import rife.tools.StringEncryptor;
import rife.tools.UniqueIDGenerator;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TestDatabaseRemember {
    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testInstantiation(Datasource datasource) {
        var manager = DatabaseRememberFactory.instance(datasource);
        assertNotNull(manager);
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testInvalidPurgeScale(Datasource datasource) {
        var manager = DatabaseRememberFactory.instance(datasource);
        var scale = manager.getRememberPurgeScale();
        assertThrows(IllegalArgumentException.class, () -> manager.setRememberPurgeScale(0));
        assertThrows(IllegalArgumentException.class, () -> manager.setRememberPurgeScale(-1));
        assertEquals(scale, manager.getRememberPurgeScale());
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testInstall(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);

        try {
            assertTrue(remember.install());
        } catch (RememberManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        } finally {
            remember.remove();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testRemove(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);

        remember.install();
        try {
            assertTrue(remember.remove());
        } catch (RememberManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testCreateRememberId(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);

        var user_id = 143;

        String remember_id = null;
        try {
            remember.install();

            remember_id = remember.createRememberId(user_id);

            assertNotNull(remember_id);
            assertFalse(remember_id.isEmpty());

            assertEquals(user_id, remember.getRememberedUserId(remember_id));
        } catch (RememberManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        } finally {
            try {
                remember.remove();
            } catch (RememberManagerException e) {
                fail(ExceptionUtils.getExceptionStackTrace(e));
            }
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testGetRememberedUserId(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);

        try {
            remember.install();

            var remember_ids1 = new ArrayList<String>();
            var remember_ids2 = new ArrayList<String>();
            var remember_ids3 = new ArrayList<String>();
            remember_ids1.add(remember.createRememberId(232));
            remember_ids1.add(remember.createRememberId(232));
            remember_ids2.add(remember.createRememberId(23));
            remember_ids3.add(remember.createRememberId(53));
            remember_ids3.add(remember.createRememberId(53));
            remember_ids1.add(remember.createRememberId(232));
            remember_ids2.add(remember.createRememberId(23));

            for (var remember_id : remember_ids1) {
                assertEquals(232, remember.getRememberedUserId(remember_id));
            }

            for (var remember_id : remember_ids2) {
                assertEquals(23, remember.getRememberedUserId(remember_id));
            }

            for (var remember_id : remember_ids3) {
                assertEquals(53, remember.getRememberedUserId(remember_id));
            }
        } catch (RememberManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        } finally {
            try {
                remember.remove();
            } catch (RememberManagerException e) {
                fail(ExceptionUtils.getExceptionStackTrace(e));
            }
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testEraseRememberId(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);

        var user_id = 93;

        try {
            remember.install();

            String remember_id = null;
            remember_id = remember.createRememberId(user_id);
            assertEquals(user_id, remember.getRememberedUserId(remember_id));
            assertTrue(remember.eraseRememberId(remember_id));
            assertEquals(-1, remember.getRememberedUserId(remember_id));
        } catch (RememberManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        } finally {
            try {
                remember.remove();
            } catch (RememberManagerException e) {
                fail(ExceptionUtils.getExceptionStackTrace(e));
            }
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testEraseUnknownSession(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);

        var remember_id = "unknown";
        try {
            remember.install();

            assertFalse(remember.eraseRememberId(remember_id));
        } catch (RememberManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        } finally {
            try {
                remember.remove();
            } catch (RememberManagerException e) {
                fail(ExceptionUtils.getExceptionStackTrace(e));
            }
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testEraseAllRememberIds(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);

        try {
            remember.install();

            var remember_ids = new ArrayList<String>();
            remember_ids.add(remember.createRememberId(232));
            remember_ids.add(remember.createRememberId(232));
            remember_ids.add(remember.createRememberId(23));
            remember_ids.add(remember.createRememberId(53));
            remember_ids.add(remember.createRememberId(53));
            remember_ids.add(remember.createRememberId(232 ));
            remember_ids.add(remember.createRememberId(23));

            for (var remember_id : remember_ids) {
                assertTrue(remember.getRememberedUserId(remember_id) != -1);
            }

            remember.eraseAllRememberIds();

            for (var remember_id : remember_ids) {
                assertEquals(-1, remember.getRememberedUserId(remember_id));
            }
        } catch (RememberManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        } finally {
            try {
                remember.remove();
            } catch (RememberManagerException e) {
                fail(ExceptionUtils.getExceptionStackTrace(e));
            }
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testEraseUserRememberIds(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);

        try {
            remember.install();

            var remember_ids = new ArrayList<String>();
            remember_ids.add(remember.createRememberId(8433));
            remember_ids.add(remember.createRememberId(8433));
            remember_ids.add(remember.createRememberId(8432));
            remember_ids.add(remember.createRememberId(8431));

            for (var remember_id : remember_ids) {
                assertTrue(remember.getRememberedUserId(remember_id) != -1);
            }

            assertTrue(remember.eraseUserRememberIds(8433));

            assertEquals(-1, remember.getRememberedUserId(remember_ids.get(0)));
            assertEquals(-1, remember.getRememberedUserId(remember_ids.get(1)));
            assertTrue(remember.getRememberedUserId(remember_ids.get(2)) != -1);
            assertTrue(remember.getRememberedUserId(remember_ids.get(3)) != -1);
        } catch (RememberManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        } finally {
            try {
                remember.remove();
            } catch (RememberManagerException e) {
                fail(ExceptionUtils.getExceptionStackTrace(e));
            }
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testEraseUnkownUserRememberIds(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);

        try {
            remember.install();

            var remember_ids = new ArrayList<String>();
            remember_ids.add(remember.createRememberId(8432));
            remember_ids.add(remember.createRememberId(8431));

            for (var remember_id : remember_ids) {
                assertTrue(remember.getRememberedUserId(remember_id) != -1);
            }

            assertFalse(remember.eraseUserRememberIds(8433));

            for (var remember_id : remember_ids) {
                assertTrue(remember.getRememberedUserId(remember_id) != -1);
            }
        } catch (RememberManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        } finally {
            try {
                remember.remove();
            } catch (RememberManagerException e) {
                fail(ExceptionUtils.getExceptionStackTrace(e));
            }
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testPurgeRememberIds(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);
        remember.setRememberDuration(2000);

        var user_id = 9478;

        try {
            remember.install();

            remember.eraseAllRememberIds();

            var remember_id = remember.createRememberId(user_id);

            remember.purgeRememberIds();

            assertEquals(remember.getRememberedUserId(remember_id), user_id);

            Thread.sleep(2010);

            remember.purgeRememberIds();

            assertEquals(remember.getRememberedUserId(remember_id), -1);
        } catch (InterruptedException | RememberManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        } finally {
            try {
                remember.remove();
            } catch (RememberManagerException e) {
                fail(ExceptionUtils.getExceptionStackTrace(e));
            }
        }
    }

    private static final long DAY = 24L * 60 * 60 * 1000;

    // like the released version stored it before it was hashed
    private static String storeAsItIs(Datasource datasource, String id, long userId, long moment)
    throws Exception {
        new DbQueryManager(datasource).executeUpdate(new Insert(datasource)
            .into(RifeConfig.authentication().getTableRemember())
            .field("rememberId", id)
            .field("userId", userId)
            .field("moment", moment));
        return cookie(userId, id);
    }

    private static String cookie(long userId, String id)
    throws Exception {
        return StringEncryptor.SHA.encrypt(String.valueOf(userId)) + "|" + id;
    }

    private static List<String> storedIds(Datasource datasource) {
        var ids = new ArrayList<String>();
        new DbQueryManager(datasource).executeFetchAll(new Select(datasource)
            .from(RifeConfig.authentication().getTableRemember())
            .field("rememberId"), (RowProcessor) rs -> ids.add(rs.getString("rememberId")));
        return ids;
    }

    private static DatabaseRemember installed(Datasource datasource) {
        var remember = DatabaseRememberFactory.instance(datasource);
        remember.setRememberDuration(90 * DAY);
        // so that only the lookup itself can refuse an old id
        remember.setRememberPurgeFrequency(0);
        remember.install();
        remember.eraseAllRememberIds();
        return remember;
    }

    private static void restore(DatabaseRemember remember) {
        remember.setRememberDuration(RifeConfig.authentication().getRememberDuration());
        remember.setRememberPurgeFrequency(RifeConfig.authentication().getRememberPurgeFrequency());
        remember.remove();
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAnOldRememberIdIsRefusedWithoutAPurge(Datasource datasource)
    throws Exception {
        var remember = installed(datasource);
        try {
            var id = remember.createRememberId(12);
            assertEquals(12, remember.getRememberedUserId(id));

            new DbQueryManager(datasource).executeUpdate(new Update(datasource)
                .table(RifeConfig.authentication().getTableRemember())
                .field("moment", System.currentTimeMillis() - 91 * DAY));
            assertEquals(-1, remember.getRememberedUserId(id));

            var now = System.currentTimeMillis();
            assertEquals(13, remember.getRememberedUserId(storeAsItIs(datasource, UniqueIDGenerator.generate().toString(), 13, now - 89 * DAY)));
            assertEquals(-1, remember.getRememberedUserId(storeAsItIs(datasource, UniqueIDGenerator.generate().toString(), 13, now - 91 * DAY)));
        } finally {
            restore(remember);
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAQueryWithoutAnAgeKeepsWorking(Datasource datasource)
    throws Exception {
        var remember = installed(datasource);
        try {
            var custom = new generic(datasource) {
                {
                    getRememberedUserId_ = new Select(datasource)
                        .field("userId")
                        .from(createRemember_.getTable())
                        .whereParameter("rememberId", "=");
                }
            };
            var id = custom.createRememberId(12);
            assertEquals(12, custom.getRememberedUserId(id));
            assertEquals(12, remember.getRememberedUserId(id));
            assertTrue(custom.eraseRememberId(id));
            assertEquals(-1, custom.getRememberedUserId(id));
        } finally {
            restore(remember);
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testWhatsStoredCantBeUsedToLogIn(Datasource datasource)
    throws Exception {
        var remember = installed(datasource);
        try {
            var id = remember.createRememberId(12);
            var stored = storedIds(datasource);
            assertEquals(1, stored.size());
            var hash = stored.get(0);
            assertEquals(40, hash.length());
            assertFalse(id.contains(hash));

            // some databases ignore the case, or spaces at the end
            for (var tried : List.of(hash, hash + " ", " " + hash, hash.toLowerCase(), hash + "\t", hash.substring(0, 39), "%", "")) {
                assertEquals(-1, remember.getRememberedUserId(cookie(12, tried)), "'" + tried + "'");
                assertFalse(remember.eraseRememberId(cookie(12, tried)), "'" + tried + "'");
            }
            assertEquals(12, remember.getRememberedUserId(id));

            // some collations see one character as two others, which makes a hash look shorter
            storeAsItIs(datasource, "ssss" + "ssss" + "A".repeat(32), 14, System.currentTimeMillis());
            assertEquals(-1, remember.getRememberedUserId(cookie(14, "\u00df".repeat(4) + "A".repeat(32))));
            assertFalse(remember.eraseRememberId(cookie(14, "\u00df".repeat(4) + "A".repeat(32))));
        } finally {
            restore(remember);
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAnIdThatWasStoredAsItIsStillWorks(Datasource datasource)
    throws Exception {
        var remember = installed(datasource);
        try {
            var now = System.currentTimeMillis();
            var released = storeAsItIs(datasource, UniqueIDGenerator.generate().toString(), 12, now);
            var other = storeAsItIs(datasource, UniqueIDGenerator.generate().toString(), 13, now);
            assertEquals(12, remember.getRememberedUserId(released));
            assertEquals(13, remember.getRememberedUserId(other));

            assertTrue(remember.eraseRememberId(released));
            assertFalse(remember.eraseRememberId(released));
            assertEquals(-1, remember.getRememberedUserId(released));
            assertEquals(13, remember.getRememberedUserId(other));

            assertTrue(remember.eraseUserRememberIds(13));
            assertEquals(-1, remember.getRememberedUserId(other));
        } finally {
            restore(remember);
        }
    }
}
