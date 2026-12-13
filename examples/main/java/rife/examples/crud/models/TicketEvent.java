/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.text.SimpleDateFormat;
import java.util.Date;

public class TicketEvent extends MetaData {
    private Integer id_;
    private Integer ticketId_;
    private String reference_;
    private Date happened_ = new Date();
    private String what_;

    public TicketEvent() {
    }

    public TicketEvent(Ticket ticket, String what) {
        ticketId_ = ticket.getId();
        reference_ = ticket.getReference();
        what_ = what;
    }

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("happened").notNull(true).format(new SimpleDateFormat("yyyy-MM-dd HH:mm")).listed(true).position(0));
        // the history of a ticket goes by its identifier, since its
        // reference can be edited
        addConstraint(new ConstrainedProperty("ticketId").notNull(true));
        addConstraint(new ConstrainedProperty("reference").name("Ticket").notNull(true).maxLength(7).listed(true).position(1));
        addConstraint(new ConstrainedProperty("what").notNull(true).maxLength(120).listed(true).position(2));
    }

    public void    setId(Integer id)               { id_ = id; }
    public Integer getId()                         { return id_; }
    public void    setTicketId(Integer ticketId)   { ticketId_ = ticketId; }
    public Integer getTicketId()                   { return ticketId_; }
    public void    setReference(String reference)  { reference_ = reference; }
    public String  getReference()                  { return reference_; }
    public void    setHappened(Date happened)      { happened_ = happened; }
    public Date    getHappened()                   { return happened_; }
    public void    setWhat(String what)            { what_ = what; }
    public String  getWhat()                       { return what_; }
}
