package com.rootcause.fixdesk.audit;

/** One choice of the actor filter: a user by id, shown by name and role. The email is never read. */
public record ActorOption(long id, String name, String role) {

    /** For example "Farid Rahman (TECHNICIAN, #2)". A name is text a person typed: th:text only. */
    public String label() {
        return name + " (" + role + ", #" + id + ")";
    }
}
