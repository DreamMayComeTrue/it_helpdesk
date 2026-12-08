package com.rootcause.fixdesk.report;

/** The date filter of the report pages, as it arrives. {@link ReportRange} decides what it means. */
public class ReportRangeForm {

    private String from;
    private String to;

    public String getFrom() {
        return from;
    }

    public void setFrom(String from) {
        this.from = from;
    }

    public String getTo() {
        return to;
    }

    public void setTo(String to) {
        this.to = to;
    }
}
