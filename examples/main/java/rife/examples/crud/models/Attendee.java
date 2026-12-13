/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedBean;
import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

public class Attendee extends MetaData {
    private Integer id_;
    private Integer meetupId_;
    private String name_;
    private String email_;
    private TicketKind ticket_ = TicketKind.REGULAR;
    private boolean paid_;
    private boolean checkedIn_;

    public void activateMetaData() {
        // somebody registers for a meetup once
        addConstraint(new ConstrainedBean().unique("meetupId", "email"));

        addConstraint(new ConstrainedProperty("name").notNull(true).notEmpty(true).maxLength(60).listed(true).position(0));
        addConstraint(new ConstrainedProperty("email").notNull(true).email(true).maxLength(80).listed(true).position(1));
        addConstraint(new ConstrainedProperty("meetupId").name("Meetup").notNull(true).manyToOne(Meetup.class, "id").listed(true).position(2));
        addConstraint(new ConstrainedProperty("ticket").notNull(true).listed(true).position(3));
        addConstraint(new ConstrainedProperty("paid").listed(true).position(4));
        addConstraint(new ConstrainedProperty("checkedIn").editable(false).listed(true).position(5));
    }

    public void       setId(Integer id)                { id_ = id; }
    public Integer    getId()                          { return id_; }
    public void       setMeetupId(Integer meetupId)    { meetupId_ = meetupId; }
    public Integer    getMeetupId()                    { return meetupId_; }
    public void       setName(String name)             { name_ = name; }
    public String     getName()                        { return name_; }
    public void       setEmail(String email)           { email_ = email; }
    public String     getEmail()                       { return email_; }
    public void       setTicket(TicketKind ticket)     { ticket_ = ticket; }
    public TicketKind getTicket()                      { return ticket_; }
    public void       setPaid(boolean paid)            { paid_ = paid; }
    public boolean    isPaid()                         { return paid_; }
    public void       setCheckedIn(boolean checkedIn)  { checkedIn_ = checkedIn; }
    public boolean    isCheckedIn()                    { return checkedIn_; }
}
