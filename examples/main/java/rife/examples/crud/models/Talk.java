/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

public class Talk extends MetaData {
    private Integer id_;
    private int meetupId_;
    private String title_;
    private String speaker_;
    private int minutes_ = 30;
    private int ordinal_ = -1;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("meetupId").name("Meetup").notNull(true).manyToOne(Meetup.class, "id").listed(true).position(0));
        addConstraint(new ConstrainedProperty("title").notNull(true).notEmpty(true).maxLength(80).listed(true).position(1));
        addConstraint(new ConstrainedProperty("speaker").notNull(true).notEmpty(true).maxLength(50).listed(true).position(2));
        addConstraint(new ConstrainedProperty("minutes").rangeBegin(5).rangeEnd(90).listed(true).position(3));
        addConstraint(new ConstrainedProperty("ordinal").ordinal(true, "meetupId"));
    }

    public void    setId(Integer id)           { id_ = id; }
    public Integer getId()                     { return id_; }
    public void    setMeetupId(int meetupId)   { meetupId_ = meetupId; }
    public int     getMeetupId()               { return meetupId_; }
    public void    setTitle(String title)      { title_ = title; }
    public String  getTitle()                  { return title_; }
    public void    setSpeaker(String speaker)  { speaker_ = speaker; }
    public String  getSpeaker()                { return speaker_; }
    public void    setMinutes(int minutes)     { minutes_ = minutes; }
    public int     getMinutes()                { return minutes_; }
    public void    setOrdinal(int ordinal)     { ordinal_ = ordinal; }
    public int     getOrdinal()                { return ordinal_; }
}
