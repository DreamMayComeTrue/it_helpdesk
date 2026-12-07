package com.rootcause.fixdesk.ticket;

/** A location was refused because its building already has a location with the same name. */
public class DuplicateLocationException extends RuntimeException {

    public DuplicateLocationException() {
        super("Building already has a location with this name");
    }
}
