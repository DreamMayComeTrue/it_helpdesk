package com.rootcause.fixdesk.user;

import jakarta.validation.constraints.NotBlank;

/** A staff member sets their voice PIN. The current password proves it is really them. */
public class VoicePinForm {

    @NotBlank(message = "Enter your current password.")
    private String currentPassword;

    /** Digits, length and guessability are checked by VoicePinPolicy, so the limits stay configurable. */
    @NotBlank(message = "Enter a PIN.")
    private String pin;

    @NotBlank(message = "Enter the PIN again.")
    private String confirmPin;

    public String getCurrentPassword() {
        return currentPassword;
    }

    public void setCurrentPassword(String currentPassword) {
        this.currentPassword = currentPassword;
    }

    public String getPin() {
        return pin;
    }

    public void setPin(String pin) {
        this.pin = pin;
    }

    public String getConfirmPin() {
        return confirmPin;
    }

    public void setConfirmPin(String confirmPin) {
        this.confirmPin = confirmPin;
    }
}
