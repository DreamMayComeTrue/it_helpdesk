package com.rootcause.fixdesk.triage;

/** The values of tickets.urgency_level, least urgent first. The queue lists the most urgent first. */
public enum UrgencyLevel {

    NONE(0),
    ACCESS_CRITICAL(1),
    LIFE_SAFETY(2);

    private final int rank;

    UrgencyLevel(int rank) {
        this.rank = rank;
    }

    /** 0 for NONE, 1 for ACCESS_CRITICAL, 2 for LIFE_SAFETY. */
    public int rank() {
        return rank;
    }

    /** The level for a value read from the database; null and anything unknown count as NONE. */
    public static UrgencyLevel of(String value) {
        for (UrgencyLevel known : values()) {
            if (known.name().equals(value)) {
                return known;
            }
        }
        return NONE;
    }

    /** The more urgent of the two. */
    public static UrgencyLevel max(UrgencyLevel a, UrgencyLevel b) {
        return a.rank >= b.rank ? a : b;
    }
}
