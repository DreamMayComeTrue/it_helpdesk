package com.rootcause.fixdesk.triage;

import jakarta.validation.constraints.NotNull;

/** The technician chosen on the assign page. The ticket comes from the URL. */
public class AssignForm {

    public static final String TECHNICIAN_REQUIRED = "Choose a technician.";
    public static final String TECHNICIAN_UNKNOWN = "Choose a technician from the list.";

    @NotNull(message = TECHNICIAN_REQUIRED)
    private Long technicianId;

    public Long getTechnicianId() {
        return technicianId;
    }

    public void setTechnicianId(Long technicianId) {
        this.technicianId = technicianId;
    }
}
