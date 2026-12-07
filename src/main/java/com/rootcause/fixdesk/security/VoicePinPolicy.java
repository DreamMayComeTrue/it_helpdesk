package com.rootcause.fixdesk.security;

import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * The rule for a staff voice PIN: digits only, a length from the configuration, and
 * not one of the PINs people guess first (one digit repeated, or a run up or down).
 * The PIN itself is never logged and never put into a message.
 */
@Component
public class VoicePinPolicy {

    private static final String DIGITS_ONLY = "PIN must contain digits only.";
    private static final String TOO_EASY = "Choose a PIN that is harder to guess.";

    private final int minLength;
    private final int maxLength;

    public VoicePinPolicy(VoicePinProperties properties) {
        this.minLength = properties.minLength();
        this.maxLength = properties.maxLength();
    }

    /** Returns a message when the PIN breaks the rule, or empty when it is fine. */
    public Optional<String> validate(String pin) {
        if (pin == null || pin.isEmpty() || !pin.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return Optional.of(DIGITS_ONLY);
        }
        if (pin.length() < minLength || pin.length() > maxLength) {
            return Optional.of("PIN must be " + lengthRule() + ".");
        }
        if (isOneDigitRepeated(pin) || isRun(pin, 1) || isRun(pin, -1)) {
            return Optional.of(TOO_EASY);
        }
        return Optional.empty();
    }

    /** The configured length in words, for example "6 to 8 digits". */
    public String lengthRule() {
        return (minLength == maxLength ? String.valueOf(minLength) : minLength + " to " + maxLength) + " digits";
    }

    private static boolean isOneDigitRepeated(String pin) {
        return pin.chars().allMatch(c -> c == pin.charAt(0));
    }

    /** True when every digit is the one before it plus {@code step}: 123456 (step 1) or 987654 (step -1). */
    private static boolean isRun(String pin, int step) {
        for (int i = 1; i < pin.length(); i++) {
            if (pin.charAt(i) - pin.charAt(i - 1) != step) {
                return false;
            }
        }
        return true;
    }
}
