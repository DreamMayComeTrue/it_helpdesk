package com.rootcause.fixdesk.ticket;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The fields the reporter may change while the ticket is still open. The reporter,
 * status and priority are never taken from a form, and the two safety answers are
 * fixed once the ticket is submitted (they may already have started an escalation).
 */
public class TicketEditForm {

    static final String CATEGORY_REQUIRED = "Choose a category.";
    static final String LOCATION_REQUIRED = "Choose a location.";

    // One message per field: the controller's binder turns nothing typed into null, which
    // @NotBlank reports and @Size leaves alone. An empty string would fail both rules.
    @NotBlank(message = "Enter a short title.")
    @Size(min = 5, max = 150, message = "Title must be 5 to 150 characters.")
    private String title;

    @NotBlank(message = "Describe the problem.")
    @Size(min = 10, max = 5000, message = "Description must be 10 to 5000 characters.")
    private String description;

    @NotNull(message = CATEGORY_REQUIRED)
    private Long categoryId;

    @NotNull(message = LOCATION_REQUIRED)
    private Long locationId;

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Long getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(Long categoryId) {
        this.categoryId = categoryId;
    }

    public Long getLocationId() {
        return locationId;
    }

    public void setLocationId(Long locationId) {
        this.locationId = locationId;
    }
}
