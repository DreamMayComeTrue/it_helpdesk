package com.rootcause.fixdesk.user;

import com.rootcause.fixdesk.common.Role;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * What an admin may change on an existing account. Whether the account is active
 * is not a field here (it has its own deactivate and reactivate actions), and
 * neither are the user id or the password.
 */
public class AdminUserEditForm {

    static final String ROLE_REQUIRED = "Choose a role.";

    @NotBlank(message = "Enter a name.")
    @Size(max = 100, message = "Name must be at most 100 characters.")
    private String name;

    @NotBlank(message = "Enter an email.")
    @Email(message = "Enter a valid email address.")
    @Size(max = 150, message = "Email must be at most 150 characters.")
    private String email;

    @NotNull(message = ROLE_REQUIRED)
    private Role role;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        this.role = role;
    }
}
