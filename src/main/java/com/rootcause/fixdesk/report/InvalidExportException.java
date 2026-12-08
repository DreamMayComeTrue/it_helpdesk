package com.rootcause.fixdesk.report;

/**
 * The download that was asked for cannot be made: the export type is not one of
 * the known ones, or the dates of the range were refused. Nothing else is
 * reported with this exception, so the controller can answer it with the
 * "check the dates and the export type" notice and nothing else with that.
 */
public class InvalidExportException extends RuntimeException {

    public InvalidExportException(String message) {
        super(message);
    }
}
