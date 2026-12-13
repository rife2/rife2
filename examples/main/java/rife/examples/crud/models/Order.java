/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.Date;

public class Order extends MetaData {
    private Integer id_;
    private String reference_;
    private String customerEmail_;
    private BigDecimal total_;
    private String status_ = "new";
    private Date placedOn_;
    private String notes_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("reference").notNull(true).notEmpty(true).maxLength(12).unique(true).listed(true).position(0));
        addConstraint(new ConstrainedProperty("customerEmail").name("Customer").notNull(true).email(true).maxLength(80).listed(true).position(1));
        addConstraint(new ConstrainedProperty("placedOn").notNull(true).format(new SimpleDateFormat("yyyy-MM-dd")).listed(true).position(2));
        addConstraint(new ConstrainedProperty("total").notNull(true).precision(8).scale(2).rangeBegin(new BigDecimal("0.00")).listed(true).position(3));
        addConstraint(new ConstrainedProperty("status").notNull(true).inList("new", "paid", "shipped", "cancelled").maxLength(10).defaultValue("new").editable(false).listed(true).position(4));
        addConstraint(new ConstrainedProperty("notes").maxLength(1000));
    }

    public void       setId(Integer id)                      { id_ = id; }
    public Integer    getId()                                { return id_; }
    public void       setReference(String reference)         { reference_ = reference; }
    public String     getReference()                         { return reference_; }
    public void       setCustomerEmail(String customerEmail) { customerEmail_ = customerEmail; }
    public String     getCustomerEmail()                     { return customerEmail_; }
    public void       setTotal(BigDecimal total)             { total_ = total; }
    public BigDecimal getTotal()                             { return total_; }
    public void       setStatus(String status)               { status_ = status; }
    public String     getStatus()                            { return status_; }
    public void       setPlacedOn(Date placedOn)             { placedOn_ = placedOn; }
    public Date       getPlacedOn()                          { return placedOn_; }
    public void       setNotes(String notes)                 { notes_ = notes; }
    public String     getNotes()                             { return notes_; }
}
