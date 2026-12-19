/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.util.List;

public class CrudBinder extends MetaData {
    private int id_ = -1;
    private String name_ = null;
    private CrudDocument cover_ = null;
    private List<CrudDocument> documents_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("name").notNull(true).maxLength(60).listed(true).position(0));
        addConstraint(new ConstrainedProperty("cover").manyToOne().position(1));
        addConstraint(new ConstrainedProperty("documents").manyToMany().position(2));
    }

    public void setId(int id) { id_ = id; }
    public int getId() { return id_; }
    public void setName(String name) { name_ = name; }
    public String getName() { return name_; }
    public void setCover(CrudDocument cover) { cover_ = cover; }
    public CrudDocument getCover() { return cover_; }
    public void setDocuments(List<CrudDocument> documents) { documents_ = documents; }
    public List<CrudDocument> getDocuments() { return documents_; }
}
