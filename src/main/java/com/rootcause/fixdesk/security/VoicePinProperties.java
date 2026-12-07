package com.rootcause.fixdesk.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code fixdesk.voice-pin.*}: how long the PIN is that staff say on a
 * voice call before an action is approved. Initial values, tuned in testing.
 */
@ConfigurationProperties(prefix = "fixdesk.voice-pin")
public record VoicePinProperties(@DefaultValue("6") int minLength, @DefaultValue("8") int maxLength) {

    public VoicePinProperties {
        // The PIN is stored with BCrypt, which reads at most PasswordService.MAX_LENGTH bytes.
        if (minLength < 1 || maxLength < minLength || maxLength > PasswordService.MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "fixdesk.voice-pin: min-length must be at least 1 and max-length between min-length and "
                            + PasswordService.MAX_LENGTH);
        }
    }
}
