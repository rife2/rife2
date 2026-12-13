/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

public class MenuItem extends MetaData {
    private Integer id_;
    private String label_;
    private String url_;
    private boolean shown_ = true;
    private int ordinal_ = -1;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("label").notNull(true).notEmpty(true).maxLength(30).listed(true).position(0));
        addConstraint(new ConstrainedProperty("url").name("Address").notNull(true).url(true).maxLength(120).listed(true).position(1));
        addConstraint(new ConstrainedProperty("shown").listed(true).position(2));
        addConstraint(new ConstrainedProperty("ordinal").ordinal(true));
    }

    public void    setId(Integer id)       { id_ = id; }
    public Integer getId()                 { return id_; }
    public void    setLabel(String label)  { label_ = label; }
    public String  getLabel()              { return label_; }
    public void    setUrl(String url)      { url_ = url; }
    public String  getUrl()                { return url_; }
    public void    setShown(boolean shown) { shown_ = shown; }
    public boolean isShown()               { return shown_; }
    public void    setOrdinal(int ordinal) { ordinal_ = ordinal; }
    public int     getOrdinal()            { return ordinal_; }
}
