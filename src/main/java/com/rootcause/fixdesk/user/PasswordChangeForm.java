package com.rootcause.fixdesk.user;

import jakarta.validation.constraints.NotBlank;

/** Change of the user's own password. The current password proves it is really them. */
public class PasswordChangeForm {

    @NotBlank(message = "Enter your current password.")
    private String currentPassword;

    /** The length rule is checked by PasswordService, so its limits stay configurable. */
    @NotBlank(message = "Enter a new password.")
    private String newPassword;

    @NotBlank(message = "Enter the new password again.")
    private String confirmPassword;

    public String getCurrentPassword() {
        return currentPassword;
    }

    public void setCurrentPassword(String currentPassword) {
        this.currentPassword = currentPassword;
    }

    public String getNewPassword() {
        return newPassword;
    }

    public void setNewPassword(String newPassword) {
        this.newPassword = newPassword;
    }

    public String getConfirmPassword() {
        return confirmPassword;
    }

    public void setConfirmPassword(String confirmPassword) {
        this.confirmPassword = confirmPassword;
    }
}
