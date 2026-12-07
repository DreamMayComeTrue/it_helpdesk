package com.rootcause.fixdesk.workflow;

import java.io.Serializable;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * What a staff member posts to move a ticket on: the status asked for and a note.
 * The note is the resolution note for RESOLVED and an optional remark for CLOSED.
 * Serializable because it travels in a flash attribute when it has errors.
 */
public class StatusForm implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final String STATUS_REQUIRED = "Choose a status.";
    public static final String STATUS_UNKNOWN = "Choose a valid status.";
    public static final String NOTE_TOO_LONG = "Keep the note to 500 characters or fewer.";
    public static final String NOTE_REQUIRED = "Describe the fix in at least 5 characters.";
    public static final int RESOLVE_NOTE_MIN = 5;

    /** Only the three statuses a staff member can set; the service refuses everything else again. */
    @NotNull(message = STATUS_REQUIRED)
    @Pattern(regexp = "IN_PROGRESS|RESOLVED|CLOSED", message = STATUS_UNKNOWN)
    private String toStatus;

    @Size(max = 500, message = NOTE_TOO_LONG)
    private String note;

    public String getToStatus() {
        return toStatus;
    }

    public void setToStatus(String toStatus) {
        this.toStatus = toStatus;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }
}
