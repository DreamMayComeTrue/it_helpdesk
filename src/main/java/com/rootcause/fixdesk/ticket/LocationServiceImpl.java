package com.rootcause.fixdesk.ticket;

import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class LocationServiceImpl implements LocationService {

    private static final String ENTITY = "LOCATION";
    /** Column sizes: locations.name and building are VARCHAR(100), critical_note is VARCHAR(255). */
    private static final int NAME_MAX = 100;
    private static final int NOTE_MAX = 255;

    private final LocationDao locationDao;
    private final AuditService auditService;

    public LocationServiceImpl(LocationDao locationDao, AuditService auditService) {
        this.locationDao = locationDao;
        this.auditService = auditService;
    }

    /** What is stored: trimmed text, and a note only when the location is critical. */
    private record Values(String name, String building, boolean critical, String criticalNote, boolean hidden) {

        static Values of(LocationForm form) {
            String note = form.getCriticalNote() == null ? "" : form.getCriticalNote().trim();
            if (note.length() > NOTE_MAX) {
                throw new IllegalArgumentException("Location note is too long");
            }
            if (form.isCritical() && note.isEmpty()) {
                throw new IllegalArgumentException("A critical location needs a note");
            }
            return new Values(text(form.getName(), "name"), text(form.getBuilding(), "building"),
                    form.isCritical(), form.isCritical() ? note : null, form.isHidden());
        }

        /** Flags only: names and notes are in the locations table, not in the log. */
        String auditDetail() {
            return "critical=" + critical + " hidden=" + hidden;
        }
    }

    @Override
    public List<Location> listAll() {
        return locationDao.findAll();
    }

    @Override
    public LocationForm formFor(long id) {
        Location location = load(id);
        LocationForm form = new LocationForm();
        form.setName(location.name());
        form.setBuilding(location.building());
        form.setCritical(location.critical());
        form.setCriticalNote(location.criticalNote());
        form.setHidden(location.hidden());
        return form;
    }

    @Override
    public long create(SessionUser actor, LocationForm form, String ip) {
        requireAdmin(actor);
        Values values = Values.of(form);
        long id;
        try {
            id = locationDao.insert(values.name(), values.building(), values.critical(), values.criticalNote(),
                    values.hidden());
        } catch (DuplicateKeyException e) {
            throw new DuplicateLocationException();
        }
        auditService.log(actor.id(), "LOCATION_CREATED", ENTITY, id, values.auditDetail(), ip);
        return id;
    }

    @Override
    public void update(SessionUser actor, long id, LocationForm form, String ip) {
        requireAdmin(actor);
        load(id);
        Values values = Values.of(form);
        try {
            locationDao.update(id, values.name(), values.building(), values.critical(), values.criticalNote(),
                    values.hidden());
        } catch (DuplicateKeyException e) {
            throw new DuplicateLocationException();
        }
        auditService.log(actor.id(), "LOCATION_UPDATED", ENTITY, id, values.auditDetail(), ip);
    }

    private Location load(long id) {
        return locationDao.findById(id).orElseThrow(() -> new NotFoundException("Location not found"));
    }

    /** RoleGuard already keeps other roles off /admin/**; this is the second lock. */
    private static void requireAdmin(SessionUser actor) {
        if (actor == null || !actor.isAdmin()) {
            throw new ForbiddenException("Only admins manage locations");
        }
    }

    /** Trimmed text that is not empty and fits its column; the controller has already told the admin why. */
    private static String text(String value, String field) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty() || trimmed.length() > NAME_MAX) {
            throw new IllegalArgumentException("Location " + field + " is missing or too long");
        }
        return trimmed;
    }
}
