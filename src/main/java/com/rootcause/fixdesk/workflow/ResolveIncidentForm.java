package com.rootcause.fixdesk.workflow;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The note given with "Resolve all": it becomes the resolution note of every linked ticket that is resolved. */
public class ResolveIncidentForm {

    public static final String NOTE_REQUIRED = "Describe the fix.";
    public static final String NOTE_LENGTH = "Use 5 to 500 characters.";

    @NotNull(message = NOTE_REQUIRED)
    @Size(min = 5, max = 500, message = NOTE_LENGTH)
    private String resolutionNote;

    public String getResolutionNote() {
        return resolutionNote;
    }

    public void setResolutionNote(String resolutionNote) {
        this.resolutionNote = resolutionNote;
    }
}
