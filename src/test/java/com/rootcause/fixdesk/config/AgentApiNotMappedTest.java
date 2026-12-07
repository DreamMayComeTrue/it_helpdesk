package com.rootcause.fixdesk.config;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.triage.AiActionController;
import com.rootcause.fixdesk.triage.AiActionService;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * /api/agent/** needs no session and no CSRF token, because it will be guarded by its
 * own secret. Until that guard exists, nothing may answer there (AC-4, SR-14).
 */
@WebMvcTest(controllers = AiActionController.class)
class AgentApiNotMappedTest {

    private static final String BASE_PACKAGE = "com.rootcause.fixdesk";
    private static final String AGENT_API = "/api/agent";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AiActionService aiActionService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    // ---- through the real interceptor chain ----

    @ParameterizedTest
    @ValueSource(strings = {"/api/agent/duty", "/api/agent/actions", "/api/agent/tickets/5", "/api/agent"})
    void aGetUnderTheAgentApiFindsNoHandler(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isNotFound());
        mvc.perform(get(path).session(session(ADMIN))).andExpect(status().isNotFound());

        verifyNoInteractions(aiActionService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/agent/actions", "/api/agent/actions/4/approve", "/api/agent/duty"})
    void aPostUnderTheAgentApiChangesNothing(String path) throws Exception {
        int anonymous = mvc.perform(post(path).content("{\"ticketId\":5,\"actionType\":\"ASSIGN\"}")
                        .contentType("application/json"))
                .andReturn().getResponse().getStatus();
        int admin = mvc.perform(post(path).session(session(ADMIN)).param("_csrf", TOKEN))
                .andReturn().getResponse().getStatus();

        // No handler: the answer is "not found" (or "method not allowed"), never a success.
        assertThat(anonymous).isIn(404, 405);
        assertThat(admin).isIn(404, 405);
        verifyNoInteractions(aiActionService);
    }

    // ---- every controller of the application ----

    @Test
    void noControllerMapsAPathUnderTheAgentApi() throws Exception {
        List<String> paths = new ArrayList<>();
        int controllers = 0;
        for (Class<?> controller : controllers()) {
            controllers++;
            List<String> prefixes = pathsOf(AnnotatedElementUtils.findMergedAnnotation(controller,
                    RequestMapping.class));
            if (prefixes.isEmpty()) {
                prefixes = List.of("");
            }
            for (Method method : controller.getDeclaredMethods()) {
                for (String path : pathsOf(AnnotatedElementUtils.findMergedAnnotation(method,
                        RequestMapping.class))) {
                    for (String prefix : prefixes) {
                        paths.add(prefix + path);
                    }
                }
            }
            paths.addAll(prefixes);
        }

        // The scan found the application's controllers and their routes, so the check below means something.
        assertThat(controllers).isGreaterThanOrEqualTo(8);
        assertThat(paths).contains("/ai-actions", "/triage/queue", "/login");
        assertThat(paths).noneMatch(path -> path.toLowerCase().contains(AGENT_API));
    }

    /** Every class of the application that is a controller, including @RestController. */
    private static List<Class<?>> controllers() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        List<Class<?>> found = new ArrayList<>();
        for (BeanDefinition definition : scanner.findCandidateComponents(BASE_PACKAGE)) {
            found.add(Class.forName(definition.getBeanClassName()));
        }
        return found;
    }

    /** The paths of a mapping annotation, or none when the element has no mapping. */
    private static List<String> pathsOf(RequestMapping mapping) {
        if (mapping == null) {
            return List.of();
        }
        return List.of(mapping.path());
    }
}
