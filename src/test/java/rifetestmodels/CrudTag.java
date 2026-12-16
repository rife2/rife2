/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.util.Set;

public class CrudTag extends MetaData {
    private Integer id_;
    private String name_;
    private Set<CrudPost> posts_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("name").notNull(true).maxLength(20).listed(true));
        addConstraint(new ConstrainedProperty("posts").manyToManyAssociation());
    }

    public void setId(Integer id) { id_ = id; }
    public Integer getId() { return id_; }
    public void setName(String name) { name_ = name; }
    public String getName() { return name_; }
    public void setPosts(Set<CrudPost> posts) { posts_ = posts; }
    public Set<CrudPost> getPosts() { return posts_; }
}
