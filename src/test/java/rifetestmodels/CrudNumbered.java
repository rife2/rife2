/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

public class CrudNumbered extends MetaData {
    private int id_ = -1;
    private int count_ = 0;
    private java.util.Date made_ = null;
    private boolean active_ = false;
    private char grade_;
    private String name_ = null;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("count").listed(true).position(0));
        addConstraint(new ConstrainedProperty("made").listed(true).position(1));
        addConstraint(new ConstrainedProperty("active").listed(true).position(2));
        addConstraint(new ConstrainedProperty("grade").listed(true).position(3));
        addConstraint(new ConstrainedProperty("name").maxLength(40).listed(true).position(4));
    }

    public void setId(int id) { id_ = id; }
    public int getId() { return id_; }
    public void setCount(int count) { count_ = count; }
    public int getCount() { return count_; }
    public void setMade(java.util.Date made) { made_ = made; }
    public java.util.Date getMade() { return made_; }
    public void setGrade(char grade) { grade_ = grade; }
    public char getGrade() { return grade_; }
    public void setActive(boolean active) { active_ = active; }
    public boolean isActive() { return active_; }
    public void setName(String name) { name_ = name; }
    public String getName() { return name_; }
}
