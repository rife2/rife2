/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.util.List;

public class CrudPost extends MetaData {
    private Integer id_;
    private String title_;
    private List<CrudTag> tags_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("title").notNull(true).maxLength(40).listed(true));
        addConstraint(new ConstrainedProperty("tags").manyToMany().listed(true));
    }

    public void setId(Integer id) { id_ = id; }
    public Integer getId() { return id_; }
    public void setTitle(String title) { title_ = title; }
    public String getTitle() { return title_; }
    public void setTags(List<CrudTag> tags) { tags_ = tags; }
    public List<CrudTag> getTags() { return tags_; }
}
