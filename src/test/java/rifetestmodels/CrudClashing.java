/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

/**
 * A bean with a property named like a parameter that a browse page could
 * carry along, which an edit form submits next to that page's state.
 */
public class CrudClashing extends MetaData {
    private int id_ = -1;
    private String title_ = null;
    private String search_ = null;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("title").notNull(true).maxLength(60).listed(true));
        addConstraint(new ConstrainedProperty("search").maxLength(60).listed(true));
    }

    public void setId(int id) { id_ = id; }
    public int getId() { return id_; }
    public void setTitle(String title) { title_ = title; }
    public String getTitle() { return title_; }
    public void setSearch(String search) { search_ = search; }
    public String getSearch() { return search_; }
}
