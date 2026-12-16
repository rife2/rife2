/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.util.Set;

public class Label extends MetaData {
    private Integer id_;
    private String name_;
    private Set<Ticket> tickets_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("name").notNull(true).notEmpty(true).maxLength(20).unique(true).listed(true));
        addConstraint(new ConstrainedProperty("tickets").manyToManyAssociation());
    }

    public void        setId(Integer id)               { id_ = id; }
    public Integer     getId()                         { return id_; }
    public void        setName(String name)            { name_ = name; }
    public String      getName()                       { return name_; }
    public void        setTickets(Set<Ticket> tickets) { tickets_ = tickets; }
    public Set<Ticket> getTickets()                    { return tickets_; }
}
