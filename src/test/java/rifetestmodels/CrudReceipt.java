/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.util.concurrent.atomic.AtomicInteger;

public class CrudReceipt extends MetaData {
    // counts the scans that were read into a receipt, so that a test can
    // tell whether a page loaded them
    public static final AtomicInteger LOADED = new AtomicInteger();

    private int id_ = -1;
    private String label_ = null;
    private byte[] scan_ = null;
    private CrudDocument document_ = null;
    private Integer copyOf_ = null;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("label").notNull(true).maxLength(60).listed(true).position(0));
        addConstraint(new ConstrainedProperty("scan").file(true).notNull(true).position(1));
        addConstraint(new ConstrainedProperty("document").manyToOne().position(2));
        addConstraint(new ConstrainedProperty("copyOf").manyToOne(CrudDocument.class, "id").listed(true).position(3));
    }

    public void setId(int id) {
        id_ = id;
    }

    public int getId() {
        return id_;
    }

    public void setLabel(String label) {
        label_ = label;
    }

    public String getLabel() {
        return label_;
    }

    public void setScan(byte[] scan) {
        if (scan != null) {
            LOADED.incrementAndGet();
        }
        scan_ = scan;
    }

    public byte[] getScan() {
        return scan_;
    }

    public void setCopyOf(Integer copyOf) {
        copyOf_ = copyOf;
    }

    public Integer getCopyOf() {
        return copyOf_;
    }

    public void setDocument(CrudDocument document) {
        document_ = document;
    }

    public CrudDocument getDocument() {
        return document_;
    }
}
