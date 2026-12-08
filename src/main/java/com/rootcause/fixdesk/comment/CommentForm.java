package com.rootcause.fixdesk.comment;

import java.io.Serializable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * What a person posts to add a comment: the text only. The ticket comes from the
 * URL and the author from the session. Serializable because it travels in a
 * flash attribute when it has errors.
 */
public class CommentForm implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final int BODY_MAX = 2000;
    public static final String BODY_REQUIRED = "Write a comment before posting.";
    public static final String BODY_TOO_LONG = "A comment can be at most 2000 characters.";

    @NotBlank(message = BODY_REQUIRED)
    @Size(max = BODY_MAX, message = BODY_TOO_LONG)
    private String body;

    public String getBody() {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
    }
}
