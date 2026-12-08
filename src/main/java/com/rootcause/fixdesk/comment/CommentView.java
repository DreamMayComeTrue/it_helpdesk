package com.rootcause.fixdesk.comment;

import java.time.LocalDateTime;

/**
 * One comment as the ticket page shows it. Built by the DAO from the comments
 * table and the author's row; never bound from a form. The body is user text:
 * a template shows it with th:text only.
 *
 * @param authorRole the value of users.role: USER, TECHNICIAN or ADMIN
 */
public record CommentView(long id, String authorName, String authorRole, String body, LocalDateTime createdAt) {

    /** The role as a word for the badge next to the name; an unknown value is shown as "Other". */
    public String roleLabel() {
        if ("USER".equals(authorRole)) {
            return "User";
        }
        if ("TECHNICIAN".equals(authorRole)) {
            return "Technician";
        }
        if ("ADMIN".equals(authorRole)) {
            return "Admin";
        }
        return "Other";
    }
}
