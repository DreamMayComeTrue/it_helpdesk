package com.rootcause.fixdesk.ticket;

import java.util.List;
import java.util.Optional;

public interface LocationDao {

    /** Every location, hidden ones too (admin list). */
    List<Location> findAll();

    /** The locations offered on the ticket form. */
    List<Location> findVisible();

    Optional<Location> findById(long id);

    /** False when the location is hidden or does not exist. */
    boolean isVisible(long id);

    /** Inserts a location and returns the new id. A second location with the same building and name is refused. */
    long insert(String name, String building, boolean critical, String criticalNote, boolean hidden);

    /** @return the number of rows changed (0 when the location does not exist) */
    int update(long id, String name, String building, boolean critical, String criticalNote, boolean hidden);
}
