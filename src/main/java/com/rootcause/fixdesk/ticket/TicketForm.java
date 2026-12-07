package com.rootcause.fixdesk.ticket;

import jakarta.validation.constraints.NotNull;

/**
 * The new-ticket form: the editable fields plus the two safety questions. Both
 * answers are Boolean with no default, so the reporter has to pick Yes or No.
 */
public class TicketForm extends TicketEditForm {

    static final String IN_DANGER_REQUIRED = "Tell us whether anyone is in danger right now.";
    static final String HAS_ALTERNATIVE_REQUIRED =
            "Tell us whether there is another way (for example stairs or another room).";

    @NotNull(message = IN_DANGER_REQUIRED)
    private Boolean formInDanger;

    @NotNull(message = HAS_ALTERNATIVE_REQUIRED)
    private Boolean formHasAlternative;

    public Boolean getFormInDanger() {
        return formInDanger;
    }

    public void setFormInDanger(Boolean formInDanger) {
        this.formInDanger = formInDanger;
    }

    public Boolean getFormHasAlternative() {
        return formHasAlternative;
    }

    public void setFormHasAlternative(Boolean formHasAlternative) {
        this.formHasAlternative = formHasAlternative;
    }
}
