/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.remembermanagers;

import rife.authentication.RememberManager;
import rife.authentication.exceptions.RememberManagerException;
import rife.authentication.remembermanagers.exceptions.CreateRememberIdErrorException;
import rife.config.RifeConfig;
import rife.tools.UniqueIDGenerator;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps the remembered logins in memory, to go with
 * {@link rife.authentication.credentialsmanagers.MemoryUsers} and
 * {@link rife.authentication.sessionmanagers.MemorySessions}.
 * <p>Remembered logins don't outlive the process, so a user who asked to be
 * remembered logs in again after a restart.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class MemoryRemember implements RememberManager {
    private long rememberDuration_ = RifeConfig.authentication().getRememberDuration();
    private int rememberPurgeFrequency_ = RifeConfig.authentication().getRememberPurgeFrequency();
    private int rememberPurgeScale_ = RifeConfig.authentication().getRememberPurgeScale();

    private record Remembered(long userId, long moment) {
    }

    private final ConcurrentHashMap<String, Remembered> remembered_ = new ConcurrentHashMap<>();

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

    public String createRememberId(long userId)
    throws RememberManagerException {
        if (userId < 0) {
            throw new CreateRememberIdErrorException(userId);
        }

        if (rememberPurgeFrequency_ > 0 && ThreadLocalRandom.current().nextInt(rememberPurgeScale_) <= rememberPurgeFrequency_) {
            purgeRememberIds();
        }

        var remember_id = UniqueIDGenerator.generate().toString();
        remembered_.put(remember_id, new Remembered(userId, System.currentTimeMillis()));
        return remember_id;
    }

    public boolean eraseRememberId(String rememberId) {
        if (null == rememberId) {
            return false;
        }
        return remembered_.remove(rememberId) != null;
    }

    public boolean eraseUserRememberIds(long userId) {
        return remembered_.values().removeIf(remembered -> remembered.userId() == userId);
    }

    public void eraseAllRememberIds() {
        remembered_.clear();
    }

    public long getRememberedUserId(String rememberId) {
        if (null == rememberId) {
            return -1;
        }
        var remembered = remembered_.get(rememberId);
        if (null == remembered || isExpired(remembered)) {
            return -1;
        }
        return remembered.userId();
    }

    public void purgeRememberIds() {
        remembered_.values().removeIf(this::isExpired);
    }

    private boolean isExpired(Remembered remembered) {
        return remembered.moment() <= System.currentTimeMillis() - rememberDuration_;
    }
}
