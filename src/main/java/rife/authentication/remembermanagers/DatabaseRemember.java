/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.remembermanagers;

import rife.authentication.RememberManager;
import rife.authentication.exceptions.RememberManagerException;
import rife.authentication.remembermanagers.exceptions.*;
import rife.config.RifeConfig;
import rife.database.Datasource;
import rife.database.DbPreparedStatement;
import rife.database.DbPreparedStatementHandler;
import rife.database.DbQueryManager;
import rife.database.exceptions.DatabaseException;
import rife.database.queries.*;
import rife.tools.ExceptionUtils;
import rife.tools.StringEncryptor;
import rife.tools.UniqueIDGenerator;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import java.util.regex.Pattern;

public abstract class DatabaseRemember extends DbQueryManager implements RememberManager {
    private static final Pattern UNHASHED_ID = Pattern.compile("[A-Za-z0-9_-]{36}");

    private final AtomicBoolean missingAgeCheckLogged_ = new AtomicBoolean();
    private long rememberDuration_ = RifeConfig.authentication().getRememberDuration();
    private int rememberPurgeFrequency_ = RifeConfig.authentication().getRememberPurgeFrequency();
    private int rememberPurgeScale_ = RifeConfig.authentication().getRememberPurgeScale();

    protected DatabaseRemember(Datasource datasource) {
        super(datasource);
    }

    public long getRememberDuration() {
        return rememberDuration_;
    }

    public void setRememberDuration(long milliseconds) {
        rememberDuration_ = milliseconds;
    }

    public int getRememberPurgeFrequency() {
        return rememberPurgeFrequency_;
    }

    public void setRememberPurgeFrequency(int frequency) {
        rememberPurgeFrequency_ = frequency;
    }

    public int getRememberPurgeScale() {
        return rememberPurgeScale_;
    }

    public void setRememberPurgeScale(int scale) {
        if (scale <= 0) throw new IllegalArgumentException("scale has to be bigger than 0.");

        rememberPurgeScale_ = scale;
    }

    public abstract boolean install()
    throws RememberManagerException;

    public abstract boolean remove()
    throws RememberManagerException;

    protected boolean _install(CreateTable createRemember, String createRememberMomentIndex) {
        assert createRemember != null;
        assert createRememberMomentIndex != null;
        try {
            executeUpdate(createRemember);
            executeUpdate(createRememberMomentIndex);
        } catch (DatabaseException e) {
            final String trace = ExceptionUtils.getExceptionStackTrace(e);
            if (!trace.contains("already exists")) {
                throw new InstallRememberUserErrorException(e);
            }
        }

        return true;
    }

    protected boolean _remove(DropTable removeRemember, String removeRememberMomentIndex) {
        executeUpdate(removeRememberMomentIndex);
        executeUpdate(removeRemember);

        return true;
    }

    protected String _createRememberId(Insert createRememberId, final long userId)
    throws RememberManagerException {
        assert createRememberId != null;

        if (userId < 0) {
            throw new CreateRememberIdErrorException(userId);
        }

        final String remember_id_string = UniqueIDGenerator.generate().toString();
        final String hashed_remember_id = hash(remember_id_string);

        try {
            if (0 == executeUpdate(createRememberId, s ->
                s.setString("rememberId", hashed_remember_id)
                    .setLong("userId", userId)
                    .setLong("moment", System.currentTimeMillis()))) {
                throw new CreateRememberIdErrorException(userId);
            }
        } catch (DatabaseException e) {
            throw new CreateRememberIdErrorException(userId, e);
        }

        try {
            return StringEncryptor.SHA.encrypt(String.valueOf(userId)) + "|" + remember_id_string;
        } catch (NoSuchAlgorithmException e) {
            throw new CreateRememberIdErrorException(userId, e);
        }
    }

