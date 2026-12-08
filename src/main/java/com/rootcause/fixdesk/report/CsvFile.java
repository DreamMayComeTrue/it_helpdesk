package com.rootcause.fixdesk.report;

/**
 * A finished download.
 *
 * @param filename built from the export type and the validated dates only
 * @param body     UTF-8 with a byte order mark
 */
public record CsvFile(String filename, byte[] body) {
}
