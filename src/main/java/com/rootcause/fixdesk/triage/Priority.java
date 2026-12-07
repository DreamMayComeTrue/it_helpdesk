package com.rootcause.fixdesk.triage;

/**
 * The priorities an assessment or an admin can give a ticket, lowest first.
 * tickets.priority also holds PENDING while a ticket waits for its first
 * assessment; PENDING is not a priority anyone sets, so it is not listed here.
 */
public enum Priority {

    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High"),
    CRITICAL("Critical");

    private final String label;

    Priority(String label) {
        this.label = label;
    }

    /** The text shown to people. */
    public String label() {
        return label;
    }

    /** The next priority up; CRITICAL stays CRITICAL. */
    public Priority oneBandAbove() {
        return this == CRITICAL ? CRITICAL : values()[ordinal() + 1];
    }

    public boolean isBelow(Priority other) {
        return ordinal() < other.ordinal();
    }

    /** The priority for a value read from the database, or null for PENDING and anything unknown. */
    public static Priority parseOrNull(String value) {
        for (Priority known : values()) {
            if (known.name().equals(value)) {
                return known;
            }
        }
        return null;
    }
}
