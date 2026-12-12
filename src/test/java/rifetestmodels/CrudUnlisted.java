/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.MetaData;

public class CrudUnlisted extends MetaData {
    private int id_ = -1;
    private String name_ = null;

    public void activateMetaData() {
    }

    public void setId(int id) { id_ = id; }
    public int getId() { return id_; }
    public void setName(String name) { name_ = name; }
    public String getName() { return name_; }
}