    protected boolean _eraseRememberId(Delete eraseRememberId, final String rememberId)
    throws RememberManagerException {
        assert eraseRememberId != null;

        if (null == rememberId ||
            rememberId.isEmpty()) {
            return false;
        }

        final int remember_id_slash = rememberId.indexOf('|');
        if (-1 == remember_id_slash) {
            return false;
        }

        final String real_rememberid = rememberId.substring(remember_id_slash + 1);

        try {
            return executeErase(eraseRememberId, hash(real_rememberid)) ||
                isUnhashedId(real_rememberid) && executeErase(eraseRememberId, real_rememberid);
        } catch (DatabaseException e) {
            throw new EraseRememberIdErrorException(rememberId, e);
        }
    }

    private boolean executeErase(Delete eraseRememberId, String storedId) {
        return 0 != executeUpdate(eraseRememberId, s -> s.setString("rememberId", storedId));
    }

    protected boolean _eraseUserRememberIds(Delete eraseUserRememberIds, final long userId)
    throws RememberManagerException {
        assert eraseUserRememberIds != null;

        if (userId < 0) {
            return false;
        }

        boolean result = false;
        try {
            if (0 != executeUpdate(eraseUserRememberIds, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setLong("userId", userId);
                }
            })) {
                result = true;
            }
        } catch (DatabaseException e) {
            throw new EraseUserRememberIdsErrorException(userId, e);
        }

        return result;
    }

    protected void _eraseAllRememberIds(Delete eraseAllRememberIds)
    throws RememberManagerException {
        assert eraseAllRememberIds != null;

        try {
            executeUpdate(eraseAllRememberIds);
        } catch (DatabaseException e) {
            throw new EraseAllRememberIdsErrorException(e);
        }
    }

    protected long _getRememberedUserId(Select getRememberedUserId, final String rememberId)
    throws RememberManagerException {
        assert getRememberedUserId != null;

        if (null == rememberId ||
            rememberId.isEmpty()) {
            return -1;
        }

        final int rememberid_slash = rememberId.indexOf('|');
        if (-1 == rememberid_slash) {
            return -1;
        }

        final String encrypted_userid = rememberId.substring(0, rememberid_slash);
        final String real_rememberid = rememberId.substring(rememberid_slash + 1);

        long result = -1;

        try {
            result = executeGetUserId(getRememberedUserId, hash(real_rememberid));
            if (-1 == result && isUnhashedId(real_rememberid)) {
                result = executeGetUserId(getRememberedUserId, real_rememberid);
            }
        } catch (DatabaseException e) {
            throw new GetRememberedUserIdErrorException(rememberId, e);
        }

        try {
            if (!encrypted_userid.equals(StringEncryptor.SHA.encrypt(String.valueOf(result)))) {
                return -1;
            }
        } catch (NoSuchAlgorithmException e) {
            throw new GetRememberedUserIdErrorException(rememberId, e);
        }

        return result;
    }

    private long executeGetUserId(Select getRememberedUserId, String storedId) {
        final var parameters = getRememberedUserId.getParameters();
        final boolean checks_age = parameters != null && parameters.getOrderedNames().contains("moment");
        if (!checks_age && !missingAgeCheckLogged_.getAndSet(true)) {
            Logger.getLogger("rife.authentication").warning("The query of " + getClass().getName() + " that finds the user of a remember id has no 'moment' parameter, so RIFE2 can't refuse the expired ones before they're purged.");
        }

        return executeGetFirstLong(getRememberedUserId, s -> {
            s.setString("rememberId", storedId);
            if (checks_age) {
                s.setLong("moment", System.currentTimeMillis() - getRememberDuration());
            }
        });
    }

    // 30 bytes are exactly the 40 characters of the column
    private static String hash(String rememberId) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(rememberId.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().encodeToString(Arrays.copyOf(digest, 30));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // Before 1.11 ids were stored as they are. Only what the generator makes is
    // accepted, otherwise a hash that was read from the table could be used too.
    private static boolean isUnhashedId(String rememberId) {
        return UNHASHED_ID.matcher(rememberId).matches();
    }

    protected void _purgeRememberIds(Delete purgeRememberIds)
    throws RememberManagerException {
        try {
            executeUpdate(purgeRememberIds, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement.setLong(1, System.currentTimeMillis() - getRememberDuration());
                }
            });
        } catch (DatabaseException e) {
            throw new PurgeRememberIdsErrorException(e);
        }
    }
}

