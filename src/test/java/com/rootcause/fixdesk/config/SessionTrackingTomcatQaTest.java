package com.rootcause.fixdesk.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.servlet.Session;
import org.springframework.boot.web.servlet.ServletContextInitializer;

/**
 * QA: the cookie-only rule on a real embedded Tomcat, even when the server's own session
 * settings (as application.properties would set them) ask for URL tracking. The app context
 * and the database are not needed.
 */
class SessionTrackingTomcatQaTest {

    private WebServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop();
        }
    }

    /** /make creates a session and prints its id and an encoded link; /check prints the session it found. */
    private static final class Probe extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest request, HttpServletResponse response)
                throws ServletException, IOException {
            response.setContentType("text/plain");
            if (request.getRequestURI().startsWith("/make")) {
                HttpSession session = request.getSession(true);
                response.getWriter().print(session.getId() + "|" + response.encodeURL("/next") + "|"
                        + request.getServletContext().getEffectiveSessionTrackingModes());
            } else {
                HttpSession session = request.getSession(false);
                response.getWriter().print(session == null ? "none" : "found");
            }
        }
    }

    private int start(boolean withCookieOnlyConfig) {
        TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory(0);
        Session session = new Session();
        session.setTrackingModes(Set.of(Session.SessionTrackingMode.URL, Session.SessionTrackingMode.COOKIE));
        factory.setSession(session);
        List<ServletContextInitializer> initializers = new ArrayList<>();
        initializers.add(context -> context.addServlet("probe", new Probe()).addMapping("/make", "/check"));
        if (withCookieOnlyConfig) {
            initializers.add(new SessionTrackingConfig().cookieOnlySessionTracking());
        }
        server = factory.getWebServer(initializers.toArray(ServletContextInitializer[]::new));
        server.start();
        return server.getPort();
    }

    private static HttpResponse<String> get(String url, String cookie) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url));
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aSessionIdInTheUrlIsIgnoredAndNeverWrittenIntoLinks() throws Exception {
        int port = start(true);

        HttpResponse<String> made = get("http://localhost:" + port + "/make", null);
        String[] parts = made.body().split("\\|");
        String id = parts[0];

        assertThat(parts[1]).isEqualTo("/next");
        assertThat(parts[2]).isEqualTo("[COOKIE]");
        assertThat(made.headers().firstValue("Set-Cookie")).hasValueSatisfying(c -> assertThat(c).contains(id));
        assertThat(get("http://localhost:" + port + "/check;jsessionid=" + id, null).body()).isEqualTo("none");
        assertThat(get("http://localhost:" + port + "/check", "JSESSIONID=" + id).body()).isEqualTo("found");
    }

    /** Control: without the configuration the same probe does accept the id from the URL. */
    @Test
    void withoutTheConfigurationTheUrlIdWouldBeAccepted() throws Exception {
        int port = start(false);

        String id = get("http://localhost:" + port + "/make", null).body().split("\\|")[0];

        assertThat(get("http://localhost:" + port + "/check;jsessionid=" + id, null).body()).isEqualTo("found");
    }
}
