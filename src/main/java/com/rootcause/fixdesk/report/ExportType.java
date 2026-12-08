package com.rootcause.fixdesk.report;

import java.util.Optional;

/** What can be downloaded. The request names one of these keys exactly; anything else is refused. */
public enum ExportType {

    SUMMARY("summary"),
    TICKETS("tickets");

    private final String key;

    ExportType(String key) {
        this.key = key;
    }

    /** The value of the form field and the word in the file name. */
    public String key() {
        return key;
    }

    public static Optional<ExportType> of(String key) {
        for (ExportType type : values()) {
            if (type.key.equals(key)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}
