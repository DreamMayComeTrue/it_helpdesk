package com.rootcause.fixdesk.kb;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * What a technician or an admin types to write or edit an article: a title, a
 * category and the text. The author comes from the session, the article from the
 * URL, a new article is always a draft, and the view count belongs to the
 * readers: none of them is ever taken from a request.
 */
public class KbArticleForm {

    public static final int TITLE_MIN = 5;
    public static final int TITLE_MAX = 150;
    public static final int BODY_MIN = 20;
    public static final int BODY_MAX = 10000;

    public static final String TITLE_REQUIRED = "Enter a title.";
    public static final String TITLE_LENGTH = "The title must be 5 to 150 characters.";
    public static final String CATEGORY_REQUIRED = "Choose a category.";
    public static final String BODY_REQUIRED = "Write the article text.";
    public static final String BODY_LENGTH = "The article text must be 20 to 10000 characters.";

    @NotBlank(message = TITLE_REQUIRED)
    @Size(min = TITLE_MIN, max = TITLE_MAX, message = TITLE_LENGTH)
    private String title;

    @NotNull(message = CATEGORY_REQUIRED)
    private Long categoryId;

    @NotBlank(message = BODY_REQUIRED)
    @Size(min = BODY_MIN, max = BODY_MAX, message = BODY_LENGTH)
    private String body;

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Long getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(Long categoryId) {
        this.categoryId = categoryId;
    }

    public String getBody() {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
    }
}
