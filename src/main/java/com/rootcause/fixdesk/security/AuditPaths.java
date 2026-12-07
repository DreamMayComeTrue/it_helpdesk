package com.rootcause.fixdesk.security;

/** Request paths as they are written to the audit log. */
final class AuditPaths {

    private AuditPaths() {
    }

    /**
     * The path without its path parameters: in every segment, everything from the
     * first ';' is dropped. A session id carried in the URL (";jsessionid=...") must
     * never reach audit_log, and no other path parameter is worth keeping there.
     */
    static String withoutParameters(String path) {
        if (path == null) {
            return "";
        }
        if (path.indexOf(';') < 0) {
            return path;
        }
        StringBuilder clean = new StringBuilder(path.length());
        boolean inParameters = false;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '/') {
                inParameters = false;
            } else if (c == ';') {
                inParameters = true;
            }
            if (!inParameters) {
                clean.append(c);
            }
        }
        return clean.toString();
    }
}
