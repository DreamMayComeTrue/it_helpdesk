package com.rootcause.fixdesk.ticket;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * A location as the admin edits it. A critical location needs a note that says why
 * (for example "only access to floors 2 to 5"): staff read it when an urgent ticket arrives.
 */
public class LocationForm {

    static final String CRITICAL_CHOICE = "Choose whether this location is critical.";
    static final String HIDDEN_CHOICE = "Choose whether this location is hidden.";

    @NotBlank(message = "Enter a name.")
    @Size(max = 100, message = "Name must be at most 100 characters.")
    private String name;

    @NotBlank(message = "Enter a building.")
    @Size(max = 100, message = "Building must be at most 100 characters.")
    private String building;

    private boolean critical;

    @Size(max = 255, message = "Note must be at most 255 characters.")
    private String criticalNote;

    private boolean hidden;

    /** Checked on the whole form; the page shows its message under the note field. */
    @AssertTrue(message = "Explain why this location is critical.")
    public boolean isNoteGivenWhenCritical() {
        return !critical || (criticalNote != null && !criticalNote.isBlank());
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getBuilding() {
        return building;
    }

    public void setBuilding(String building) {
        this.building = building;
    }

    public boolean isCritical() {
        return critical;
    }

    public void setCritical(boolean critical) {
        this.critical = critical;
    }

    public String getCriticalNote() {
        return criticalNote;
    }

    public void setCriticalNote(String criticalNote) {
        this.criticalNote = criticalNote;
    }

    public boolean isHidden() {
        return hidden;
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;
    }
}
