package com.rootcause.fixdesk.report;

import java.net.URI;
import java.nio.charset.StandardCharsets;

import com.rootcause.fixdesk.common.UnicodeTrimmerEditor;
import com.rootcause.fixdesk.security.SessionUser;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Reports (Module 7). One address, two pages: an admin gets the dashboard, a
 * technician their own performance. The pages are plain GETs that change nothing.
 * The download is a POST with the CSRF token, because it writes an audit row.
 */
@Controller
public class ReportController {

    private static final String DASHBOARD_VIEW = "report/dashboard";
    private static final String PERFORMANCE_VIEW = "report/performance";

    static final String RANGE = "range";
    static final String EXPORT_FORM = "exportForm";

    static final String NOTICE_TOO_LARGE = "export-too-large";
    static final String NOTICE_INVALID = "export-invalid";
    static final String TOO_LARGE =
            "More than 5,000 tickets are in this range. Choose a shorter range to export the ticket list.";
    static final String INVALID = "The export could not be made. Check the dates and the export type.";

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    /** Only the two dates are ever bound from the filter. Whose figures are shown comes from the session. */
    @InitBinder(RANGE)
    void bindRangeFieldsOnly(WebDataBinder binder) {
        binder.setAllowedFields("from", "to");
        binder.registerCustomEditor(String.class, new UnicodeTrimmerEditor(false));
    }

    @InitBinder(EXPORT_FORM)
    void bindExportFieldsOnly(WebDataBinder binder) {
        binder.setAllowedFields("type", "from", "to");
        binder.registerCustomEditor(String.class, new UnicodeTrimmerEditor(false));
    }

    @GetMapping("/reports")
    public String reports(@ModelAttribute(RANGE) ReportRangeForm form,
                          @RequestParam(name = "notice", required = false) String notice,
                          @SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                          Model model) {
        ReportRange range = reportService.range(form.getFrom(), form.getTo());
        model.addAttribute("rangeErrors", range.errors());
        if (!me.isAdmin()) {
            // A technician. The service refuses anybody else.
            model.addAttribute("performance", reportService.myPerformance(me, range, request.getRemoteAddr()));
            return PERFORMANCE_VIEW;
        }
        model.addAttribute("dashboard", reportService.adminDashboard(me, range, request.getRemoteAddr()));
        // Two known words choose between two fixed sentences; any other value shows nothing.
        if (NOTICE_TOO_LARGE.equals(notice)) {
            model.addAttribute("error", TOO_LARGE);
        } else if (NOTICE_INVALID.equals(notice)) {
            model.addAttribute("error", INVALID);
        }
        return DASHBOARD_VIEW;
    }

    @PostMapping("/reports/export")
    public ResponseEntity<byte[]> export(@ModelAttribute(EXPORT_FORM) ExportForm form,
                                         @SessionAttribute(SessionUser.ATTR) SessionUser me,
                                         HttpServletRequest request) {
        ReportRange range = reportService.range(form.getFrom(), form.getTo());
        CsvFile file;
        try {
            file = reportService.export(me, form.getType(), range, request.getRemoteAddr());
        } catch (ExportTooLargeException e) {
            return backToDashboard(range, NOTICE_TOO_LARGE);
        } catch (InvalidExportException e) {
            // Only the two refusals of the service. Any other failure is the error page, not this notice.
            return backToDashboard(range, NOTICE_INVALID);
        }
        return ResponseEntity.ok()
                .contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.filename()).build().toString())
                .body(file.body());
    }

    /** 303, so the browser opens the dashboard with a GET. The dates are the validated ones, or none. */
    private static ResponseEntity<byte[]> backToDashboard(ReportRange range, String notice) {
        UriComponentsBuilder location = UriComponentsBuilder.fromPath("/reports");
        if (range.errors().isEmpty()) {
            location.queryParam("from", range.from()).queryParam("to", range.to());
        }
        URI target = location.queryParam("notice", notice).encode().build().toUri();
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(target).build();
    }
}
