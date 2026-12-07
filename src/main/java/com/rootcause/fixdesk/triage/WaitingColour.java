package com.rootcause.fixdesk.triage;

/**
 * How long a ticket has waited, measured against the limits of its priority.
 * The label is always shown next to the colour, so the page can be read without it.
 */
public enum WaitingColour {

    GREEN("Green"),
    AMBER("Amber"),
    RED("Red");

    private final String label;

    WaitingColour(String label) {
        this.label = label;
    }

    /** The word shown inside the badge. */
    public String label() {
        return label;
    }
}
