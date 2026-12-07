package com.rootcause.fixdesk.workflow;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code incidents.*}: when tickets are suggested as one incident.
 * The values are initial ones, tuned in application.properties and never
 * hard-coded in the code that uses them.
 */
@ConfigurationProperties(prefix = "incidents")
public record IncidentProperties(@DefaultValue Suggest suggest) {

    /**
     * @param windowMinutes tickets at the same location and in the same category count as
     *                      close in time when each was reported within this many minutes of
     *                      the newest one. Measured between the tickets, not against now.
     * @param minReports    the fewest tickets that make a suggestion
     */
    public record Suggest(@DefaultValue("120") int windowMinutes, @DefaultValue("2") int minReports) {

        public Suggest {
            if (windowMinutes < 0) {
                throw new IllegalStateException("incidents.suggest.window-minutes must not be negative");
            }
            if (minReports < 2) {
                throw new IllegalStateException("incidents.suggest.min-reports must be at least 2");
            }
        }
    }
}
