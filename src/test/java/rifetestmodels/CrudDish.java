/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

public class CrudDish extends MetaData {
    private int id_ = -1;
    private String menu_ = null;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("menu").maxLength(50).listed(true));
    }

    public void setId(int id) { id_ = id; }
    public int getId() { return id_; }
    public void setMenu(String menu) { menu_ = menu; }
    public String getMenu() { return menu_; }
}
