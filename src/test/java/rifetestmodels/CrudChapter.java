/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

public class CrudChapter extends MetaData {
    private int id_ = -1;
    private int bookId_ = 0;
    private String title_ = null;
    private int position_ = -1;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("bookId").notNull(true).listed(true).position(0));
        addConstraint(new ConstrainedProperty("title").notNull(true).maxLength(40).listed(true).position(1));
        addConstraint(new ConstrainedProperty("position").ordinal(true, "bookId"));
    }

    public void setId(int id) { id_ = id; }
    public int getId() { return id_; }
    public void setBookId(int bookId) { bookId_ = bookId; }
    public int getBookId() { return bookId_; }
    public void setTitle(String title) { title_ = title; }
    public String getTitle() { return title_; }
    public void setPosition(int position) { position_ = position; }
    public int getPosition() { return position_; }
}
