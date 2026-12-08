package com.rootcause.fixdesk.kb;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Module 6 routes with unusual ids and query text, through the real interceptors and templates. */
@WebMvcTest(controllers = {KbController.class, KbManageController.class})
class KbWebEdgeCasesQaTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private KbService kbService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
        when(kbService.search(any(), any())).thenReturn(new KbSearchView("", List.of(), true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/kb/99999999999999999999", "/kb/abc", "/kb/1.0"})
    void anArticleIdThatIsNoLongIsABadRequest(String path) throws Exception {
        mvc.perform(get(path).session(session(USER))).andExpect(status().isBadRequest());
        verify(kbService, never()).read(any(), anyLong());
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void zeroAndNegativeIdsReachTheServiceWhichAnswers404(long id) throws Exception {
        when(kbService.read(any(), eq(id))).thenThrow(new NotFoundException("x"));

        mvc.perform(get("/kb/" + id).session(session(USER))).andExpect(status().isNotFound());
    }

    @Test
    void anOverflowingIdOnPublishIsABadRequestForAnAdmin() throws Exception {
        mvc.perform(post("/kb/manage/99999999999999999999/publish").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isBadRequest());
        verify(kbService, never()).setPublished(any(), anyLong(), anyBoolean(), any());
    }

    @Test
    void aTechnicianIsStoppedOnPublishWhateverTheId() throws Exception {
        mvc.perform(post("/kb/manage/abc/unpublish").session(session(TECH)).param("_csrf", TOKEN))
                .andExpect(status().isForbidden());
        verify(kbService, never()).setPublished(any(), anyLong(), anyBoolean(), any());
    }

    @Test
    void aSearchOfThousandsOfCharactersReachesTheServiceAndRendersEscaped() throws Exception {
        String hostile = "<script>alert(1)</script>".repeat(400);
        when(kbService.search(any(), eq(hostile)))
                .thenReturn(new KbSearchView(KbQuery.of(hostile).display(), List.of(), true));

        String html = mvc.perform(get("/kb").param("q", hostile).session(session(USER)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("<script>alert(1)").contains("&lt;script&gt;alert(1)&lt;/script&gt;");
    }

    @Test
    void manageWithMassAssignmentFieldsOnPublishIsIgnored() throws Exception {
        when(kbService.setPublished(any(), eq(3L), eq(true), any())).thenReturn(true);

        mvc.perform(post("/kb/manage/3/publish").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("published", "false").param("id", "9").param("authorId", "1"))
                .andExpect(status().is3xxRedirection());

        verify(kbService).setPublished(eq(ADMIN), eq(3L), eq(true), any());
    }
}
