package com.rootcause.fixdesk.user;

import jakarta.validation.constraints.NotBlank;

/** A new account made by an admin: the editable fields plus the first password. */
public class AdminUserCreateForm extends AdminUserEditForm {

    /** The length rule is checked by PasswordService, so its limits stay configurable. */
    @NotBlank(message = "Enter a password.")
    private String password;

    @NotBlank(message = "Enter the password again.")
    private String confirmPassword;

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getConfirmPassword() {
        return confirmPassword;
    }

    public void setConfirmPassword(String confirmPassword) {
        this.confirmPassword = confirmPassword;
    }
}
