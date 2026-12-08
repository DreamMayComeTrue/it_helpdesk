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
 * Static checks on the templates of Module 3 (templates/triage), Module 4
 * (templates/workflow), Module 5 (templates/comment), Module 6 (templates/kb),
 * Module 7 (templates/report) and Module 8 (templates/audit): every POST form
 * carries the CSRF fragment and posts to a route of those modules, user text is
 * never written unescaped, and nothing is loaded from another site or run from
 * the page itself. The one exception is named here: the two report pages load
 * two local script files for their charts.
 */
class ModuleTemplatesQaTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");
    private static final List<String> MODULE_DIRS = List.of("workflow", "triage", "comment", "kb", "report",
            "audit");

    private static final Pattern FORM = Pattern.compile("<form\\b([^>]*)>(.*?)</form>", Pattern.DOTALL);
    private static final Pattern ACTION = Pattern.compile("th:action=\"([^\"]*)\"");
    /** onclick, onsubmit, onerror and the like, written as an attribute. */
    private static final Pattern INLINE_HANDLER = Pattern.compile("\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE);
    /** The Thymeleaf namespace is a name, not a link that is ever fetched. */
    private static final String THYMELEAF_NAMESPACE = "xmlns:th=\"http://www.thymeleaf.org\"";

    /** The only script tags a module template may hold: local files, on the report pages, in this order. */
    private static final String CHART_JS_TAG = "<script th:src=\"@{/vendor/chartjs/chart.umd.min.js}\"></script>";
    private static final String REPORT_CHARTS_TAG = "<script th:src=\"@{/js/report-charts.js}\"></script>";
    /** The pages that draw charts. No other template may hold the two tags. */
    private static final Set<String> CHART_PAGES = Set.of("report/dashboard.html", "report/performance.html");

    /** The POST routes of Modules 3 to 8, written as Thymeleaf link paths. */
    private static final Set<String> POST_ROUTES = Set.of(
            "/tickets/{id}/status", "/tickets/{id}/confirm", "/tickets/{id}/reopen", "/tickets/{id}/rate",
            "/incidents/new", "/incidents/{id}/link", "/incidents/{id}/detach", "/incidents/{id}/resolve",
            "/triage/{id}/override", "/triage/{id}/assign",
            // Module 5: comments, notifications and alerts.
            "/tickets/{id}/comments", "/notifications/{id}/read", "/notifications/read-all", "/alerts/{id}/ack",
            // Module 6: writing, editing, publishing and unpublishing articles. There is no delete route.
            "/kb/manage/new", "/kb/manage/{id}/edit", "/kb/manage/{id}/publish", "/kb/manage/{id}/unpublish",
            // Module 7: the download writes an audit row, so it is a POST. Module 8 has no POST route.
            "/reports/export");

    /** The templates of these modules; a module that is not built yet has no directory. */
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
    void theModule5TemplatesExist() throws IOException {
        assertThat(templates()).extracting(p -> TEMPLATES.relativize(p).toString().replace('\\', '/'))
                .contains("comment/ticket-panel.html", "comment/notifications.html", "comment/alerts.html");
    }

    @Test
    void theModule6TemplatesExist() throws IOException {
        assertThat(templates()).extracting(p -> TEMPLATES.relativize(p).toString().replace('\\', '/'))
                .contains("kb/search.html", "kb/article.html", "kb/manage.html", "kb/form.html");
    }

    @Test
    void everyModule5PostRouteIsTheTargetOfAFormInItsTemplates() throws IOException {
        assertThat(postTargetsIn("comment")).contains("/tickets/{id}/comments", "/notifications/{id}/read",
                "/notifications/read-all", "/alerts/{id}/ack");
    }

    @Test
    void everyModule6PostRouteIsTheTargetOfAFormInItsTemplatesAndNothingElseIs() throws IOException {
        // Exactly these four: no form posts to a route that would delete an article.
        assertThat(postTargetsIn("kb")).containsOnly("/kb/manage/new", "/kb/manage/{id}/edit",
                "/kb/manage/{id}/publish", "/kb/manage/{id}/unpublish");
    }

    @Test
    void theModule6SearchFormIsAGetToTheSearchPage() throws IOException {
        Matcher form = FORM.matcher(Files.readString(TEMPLATES.resolve("kb/search.html")));

        assertThat(form.find()).as("the search page has a form").isTrue();
        assertThat(form.group(1)).contains("method=\"get\"").contains("th:action=\"@{/kb}\"")
                .doesNotContain("method=\"post\"");
        assertThat(form.group(2)).contains("name=\"q\"").contains("maxlength=\"100\"");
        assertThat(form.find()).as("the search page has one form only").isFalse();
    }

    @Test
    void theModule7TemplatesExist() throws IOException {
        assertThat(templates()).extracting(ModuleTemplatesQaTest::name)
                .contains("report/dashboard.html", "report/performance.html", "report/fragments.html");
    }

    @Test
    void everyModule7PostRouteIsTheTargetOfAFormAndNothingElseIs() throws IOException {
        // The download and nothing else: the dashboard and the performance page only read.
        assertThat(postTargetsIn("report")).containsOnly("/reports/export");
    }

    @Test
    void theModule7FilterFormsAreGetsToTheReportsPage() throws IOException {
        for (String page : List.of("report/dashboard.html", "report/performance.html")) {
            Matcher form = FORM.matcher(Files.readString(TEMPLATES.resolve(page)));

            assertThat(form.find()).as("a form in " + page).isTrue();
            assertThat(form.group(1)).as(page).contains("method=\"get\"").contains("th:action=\"@{/reports}\"")
                    .doesNotContain("method=\"post\"");
            assertThat(form.group(2)).as(page).contains("name=\"from\"").contains("name=\"to\"")
                    .doesNotContain("_csrf").doesNotContain("csrf}");
        }
        // The technician's page has that one form and no other: nothing on it posts.
        assertThat(Files.readString(TEMPLATES.resolve("report/performance.html"))).containsOnlyOnce("<form")
                .doesNotContain("method=\"post\"").doesNotContain("/reports/export");
    }

    @Test
    void theAuditTemplatesPostNothing() throws IOException {
        // Module 8 only reads. Without its directory (the module is not there yet) there is nothing to check
        // and this passes; with it, no form of it may be a POST.
        assertThat(postTargetsIn("audit")).isEmpty();
    }

    @Test
    void theTwoChartScriptsAreOnTheReportPagesOnlyOnceEachAtTheEndOfMain() throws IOException {
        for (Path file : templates()) {
            String html = Files.readString(file);
            if (CHART_PAGES.contains(name(file))) {
                assertThat(html).as(file.toString()).containsOnlyOnce(CHART_JS_TAG)
                        .containsOnlyOnce(REPORT_CHARTS_TAG);
                // Chart.js first, then the file that uses it, then nothing more inside <main>.
                assertThat(html).as(file.toString())
                        .containsPattern(Pattern.quote(CHART_JS_TAG) + "\\s*" + Pattern.quote(REPORT_CHARTS_TAG)
                                + "\\s*</main>");
                // And no third one, however it is written.
                assertThat(withoutTheChartScripts(file, html)).as(file.toString())
                        .doesNotContainIgnoringCase("<script");
            } else {
                assertThat(html).as(file.toString()).doesNotContainIgnoringCase("<script");
            }
        }
    }

    /** "kb/search.html": the path of a template below the templates directory, with forward slashes. */
    private static String name(Path file) {
        return TEMPLATES.relativize(file).toString().replace('\\', '/');
    }

    /**
     * The template text without the two script tags a chart page may hold. Only those two
     * exact strings are taken out, and only on a chart page: any other script tag, and
     * these two anywhere else, still fail the check for "&lt;script".
     */
    private static String withoutTheChartScripts(Path file, String html) {
        if (!CHART_PAGES.contains(name(file))) {
            return html;
        }
        return html.replace(CHART_JS_TAG, "").replace(REPORT_CHARTS_TAG, "");
    }

    /**
     * Where the POST forms of one module's templates go, as Thymeleaf link paths. A module
     * whose directory does not exist (it is not built yet) has no forms: an empty list.
     */
    private static List<String> postTargetsIn(String dir) throws IOException {
        List<String> targets = new ArrayList<>();
        if (!Files.isDirectory(TEMPLATES.resolve(dir))) {
            return targets;
        }
        try (Stream<Path> walk = Files.walk(TEMPLATES.resolve(dir))) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".html")).toList()) {
                Matcher form = FORM.matcher(Files.readString(file));
                while (form.find()) {
                    Matcher action = ACTION.matcher(form.group(1));
                    if (action.find() && form.group(1).contains("method=\"post\"")) {
                        targets.addAll(linkPaths(action.group(1)));
                    }
                }
            }
        }
        return targets;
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
            // Everything below runs on the text without the two chart script tags of a report page.
            String html = withoutTheChartScripts(file, Files.readString(file));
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
     * form may open them: /incidents/new, the override and assign pages, and the pages
     * for a new article and for editing one.
     */
    private static List<String> withoutPagesThatAlsoHaveAForm(List<String> paths) {
        return paths.stream()
                .filter(path -> !Set.of("/incidents/new", "/triage/{id}/override", "/triage/{id}/assign",
                        "/kb/manage/new", "/kb/manage/{id}/edit").contains(path))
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
