/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

public class CrudEmail extends MetaData {
    private Integer id_;
    private String email_;
    private CrudFriend friend_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("email").notNull(true).maxLength(50).listed(true));
        addConstraint(new ConstrainedProperty("friend").manyToOne().listed(true));
    }

    public void setId(Integer id) { id_ = id; }
    public Integer getId() { return id_; }
    public void setEmail(String email) { email_ = email; }
    public String getEmail() { return email_; }
    public void setFriend(CrudFriend friend) { friend_ = friend; }
    public CrudFriend getFriend() { return friend_; }
}
