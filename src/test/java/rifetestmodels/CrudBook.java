/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

public class CrudBook extends MetaData {
    private int id_ = -1;
    private String title_ = null;
    private int authorId_ = 0;
    private Integer reviewerId_ = null;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("title").notNull(true).maxLength(80).listed(true).position(0));
        addConstraint(new ConstrainedProperty("authorId").name("Author").notNull(true).manyToOne(CrudAuthor.class, "id").listed(true).position(1));
        addConstraint(new ConstrainedProperty("reviewerId").name("Reviewer").manyToOne(CrudAuthor.class, "id").position(2));
    }

    public void setId(int id) { id_ = id; }
    public int getId() { return id_; }
    public void setTitle(String title) { title_ = title; }
    public String getTitle() { return title_; }
    public void setAuthorId(int authorId) { authorId_ = authorId; }
    public int getAuthorId() { return authorId_; }
    public void setReviewerId(Integer reviewerId) { reviewerId_ = reviewerId; }
    public Integer getReviewerId() { return reviewerId_; }
}
