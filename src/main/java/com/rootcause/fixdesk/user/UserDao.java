package com.rootcause.fixdesk.user;

import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.Role;

public interface UserDao {

    Optional<User> findByEmail(String email);

    Optional<User> findById(long id);

    boolean existsByEmail(String email);

    /** False when the user is deactivated or does not exist. */
    boolean isActive(long id);

    /** Inserts an active user and returns the new id. */
    long insert(String name, String email, String passwordHash, Role role);

    // ---- profile ----

    /** The profile page data; the voice PIN is reported only as set or not set. */
    Optional<ProfileView> findProfile(long id);

    /** @return the number of rows changed (0 when the user does not exist) */
    int updatePasswordHash(long id, String hash);

    /** Stores the BCrypt hash of a staff voice PIN, or removes the PIN when {@code hashOrNull} is null. */
    int updateVoicePinHash(long id, String hashOrNull);

    // ---- admin user management ----

    /** Every account, admins first, then technicians, then users, each group by name. */
    List<User> findAll();

    /** True when an account other than {@code id} already has this email. */
    boolean existsByEmailForOtherUser(String email, long id);

    int updateNameEmailRole(long id, String name, String email, Role role);

    /** For a user who is no longer staff: removes the voice PIN and sets the duty status to OFF_DUTY. */
    int clearStaffFields(long id);

    /** Also sets the duty status to OFF_DUTY, so the escalation ladder never contacts the account. */
    int deactivate(long id);

    int reactivate(long id);

    /**
     * The ids of the active admins, with their rows locked until the transaction ends.
     * Call it only inside a transaction: it is what makes the last-admin check safe
     * against two changes at the same moment.
     */
    List<Long> lockActiveAdminIds();

    /**
     * Locks the row of this user until the transaction ends. Call it only inside a
     * transaction, and before any ticket row is changed in it. Module 4 takes this lock
     * before work on a ticket of the staff member starts or ends, so that two such
     * changes at the same moment settle the duty status one after the other.
     */
    void lockById(long id);

    // ---- duty status ----

    Optional<StaffDuty> findDuty(long id);

    /** Active technicians and admins only, by name. */
    List<StaffDuty> findActiveStaffDuty();

    /**
     * Guarded: only an active technician or admin is changed.
     *
     * @return the number of rows changed (0 when the user is not active staff or does not exist)
     */
    int updateDutyStatus(long id, String status);

    /**
     * Guarded twice: only an active technician or admin is changed, and only while the
     * duty status is still {@code expected}.
     *
     * @return the number of rows changed (0 when the status was a different one)
     */
    int updateDutyStatusIfCurrent(long id, String expected, String next);
}
