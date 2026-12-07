package com.rootcause.fixdesk.ticket;

import java.util.List;

public interface CategoryDao {

    /** Every category, by name. */
    List<Category> findAll();

    boolean exists(long id);
}
