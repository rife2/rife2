/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

public class Category extends MetaData {
    private Integer id_;
    private String name_;
    private String description_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("name").notNull(true).notEmpty(true).maxLength(40).unique(true).listed(true).position(0));
        addConstraint(new ConstrainedProperty("description").maxLength(500).listed(true).position(1));
    }

    public void    setId(Integer id)                   { id_ = id; }
    public Integer getId()                             { return id_; }
    public void    setName(String name)                { name_ = name; }
    public String  getName()                           { return name_; }
    public void    setDescription(String description)  { description_ = description; }
    public String  getDescription()                    { return description_; }
}
