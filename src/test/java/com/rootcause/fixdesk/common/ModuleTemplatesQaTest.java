package com.rootcause.fixdesk.common;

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
 * Static checks on the templates of Module 3 (templates/triage) and Module 4
 * (templates/workflow): every POST form carries the CSRF fragment and posts to a
 * route of those modules, user text is never written unescaped, and nothing is
 * loaded from another site or run from the page itself.
 */
class ModuleTemplatesQaTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");
    private static final List<String> MODULE_DIRS = List.of("workflow", "triage");

    private static final Pattern FORM = Pattern.compile("<form\\b([^>]*)>(.*?)</form>", Pattern.DOTALL);
    private static final Pattern ACTION = Pattern.compile("th:action=\"([^\"]*)\"");
    /** onclick, onsubmit, onerror and the like, written as an attribute. */
    private static final Pattern INLINE_HANDLER = Pattern.compile("\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE);
    /** The Thymeleaf namespace is a name, not a link that is ever fetched. */
    private static final String THYMELEAF_NAMESPACE = "xmlns:th=\"http://www.thymeleaf.org\"";

    /** The POST routes of Modules 3 and 4, written as Thymeleaf link paths. */
    private static final Set<String> POST_ROUTES = Set.of(
            "/tickets/{id}/status", "/tickets/{id}/confirm", "/tickets/{id}/reopen", "/tickets/{id}/rate",
            "/incidents/new", "/incidents/{id}/link", "/incidents/{id}/detach", "/incidents/{id}/resolve",
            "/triage/{id}/override", "/triage/{id}/assign");

    /** The templates of both modules; a module that is not built yet has no directory. */
    private static List<Path> templates() throws IOException {
        List<Path> files = new ArrayList<>();
        for (String dir : MODULE_DIRS) {
            Path path = TEMPLATES.resolve(dir);
            if (!Files.isDirectory(path)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(path)) {
                walk.filter(p -> p.toString().endsWith(".html")).forEach(files::add);
            }
        }
        return files;
    }

    @Test
    void theWorkflowTemplatesExist() throws IOException {
        assertThat(templates()).extracting(p -> p.getFileName().toString())
                .contains("ticket-panel.html", "incidents.html", "incident-form.html", "incident-detail.html");
    }

    @Test
    void everyPostFormHasTheCsrfFragmentAndPostsToARouteOfTheseModules() throws IOException {
        int postForms = 0;
        for (Path file : templates()) {
            Matcher form = FORM.matcher(Files.readString(file));
            while (form.find()) {
                String attributes = form.group(1);
                Matcher action = ACTION.matcher(attributes);
                assertThat(action.find()).as("th:action in a form of " + file).isTrue();
                if (attributes.contains("method=\"post\"")) {
                    postForms++;
                    assertThat(form.group(2)).as("CSRF field in a POST form of " + file)
                            .contains("<input th:replace=\"~{layout/fragments :: csrf}\">");
                    for (String path : linkPaths(action.group(1))) {
                        assertThat(POST_ROUTES).as("POST target " + path + " in " + file).contains(path);
                    }
                } else {
                    // Anything that is not a POST must say so: a form without a method is a mistake.
                    // A GET form only opens a page, so it carries no token.
                    assertThat(attributes).as("method of a form in " + file).contains("method=\"get\"");
                    assertThat(withoutPagesThatAlsoHaveAForm(linkPaths(action.group(1))))
                            .as("a GET form in " + file + " never targets a route that changes data")
                            .noneMatch(POST_ROUTES::contains);
                }
            }
        }
        // The ticket panel alone has six; the incident pages add four.
        assertThat(postForms).isGreaterThanOrEqualTo(10);
    }

    @Test
    void noTemplateWritesTextUnescapedRunsScriptOrLoadsFromAnotherSite() throws IOException {
        for (Path file : templates()) {
            String html = Files.readString(file);
            assertThat(html).as(file.toString()).doesNotContain("th:utext").doesNotContain("[(")
                    .doesNotContainIgnoringCase("<script").doesNotContainIgnoringCase("javascript:")
                    .doesNotContainIgnoringCase("<iframe").doesNotContainIgnoringCase("<link");
            assertThat(INLINE_HANDLER.matcher(html).find()).as("an inline event handler in " + file).isFalse();
            assertThat(html.replace(THYMELEAF_NAMESPACE, "")).as("an absolute URL in " + file)
                    .doesNotContainIgnoringCase("http:").doesNotContainIgnoringCase("https:")
                    .doesNotContain("src=\"//").doesNotContain("href=\"//");
        }
    }

    /**
     * These paths answer to GET with a form page and to POST with the change, so a GET
     * form may open them: /incidents/new, and the override and assign pages.
     */
    private static List<String> withoutPagesThatAlsoHaveAForm(List<String> paths) {
        return paths.stream()
                .filter(path -> !Set.of("/incidents/new", "/triage/{id}/override", "/triage/{id}/assign")
                        .contains(path))
                .toList();
    }

    /** "@{/tickets/{id}/status(id=${x})}" gives "/tickets/{id}/status"; a ternary gives both sides. */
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
