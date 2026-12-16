/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.util.List;

public class Topic extends MetaData {
    private Integer id_;
    private String name_;
    private List<Story> stories_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("name").notNull(true).notEmpty(true).maxLength(30).unique(true).listed(true));
        addConstraint(new ConstrainedProperty("stories").name("Articles").manyToMany());
    }

    public void        setId(Integer id)             { id_ = id; }
    public Integer     getId()                       { return id_; }
    public void        setName(String name)          { name_ = name; }
    public String      getName()                     { return name_; }
    public void        setStories(List<Story> stories) { stories_ = stories; }
    public List<Story> getStories()                  { return stories_; }
}
