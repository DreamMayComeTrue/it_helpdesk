package com.rootcause.fixdesk.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** The incidents.* settings: their defaults, their names in a properties file and their limits. */
class IncidentPropertiesTest {

    private static final Path EXAMPLE = Path.of("src", "main", "resources", "application.properties.example");

    private static IncidentProperties bind(Map<String, String> properties) {
        String prefix = IncidentProperties.class.getAnnotation(ConfigurationProperties.class).prefix();
        return new Binder(new MapConfigurationPropertySource(properties))
                .bindOrCreate(prefix, Bindable.of(IncidentProperties.class));
    }

    @Test
    void withoutAnySettingTheWindowIsTwoHoursAndTwoReportsAreEnough() {
        IncidentProperties properties = bind(Map.of());

        assertThat(properties.suggest().windowMinutes()).isEqualTo(120);
        assertThat(properties.suggest().minReports()).isEqualTo(2);
    }

    @Test
    void theSettingsAreReadFromTheirNamesInThePropertiesFile() {
        IncidentProperties properties = bind(Map.of("incidents.suggest.window-minutes", "45",
                "incidents.suggest.min-reports", "3"));

        assertThat(properties.suggest().windowMinutes()).isEqualTo(45);
        assertThat(properties.suggest().minReports()).isEqualTo(3);
    }

    @Test
    void oneSettingAloneKeepsTheDefaultOfTheOther() {
        assertThat(bind(Map.of("incidents.suggest.window-minutes", "0")).suggest())
                .isEqualTo(new IncidentProperties.Suggest(0, 2));
    }

    @Test
    void aNegativeWindowOrFewerThanTwoReportsStopsTheStart() {
        assertThatThrownBy(() -> new IncidentProperties.Suggest(-1, 2)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incidents.suggest.window-minutes");
        assertThatThrownBy(() -> new IncidentProperties.Suggest(120, 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("incidents.suggest.min-reports");
        assertThatThrownBy(() -> bind(Map.of("incidents.suggest.min-reports", "1")))
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void theExampleFileNamesBothSettingsWithTheirDefaults() throws IOException {
        List<String> lines = Files.readAllLines(EXAMPLE, StandardCharsets.UTF_8);

        assertThat(lines).contains("incidents.suggest.window-minutes=120", "incidents.suggest.min-reports=2");
    }

    @Test
    void everyCommentInTheExampleFileIsOnItsOwnLine() throws IOException {
        // An inline "#" would become part of the value.
        assertThat(Files.readAllLines(EXAMPLE, StandardCharsets.UTF_8))
                .filteredOn(line -> !line.isBlank() && !line.stripLeading().startsWith("#"))
                .filteredOn(line -> line.startsWith("incidents.") || line.startsWith("triage.")
                        || line.startsWith("ollama."))
                .isNotEmpty()
                .noneMatch(line -> line.contains("#"));
    }
}
