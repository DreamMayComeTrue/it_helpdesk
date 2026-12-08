package com.rootcause.fixdesk.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * static/js/report-charts.js read as text. It cannot be run here, so these checks
 * are about what the file may not contain (anything that writes markup, builds
 * code from text or talks to a server) and about the guards it must have.
 */
class ReportScriptQaTest {

    private static final Path STATIC = Path.of("src/main/resources/static");
    private static final Path SCRIPT = STATIC.resolve("js/report-charts.js");

    private static String script;
    /** The file without its comments, so a word in an explanation is not taken for code. */
    private static String code;

    @BeforeAll
    static void readTheScript() throws IOException {
        script = Files.readString(SCRIPT);
        code = script.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^\\s*//.*$", "");
    }

    @Test
    void itNeverWritesMarkupBuildsCodeFromTextOrTalksToAServer() {
        // The whole file, comments included.
        for (String banned : List.of("innerHTML", "outerHTML", "insertAdjacentHTML", "eval", "Function(", "fetch",
                "XMLHttpRequest")) {
            assertThat(script).as(banned).doesNotContain(banned);
        }
        assertThat(script).doesNotContainIgnoringCase("document.write").doesNotContain("WebSocket")
                .doesNotContain("sendBeacon").doesNotContain("EventSource").doesNotContain("import(")
                .doesNotContain("createElement").doesNotContain("setAttribute").doesNotContain("setTimeout")
                .doesNotContain("setInterval").doesNotContain("localStorage").doesNotContain("sessionStorage")
                .doesNotContain("document.cookie").doesNotContain("location");
    }

    @Test
    void itNamesNoOtherSite() {
        assertThat(script).doesNotContainIgnoringCase("http:").doesNotContainIgnoringCase("https:")
                .doesNotContain("//cdn").doesNotContainIgnoringCase("cdn.");
    }

    @Test
    void itIsOneStrictFunctionThatLeavesNothingBehind() {
        assertThat(code.strip()).startsWith("(function () {").endsWith("})();");
        assertThat(code).contains("'use strict';");
        // Nothing is hung on the window for another script to find.
        assertThat(code).doesNotContain("window.Chart =").doesNotContainPattern("window\\.\\w+\\s*=[^=]");
    }

    @Test
    void withoutChartJsItDoesNothing() {
        // The first statement after 'use strict'.
        assertThat(code).containsPattern(
                "'use strict';\\s*if \\(typeof Chart === 'undefined'\\) \\{\\s*return;\\s*\\}");
    }

    @Test
    void onlyTheFourChartTypesAreDrawnAndOnlyFromATable() {
        assertThat(code).contains("var TYPES = ['bar', 'hbar', 'doughnut', 'line'];")
                .contains("document.querySelectorAll('canvas[data-chart]')")
                .contains("canvas.getAttribute('data-chart')")
                .contains("if (TYPES.indexOf(type) < 0) {")
                .contains("document.getElementById(canvas.getAttribute('data-source'))")
                .contains("table.tagName !== 'TABLE'");
    }

    @Test
    void seriesAndRowsAreReadFromAttributesAndTextOnly() {
        assertThat(code).contains("table.querySelectorAll('thead th[data-series]')")
                .contains("var SERIES_KEY = /^[a-z]+$/;")
                .contains("SERIES_KEY.test(key)")
                .contains("headers[i].textContent")
                .contains("table.querySelectorAll('tbody tr[data-label]')")
                .contains("getAttribute('data-label')")
                .contains("Number(row.getAttribute('data-' + key))")
                .contains("isFinite(value) ? value : 0");
        // The only property of an element that is read as content is its text.
        assertThat(code).doesNotContain(".html(").doesNotContain("innerText").doesNotContainPattern("\\.dataset\\b");
    }

    @Test
    void coloursComeFromTheStylesheetAndARowsColourOnlyFromTheKnownNames() {
        assertThat(code)
                .contains("var PALETTE = ['primary', 'success', 'warning', 'danger', 'info', 'secondary', 'dark'];")
                .contains("getComputedStyle(document.documentElement)")
                .contains("getPropertyValue('--bs-' + name).trim()")
                .contains("row.getAttribute('data-colour')")
                .contains("PALETTE.indexOf(name) >= 0 ? colourOf(name) : paletteColour(index)")
                // A line takes the palette by the index of its series.
                .contains("isLine ? paletteColour(s) : rowColours");
        // colourOf is only ever called with a name of the palette.
        assertThat(count(code, "colourOf(")).isEqualTo(3);
    }

    @Test
    void theOptionsAreThoseOfThePlan() {
        assertThat(code).contains("responsive: true")
                .contains("window.matchMedia('(prefers-reduced-motion: reduce)').matches")
                .contains("options.animation = false;")
                .contains("{ beginAtZero: true, ticks: { precision: 0 } }")
                .contains("options.indexAxis = 'y';")
                .contains("options.scales = { x: countAxis };")
                .contains("options.scales = { y: countAxis };")
                .contains("legend: { display: type === 'doughnut' || isLine }")
                .contains("type: type === 'hbar' ? 'bar' : type");
    }

    @Test
    void aChartIsShownOnlyAfterItWasBuilt() {
        int built = code.indexOf("new Chart(canvas,");
        int shown = code.indexOf("box.classList.remove('d-none');");

        assertThat(built).isGreaterThan(0);
        assertThat(shown).isGreaterThan(built);
        assertThat(code).contains("canvas.closest('.fixdesk-chart')");
        // One chart that fails stays hidden and does not stop the others.
        assertThat(code).containsPattern("try \\{\\s*build\\(canvases\\[c\\]\\);\\s*\\} catch \\(error\\) \\{");
        assertThat(count(code, "new Chart(")).isEqualTo(1);
        assertThat(count(code, "classList.")).isEqualTo(1);
    }

    @Test
    void theOnlyThingItChangesOnThePageIsThatOneClass() {
        // No assignment to a property of an element or of the document.
        assertThat(code).doesNotContainPattern("\\.(textContent|className|style|src|href|value|id)\\s*=[^=]")
                .doesNotContain("appendChild").doesNotContain("insertBefore").doesNotContain("replaceWith")
                .doesNotContain("classList.add").doesNotContain("removeAttribute");
    }

    @Test
    void chartJsIsTheLocalCopyOfTheVersionThePagesWereBuiltFor() throws IOException {
        Path chartJs = STATIC.resolve("vendor/chartjs/chart.umd.min.js");

        assertThat(chartJs).isRegularFile();
        try (var lines = Files.lines(chartJs)) {
            String header = String.join("\n", lines.limit(6).toList());
            assertThat(header).containsPattern(Pattern.compile("Chart\\.js v4\\.6\\.3\\b"));
        }
        // Both pages name exactly this file and this script.
        for (String page : List.of("report/dashboard.html", "report/performance.html")) {
            assertThat(Files.readString(Path.of("src/main/resources/templates", page)))
                    .contains("<script th:src=\"@{/vendor/chartjs/chart.umd.min.js}\"></script>")
                    .contains("<script th:src=\"@{/js/report-charts.js}\"></script>");
        }
    }

    private static int count(String text, String part) {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }
}
