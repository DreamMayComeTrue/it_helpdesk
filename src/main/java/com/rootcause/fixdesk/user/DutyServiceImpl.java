package com.rootcause.fixdesk.user;

import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;

import org.springframework.stereotype.Service;

@Service
public class DutyServiceImpl implements DutyService {

    private static final String NOT_ACTIVE_STAFF = "No active staff member with this id";

    private final UserDao userDao;
    private final AuditService auditService;

    public DutyServiceImpl(UserDao userDao, AuditService auditService) {
        this.userDao = userDao;
        this.auditService = auditService;
    }

    @Override
    public StaffDuty own(SessionUser actor) {
        StaffDuty duty = userDao.findDuty(actor.id()).orElseThrow(() -> new NotFoundException("User not found"));
        // The role as the database has it now, not the copy in the session.
        if (!duty.role().isStaff()) {
            throw new ForbiddenException("Only staff have a duty status");
        }
        return duty;
    }

    @Override
    public List<StaffDuty> allActiveStaff(SessionUser actor) {
        requireAdmin(actor);
        return userDao.findActiveStaffDuty();
    }

    @Override
    public void setOwn(SessionUser actor, DutyStatus status, String ip) {
        change(actor, actor.id(), status, ip);
    }

    @Override
    public void setFor(SessionUser actor, long targetUserId, DutyStatus status, String ip) {
        requireAdmin(actor);
        change(actor, targetUserId, status, ip);
    }

    private void change(SessionUser actor, long targetId, DutyStatus status, String ip) {
        if (status == null) {
            throw new IllegalArgumentException("No duty status chosen");
        }
        StaffDuty before = userDao.findDuty(targetId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        if (status.name().equals(before.dutyStatus())) {
            // Already set: nothing to write, so nothing to audit. The UPDATE's guard does not
            // run on this path, so the same rule is checked here.
            requireActiveStaff(targetId);
            return;
        }
        // The UPDATE itself only touches an active technician or admin: 0 rows means the target is neither.
        if (userDao.updateDutyStatus(targetId, status.name()) == 0) {
            throw new NotFoundException(NOT_ACTIVE_STAFF);
        }
        // Old and new status only. A reason is never asked for and never stored.
        auditService.log(actor.id(), "DUTY_STATUS_CHANGED", "USER", targetId,
                before.dutyStatus() + " -> " + status.name(), ip);
    }

    /** Only an active technician or admin has a duty status, whether or not it is about to change. */
    private void requireActiveStaff(long targetId) {
        boolean activeStaff = userDao.findById(targetId)
                .filter(user -> user.active() && user.role().isStaff())
                .isPresent();
        if (!activeStaff) {
            throw new NotFoundException(NOT_ACTIVE_STAFF);
        }
    }

    /** RoleGuard already keeps technicians off /duty/{userId}; this is the second lock. */
    private static void requireAdmin(SessionUser actor) {
        if (actor == null || !actor.isAdmin()) {
            throw new ForbiddenException("Only admins see or set the duty status of others");
        }
    }
}
