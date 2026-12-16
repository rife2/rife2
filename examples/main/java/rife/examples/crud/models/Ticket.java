/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;

public class Ticket extends MetaData {
    private Integer id_;
    private String reference_;
    private String subject_;
    private String requester_;
    private Priority priority_ = Priority.NORMAL;
    private String category_;
    private String status_ = "open";
    private LocalDate due_;
    private Date openedAt_ = new Date();
    private Integer assigneeId_;
    private Boolean confirmed_;
    private boolean billable_;
    private BigDecimal hours_;
    private String description_;
    private String internalNotes_;
    private List<Label> labels_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("reference").notNull(true).regexp("HD-[0-9]{4}").maxLength(7).unique(true).listed(true).position(0));
        addConstraint(new ConstrainedProperty("subject").notNull(true).notEmpty(true).maxLength(100).listed(true).position(1));
        addConstraint(new ConstrainedProperty("requester").notNull(true).email(true).maxLength(80));
        addConstraint(new ConstrainedProperty("priority").notNull(true).listed(true).position(2));
        addConstraint(new ConstrainedProperty("category").inList("hardware", "software", "access", "other").maxLength(10));
        addConstraint(new ConstrainedProperty("status").notNull(true).inList("open", "waiting", "closed").maxLength(10).editable(false).listed(true).position(3));
        addConstraint(new ConstrainedProperty("due").format(new SimpleDateFormat("yyyy-MM-dd")).listed(true).position(4));
        addConstraint(new ConstrainedProperty("openedAt").name("Opened").notNull(true).editable(false).format(new SimpleDateFormat("yyyy-MM-dd HH:mm")));
        addConstraint(new ConstrainedProperty("labels").manyToMany().listed(true).position(6));
        addConstraint(new ConstrainedProperty("assigneeId").name("Assignee").manyToOne(Agent.class, "id").listed(true).position(5));
        addConstraint(new ConstrainedProperty("confirmed").name("Confirmed by the requester"));
        addConstraint(new ConstrainedProperty("hours").precision(5).scale(2).rangeBegin(new BigDecimal("0.00")).rangeEnd(new BigDecimal("100.00")));
        addConstraint(new ConstrainedProperty("description").notNull(true).notEmpty(true).maxLength(4000));
        addConstraint(new ConstrainedProperty("internalNotes").maxLength(2000));
    }

    public void       setId(Integer id)                      { id_ = id; }
    public Integer    getId()                                { return id_; }
    public void       setReference(String reference)         { reference_ = reference; }
    public String     getReference()                         { return reference_; }
    public void       setSubject(String subject)             { subject_ = subject; }
    public String     getSubject()                           { return subject_; }
    public void       setRequester(String requester)         { requester_ = requester; }
    public String     getRequester()                         { return requester_; }
    public void       setPriority(Priority priority)         { priority_ = priority; }
    public Priority   getPriority()                          { return priority_; }
    public void       setCategory(String category)           { category_ = category; }
    public String     getCategory()                          { return category_; }
    public void       setStatus(String status)               { status_ = status; }
    public String     getStatus()                            { return status_; }
    public void       setDue(LocalDate due)                  { due_ = due; }
    public LocalDate  getDue()                               { return due_; }
    public void       setOpenedAt(Date openedAt)             { openedAt_ = openedAt; }
    public Date       getOpenedAt()                          { return openedAt_; }
    public void       setAssigneeId(Integer assigneeId)      { assigneeId_ = assigneeId; }
    public Integer    getAssigneeId()                        { return assigneeId_; }
    public void       setConfirmed(Boolean confirmed)        { confirmed_ = confirmed; }
    public Boolean    getConfirmed()                         { return confirmed_; }
    public void       setBillable(boolean billable)          { billable_ = billable; }
    public boolean    isBillable()                           { return billable_; }
    public void       setHours(BigDecimal hours)             { hours_ = hours; }
    public BigDecimal getHours()                             { return hours_; }
    public void       setDescription(String description)     { description_ = description; }
    public String     getDescription()                       { return description_; }
    public void       setInternalNotes(String internalNotes) { internalNotes_ = internalNotes; }
    public String     getInternalNotes()                     { return internalNotes_; }
    public void       setLabels(List<Label> labels)          { labels_ = labels; }
    public List<Label> getLabels()                           { return labels_; }
}
