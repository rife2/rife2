/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.text.SimpleDateFormat;
import java.util.Date;

public class Meetup extends MetaData {
    private Integer id_;
    private String name_;
    private String venue_;
    private Date startsAt_;
    private int capacity_ = 20;
    private boolean open_ = true;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("name").notNull(true).notEmpty(true).maxLength(60).unique(true).listed(true).position(0));
        addConstraint(new ConstrainedProperty("venue").notNull(true).notEmpty(true).maxLength(80).listed(true).position(1));
        addConstraint(new ConstrainedProperty("startsAt").notNull(true).format(new SimpleDateFormat("yyyy-MM-dd'T'HH:mm")).listed(true).position(2));
        addConstraint(new ConstrainedProperty("capacity").rangeBegin(1).listed(true).position(3));
        addConstraint(new ConstrainedProperty("open").name("Registration open").listed(true).position(4));
    }

    public void       setId(Integer id)            { id_ = id; }
    public Integer    getId()                      { return id_; }
    public void       setName(String name)         { name_ = name; }
    public String     getName()                    { return name_; }
    public void       setVenue(String venue)       { venue_ = venue; }
    public String     getVenue()                   { return venue_; }
    public void       setStartsAt(Date startsAt)   { startsAt_ = startsAt; }
    public Date       getStartsAt()                { return startsAt_; }
    public void       setCapacity(int capacity)    { capacity_ = capacity; }
    public int        getCapacity()                { return capacity_; }
    public void       setOpen(boolean open)        { open_ = open; }
    public boolean    isOpen()                     { return open_; }
}
