/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.math.BigDecimal;

public class Product extends MetaData {
    private Integer id_;
    private String name_;
    private String sku_;
    private BigDecimal price_;
    private int stock_;
    private Integer categoryId_;
    private boolean active_ = true;
    private String description_;
    private String photo_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("name").notNull(true).notEmpty(true).maxLength(60).listed(true).position(0));
        addConstraint(new ConstrainedProperty("sku").name("SKU").notNull(true).regexp("[A-Z]{3}-[0-9]{4}").maxLength(8).unique(true).listed(true).position(1));
        addConstraint(new ConstrainedProperty("categoryId").name("Category").notNull(true).manyToOne(Category.class, "id").listed(true).position(2));
        addConstraint(new ConstrainedProperty("price").notNull(true).precision(8).scale(2).rangeBegin(new BigDecimal("0.00")).listed(true).position(3));
        addConstraint(new ConstrainedProperty("stock").rangeBegin(0).listed(true).position(4));
        addConstraint(new ConstrainedProperty("active").defaultValue(true).listed(true).position(5));
        addConstraint(new ConstrainedProperty("description").maxLength(1000));
        addConstraint(new ConstrainedProperty("photo").file(true).maxLength(20));
    }

    public void       setId(Integer id)                  { id_ = id; }
    public Integer    getId()                            { return id_; }
    public void       setName(String name)               { name_ = name; }
    public String     getName()                          { return name_; }
    public void       setSku(String sku)                 { sku_ = sku; }
    public String     getSku()                           { return sku_; }
    public void       setPrice(BigDecimal price)         { price_ = price; }
    public BigDecimal getPrice()                         { return price_; }
    public void       setStock(int stock)                { stock_ = stock; }
    public int        getStock()                         { return stock_; }
    public void       setCategoryId(Integer categoryId)  { categoryId_ = categoryId; }
    public Integer    getCategoryId()                    { return categoryId_; }
    public void       setActive(boolean active)          { active_ = active; }
    public boolean    isActive()                         { return active_; }
    public void       setDescription(String description) { description_ = description; }
    public String     getDescription()                   { return description_; }
    public void       setPhoto(String photo)             { photo_ = photo; }
    public String     getPhoto()                         { return photo_; }
}
