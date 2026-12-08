package com.rootcause.fixdesk.report;

/**
 * One bar or slice: how many tickets have this value.
 *
 * @param key    the stored value (OPEN, HIGH, RULES) or a category name; null for "no value yet"
 * @param label  what the page shows
 * @param colour a Bootstrap colour name (primary, success, warning, danger, info, secondary, dark),
 *               or null to let the chart take the next colour of its palette
 */
public record CountRow(String key, String label, long count, String colour) {
}
