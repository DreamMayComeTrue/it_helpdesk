package com.rootcause.fixdesk.workflow;

import java.io.Serializable;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The reporter's rating of a closed ticket: 1 to 5 and an optional comment.
 * Serializable because it travels in a flash attribute when it has errors.
 */
public class RateForm implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final String RATING_REQUIRED = "Choose a rating from 1 to 5.";
    public static final String COMMENT_TOO_LONG = "Keep the comment to 500 characters or fewer.";

    @NotNull(message = RATING_REQUIRED)
    @Min(value = 1, message = RATING_REQUIRED)
    @Max(value = 5, message = RATING_REQUIRED)
    private Integer rating;

    @Size(max = 500, message = COMMENT_TOO_LONG)
    private String comment;

    public Integer getRating() {
        return rating;
    }

    public void setRating(Integer rating) {
        this.rating = rating;
    }

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }
}
