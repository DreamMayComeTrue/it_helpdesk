package com.rootcause.fixdesk.report;

/** The ticket list of the chosen range has more rows than one download may hold. */
public class ExportTooLargeException extends RuntimeException {

    public ExportTooLargeException(String message) {
        super(message);
    }
}
