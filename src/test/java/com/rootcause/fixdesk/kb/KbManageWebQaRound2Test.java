package com.rootcause.fixdesk.kb;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.ticket.Category;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Second review round: the article form's lengths are checked after Unicode trimming in the controller too. */
@WebMvcTest(controllers = KbManageController.class)
class KbManageWebQaRound2Test {

    private static final String IP = "127.0.0.1";
    private static final String TITLE = "Lab PC will not start";
    private static final String BODY = "Check that the power cable is pushed in.";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private KbService kbService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAndCategories() {
        stubActive(userService, USER, TECH, ADMIN);
        when(kbService.categories()).thenReturn(List.of(new Category(3, "Lab PC")));
    }

    private String formWithErrors(String title, String body) throws Exception {
        return mvc.perform(post("/kb/manage/new").session(session(TECH)).param("_csrf", TOKEN)
                        .param("title", title).param("categoryId", "3").param("body", body))
                .andExpect(status().isOk())
                .andExpect(view().name("kb/form"))
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void aTitleOfFourLettersPaddedWithUnicodeSpacesGetsTheLengthMessage() throws Exception {
        String html = formWithErrors(" 　abcd​", BODY);

        assertThat(html).contains(KbArticleForm.TITLE_LENGTH);
        verify(kbService, never()).create(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {" ", "　　", "​﻿", "  　\t​"})
    void aTitleOfOnlyUnicodeSpacesGetsTheRequiredMessageOnly(String title) throws Exception {
        String html = formWithErrors(title, BODY);

        assertThat(html).contains(KbArticleForm.TITLE_REQUIRED).doesNotContain(KbArticleForm.TITLE_LENGTH);
        verify(kbService, never()).create(any(), any(), any());
    }

    @Test
    void aTextOfNineteenCharactersPaddedWithUnicodeSpacesGetsTheLengthMessage() throws Exception {
        String html = formWithErrors(TITLE, "　\r\n" + "b".repeat(19) + "\r\n ");

        assertThat(html).contains(KbArticleForm.BODY_LENGTH);
        verify(kbService, never()).create(any(), any(), any());
    }

    @Test
    void aTitleOf151LettersPaddedWithSpacesGetsTheLengthMessage() throws Exception {
        String html = formWithErrors(" " + "t".repeat(151) + " ", BODY);

        assertThat(html).contains(KbArticleForm.TITLE_LENGTH);
        verify(kbService, never()).create(any(), any(), any());
    }

    @Test
    void exactLimitsPaddedWithUnicodeSpacesReachTheServiceTrimmed() throws Exception {
        mvc.perform(post("/kb/manage/new").session(session(TECH)).param("_csrf", TOKEN)
                        .param("title", "　" + "t".repeat(150) + "​").param("categoryId", "3")
                        .param("body", " " + "b".repeat(20) + " "))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/kb/manage"));

        ArgumentCaptor<KbArticleForm> sent = ArgumentCaptor.forClass(KbArticleForm.class);
        verify(kbService).create(eq(TECH), sent.capture(), eq(IP));
        assertThat(sent.getValue().getTitle()).isEqualTo("t".repeat(150));
        assertThat(sent.getValue().getBody()).isEqualTo("b".repeat(20));
    }

    @Test
    void aTechnicianSavingAnotherAuthorsArticleWithABlankUnicodeTitleGetsThe404AndNoForm() throws Exception {
        when(kbService.editForm(TECH, 9, IP)).thenThrow(new NotFoundException("Article not found"));

        mvc.perform(post("/kb/manage/9/edit").session(session(TECH)).param("_csrf", TOKEN)
                        .param("title", " ").param("categoryId", "3").param("body", BODY))
                .andExpect(status().isNotFound());

        verify(kbService, never()).update(any(), anyLong(), any(), any());
    }
}
