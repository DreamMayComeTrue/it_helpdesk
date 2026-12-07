package com.rootcause.fixdesk.ticket;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * QA static checks on the Module 1 and 2 templates: every POST form carries the CSRF
 * fragment, every form posts to a route the plan defines, and no th:utext.
 */
class TemplateFormsQaTest {

    private static final Pattern FORM = Pattern.compile("<form\\b([^>]*)>(.*?)</form>", Pattern.DOTALL);
    private static final Pattern ACTION = Pattern.compile("th:action=\"([^\"]*)\"");

    /** The POST routes of sections 3.3 and 3.5 (steps 1 to 10), written as Thymeleaf link paths. */
    private static final Set<String> POST_ROUTES = Set.of(
            "/profile/password", "/profile/pin", "/profile/pin/clear", "/duty", "/duty/{id}",
            "/admin/users/new", "/admin/users/{id}/edit", "/admin/users/{id}/deactivate",
            "/admin/users/{id}/reactivate", "/tickets/new", "/tickets/{id}/edit", "/tickets/{id}/cancel",
            "/admin/locations/new", "/admin/locations/{id}/edit");

    private static List<Path> templates() throws IOException {
        List<Path> files = new ArrayList<>();
        for (String dir : List.of("user", "ticket")) {
            try (Stream<Path> walk = Files.walk(Path.of("src/main/resources/templates", dir))) {
                walk.filter(p -> p.toString().endsWith(".html")).forEach(files::add);
            }
        }
        return files;
    }

    @Test
    void everyPostFormHasTheCsrfFragmentAndPostsToAPlannedRoute() throws IOException {
        int postForms = 0;
        for (Path file : templates()) {
            String html = Files.readString(file);
            assertThat(html).as(file.toString()).doesNotContain("th:utext");
            Matcher form = FORM.matcher(html);
            while (form.find()) {
                String attributes = form.group(1);
                if (!attributes.contains("method=\"post\"")) {
                    continue;
                }
                postForms++;
                assertThat(form.group(2)).as("CSRF field in a POST form of " + file)
                        .contains("~{layout/fragments :: csrf}");
                Matcher action = ACTION.matcher(attributes);
                assertThat(action.find()).as("th:action in " + file).isTrue();
                for (String path : linkPaths(action.group(1))) {
                    assertThat(POST_ROUTES).as("POST target " + path + " in " + file).contains(path);
                }
            }
        }
        assertThat(postForms).isGreaterThanOrEqualTo(10);
    }

    /** "@{/tickets/{id}/edit(id=${x})}" gives "/tickets/{id}/edit"; a ternary gives both sides. */
    private static List<String> linkPaths(String expression) {
        List<String> paths = new ArrayList<>();
        Matcher link = Pattern.compile("@\\{((?:[^(){}]|\\{id\\})*)").matcher(expression);
        while (link.find()) {
            paths.add(link.group(1));
        }
        assertThat(paths).as(expression).isNotEmpty();
        return paths;
    }
}
