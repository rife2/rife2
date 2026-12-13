/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

public class Agent extends MetaData {
    private Integer id_;
    private String name_;
    private String email_;
    private String team_;
    private Integer extension_;
    private boolean active_ = true;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("name").notNull(true).notEmpty(true).maxLength(50).listed(true).position(0));
        addConstraint(new ConstrainedProperty("email").notNull(true).email(true).maxLength(80).unique(true).listed(true).position(1));
        addConstraint(new ConstrainedProperty("team").notNull(true).inList("first line", "second line", "field").maxLength(12).listed(true).position(2));
        addConstraint(new ConstrainedProperty("extension").rangeBegin(100).rangeEnd(999).listed(true).position(3));
        addConstraint(new ConstrainedProperty("active").listed(true).position(4));
    }

    public void    setId(Integer id)               { id_ = id; }
    public Integer getId()                         { return id_; }
    public void    setName(String name)            { name_ = name; }
    public String  getName()                       { return name_; }
    public void    setEmail(String email)          { email_ = email; }
    public String  getEmail()                      { return email_; }
    public void    setTeam(String team)            { team_ = team; }
    public String  getTeam()                       { return team_; }
    public void    setExtension(Integer extension) { extension_ = extension; }
    public Integer getExtension()                  { return extension_; }
    public void    setActive(boolean active)       { active_ = active; }
    public boolean isActive()                      { return active_; }
}
