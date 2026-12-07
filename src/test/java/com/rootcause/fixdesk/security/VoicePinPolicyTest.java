package com.rootcause.fixdesk.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class VoicePinPolicyTest {

    private static final String DIGITS_ONLY = "PIN must contain digits only.";
    private static final String TOO_EASY = "Choose a PIN that is harder to guess.";

    private final VoicePinPolicy policy = new VoicePinPolicy(new VoicePinProperties(6, 8));

    // ---- the rule ----

    @ParameterizedTest
    @ValueSource(strings = {"482913", "4829135", "48291357", "135790", "112233", "123457", "654320", "000001"})
    void aPinOfDigitsWithTheRightLengthThatIsNotEasyToGuessIsAccepted(String pin) {
        assertThat(policy.validate(pin)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"12a456", "48 913", " 482913", "482913 ", "-48291", "4829.3", "", "٤٨٢٩١٣"})
    void anythingButPlainDigitsIsRefused(String pin) {
        assertThat(policy.validate(pin)).contains(DIGITS_ONLY);
    }

    @Test
    void aMissingPinIsRefused() {
        assertThat(policy.validate(null)).contains(DIGITS_ONLY);
    }

    @Test
    void aPinThatIsTooShortOrTooLongIsRefusedWithTheConfiguredLimits() {
        assertThat(policy.validate("12345")).contains("PIN must be 6 to 8 digits.");
        assertThat(policy.validate("123456789")).contains("PIN must be 6 to 8 digits.");
        assertThat(policy.validate("48291")).contains("PIN must be 6 to 8 digits.");
        assertThat(policy.validate("482913570")).contains("PIN must be 6 to 8 digits.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"111111", "00000000", "9999999"})
    void oneDigitRepeatedIsRefused(String pin) {
        assertThat(policy.validate(pin)).contains(TOO_EASY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"123456", "654321", "987654", "01234567", "3456789", "9876543"})
    void aRunUpOrDownIsRefused(String pin) {
        assertThat(policy.validate(pin)).contains(TOO_EASY);
    }

    @Test
    void noMessageEverRepeatsThePin() {
        for (String pin : new String[] {"12a456", "12345", "123456789", "111111", "123456", "654321"}) {
            assertThat(policy.validate(pin)).get().asString().doesNotContain(pin);
        }
    }

    // ---- the limits come from the configuration ----

    @Test
    void theLimitsComeFromTheProperties() {
        VoicePinPolicy fourToFive = new VoicePinPolicy(new VoicePinProperties(4, 5));

        assertThat(fourToFive.validate("4829")).isEmpty();
        assertThat(fourToFive.validate("48291")).isEmpty();
        assertThat(fourToFive.validate("482913")).contains("PIN must be 4 to 5 digits.");
        assertThat(fourToFive.validate("482")).contains("PIN must be 4 to 5 digits.");
        assertThat(fourToFive.lengthRule()).isEqualTo("4 to 5 digits");
        assertThat(policy.lengthRule()).isEqualTo("6 to 8 digits");
        assertThat(new VoicePinPolicy(new VoicePinProperties(6, 6)).validate("4829135")).contains("PIN must be 6 digits.");
    }

    @Test
    void thePropertiesDefaultToSixToEightAndBindFromTheirKeys() {
        VoicePinProperties defaults = new Binder(new MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("fixdesk.voice-pin", VoicePinProperties.class);
        VoicePinProperties configured = new Binder(new MapConfigurationPropertySource(Map.of(
                "fixdesk.voice-pin.min-length", "4", "fixdesk.voice-pin.max-length", "10")))
                .bind("fixdesk.voice-pin", VoicePinProperties.class).get();

        assertThat(defaults).isEqualTo(new VoicePinProperties(6, 8));
        assertThat(configured).isEqualTo(new VoicePinProperties(4, 10));
    }

    @Test
    void limitsThatMakeNoSenseStopTheApplicationAtStartup() {
        assertThatThrownBy(() -> new VoicePinProperties(0, 8)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VoicePinProperties(8, 6)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VoicePinProperties(6, 73)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theExampleConfigurationListsBothKeys() throws IOException {
        String example = Files.readString(Path.of("src/main/resources/application.properties.example"));

        assertThat(example).contains("fixdesk.voice-pin.min-length=6").contains("fixdesk.voice-pin.max-length=8");
    }
}
