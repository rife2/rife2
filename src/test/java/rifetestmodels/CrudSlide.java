/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.util.concurrent.atomic.AtomicInteger;

public class CrudSlide extends MetaData {
    public static final AtomicInteger LOADED = new AtomicInteger();

    private int id_ = -1;
    private String title_ = null;
    private byte[] image_ = null;
    private int position_ = -1;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("title").notNull(true).maxLength(40).listed(true));
        addConstraint(new ConstrainedProperty("image").file(true));
        addConstraint(new ConstrainedProperty("position").ordinal(true));
    }

    public void setId(int id) { id_ = id; }
    public int getId() { return id_; }
    public void setTitle(String title) { title_ = title; }
    public String getTitle() { return title_; }
    public void setPosition(int position) { position_ = position; }
    public int getPosition() { return position_; }
    public byte[] getImage() { return image_; }

    public void setImage(byte[] image) {
        if (image != null) {
            LOADED.incrementAndGet();
        }
        image_ = image;
    }
}
