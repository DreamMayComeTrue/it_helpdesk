package com.rootcause.fixdesk.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Headers for every page (not for the static files). FixDesk runs on shared lab
 * PCs: a page must not be kept by the browser, or the Back button would show a
 * ticket or a profile after its owner has logged out.
 */
public class ResponseHeadersInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        response.setHeader("Cache-Control", "no-store");
        // The declared content type is the only one: the browser must not guess another.
        response.setHeader("X-Content-Type-Options", "nosniff");
        // No FixDesk page is ever shown inside a frame of another page.
        response.setHeader("X-Frame-Options", "DENY");
        return true;
    }
}
