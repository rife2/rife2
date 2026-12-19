/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.util.concurrent.atomic.AtomicInteger;

public class CrudDocument extends MetaData {
    // counts the contents that were read into a document, so that a test
    // can tell whether a page loaded them
    public static final AtomicInteger LOADED = new AtomicInteger();

    private int id_ = -1;
    private String title_ = null;
    private byte[] content_ = null;
    private String attachment_ = null;
    private java.util.List<CrudReceipt> receipts_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("title").notNull(true).maxLength(60).listed(true).position(0));
        addConstraint(new ConstrainedProperty("content").file(true).listed(true).position(1));
        addConstraint(new ConstrainedProperty("attachment").file(true).maxLength(100).position(2));
        addConstraint(new ConstrainedProperty("receipts").manyToOneAssociation("document"));
    }

    public void setId(int id) {
        id_ = id;
    }

    public int getId() {
        return id_;
    }

    public void setTitle(String title) {
        title_ = title;
    }

    public String getTitle() {
        return title_;
    }

    public void setContent(byte[] content) {
        if (content != null) {
            LOADED.incrementAndGet();
        }
        content_ = content;
    }

    public byte[] getContent() {
        return content_;
    }

    public void setAttachment(String attachment) {
        attachment_ = attachment;
    }

    public String getAttachment() {
        return attachment_;
    }

    public void setReceipts(java.util.List<CrudReceipt> receipts) {
        receipts_ = receipts;
    }

    public java.util.List<CrudReceipt> getReceipts() {
        return receipts_;
    }
}
