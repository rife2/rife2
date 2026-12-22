/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedBean;
import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.time.LocalDate;

public class CrudDated extends MetaData {
    private int id_ = -1;
    private String category_ = null;
    private int priority_ = 0;
    private LocalDate heldOn_ = null;
    private String notes_ = null;

    public void activateMetaData() {
        addConstraint(new ConstrainedBean()
            .defaultOrder("category")
            .defaultOrder("priority", ConstrainedBean.DESC));
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("category").maxLength(20).listed(true));
        addConstraint(new ConstrainedProperty("priority").listed(true));
    }

    public void setId(int id) {
        id_ = id;
    }

    public int getId() {
        return id_;
    }

    public void setCategory(String category) {
        category_ = category;
    }

    public String getCategory() {
        return category_;
    }

    public void setPriority(int priority) {
        priority_ = priority;
    }

    public int getPriority() {
        return priority_;
    }

    public void setHeldOn(LocalDate heldOn) {
        heldOn_ = heldOn;
    }

    public LocalDate getHeldOn() {
        return heldOn_;
    }

    public void setNotes(String notes) {
        notes_ = notes;
    }

    public String getNotes() {
        return notes_;
    }
}
