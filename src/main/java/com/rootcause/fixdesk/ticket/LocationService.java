package com.rootcause.fixdesk.ticket;

import java.util.List;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * The admin's locations page (Module 2). Locations are never deleted, because
 * tickets refer to them: a location that should no longer be offered is hidden.
 */
public interface LocationService {

    /** Every location, hidden ones too, by building and name. */
    List<Location> listAll();

    /**
     * The current values of a location, for the edit form.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException when the location does not exist
     */
    LocationForm formFor(long id);

    /**
     * @return the new location's id
     * @throws DuplicateLocationException when the building already has a location with this name
     * @throws IllegalArgumentException   when a value is missing or too long, or a critical location
     *                                    has no note (the controller has already told the admin why)
     */
    long create(SessionUser actor, LocationForm form, String ip);

    /**
     * @throws com.rootcause.fixdesk.common.NotFoundException when the location does not exist
     * @throws DuplicateLocationException when the building already has another location with this name
     */
    void update(SessionUser actor, long id, LocationForm form, String ip);
}
