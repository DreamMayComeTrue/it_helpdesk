package com.rootcause.fixdesk.ticket;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.lang.reflect.Field;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The admin locations pages through MockMvc: real interceptors and templates, mocked LocationService. */
@WebMvcTest(controllers = LocationAdminController.class)
class LocationAdminControllerTest {

    private static final String NOTE = "only access to floors 2 to 5";
    private static final String DUPLICATE = "This building already has a location with this name.";
    private static final String TICKED_CRITICAL = "id=\"critical\" name=\"critical\" value=\"true\" checked=\"checked\"";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private LocationService locationService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    private static LocationForm storedLift() {
        LocationForm form = new LocationForm();
        form.setName("Block A lift");
        form.setBuilding("Block A");
        form.setCritical(true);
        form.setCriticalNote(NOTE);
        form.setHidden(false);
        return form;
    }

    /**
     * A critical location with its note, as the browser posts it: a ticked box sends
     * "true", and every box also sends its "_name" marker so an unticked one is noticed.
     */
    private static MockHttpServletRequestBuilder validCreate(MockHttpSession session) {
        return post("/admin/locations/new").session(session).param("_csrf", TOKEN)
                .param("name", "Block C lift").param("building", "Block C")
                .param("critical", "true").param("_critical", "on").param("criticalNote", NOTE)
                .param("_hidden", "on");
    }

    // ---- list ----

    @Test
    void listShowsEveryLocationWithItsFlagsAndAnEditLink() throws Exception {
        when(locationService.listAll()).thenReturn(List.of(
                new Location(1, "Computer Lab 1", "Block A", false, null, false),
                new Location(7, "Block A lift", "Block A", true, NOTE, false),
                new Location(9, "Old Server Room", "Block B", false, null, true)));

        mvc.perform(get("/admin/locations").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/locations"))
                .andExpect(content().string(containsString("href=\"/admin/locations/new\"")))
                .andExpect(content().string(containsString("Old Server Room")))
                .andExpect(content().string(containsString(">Critical</span>")))
                .andExpect(content().string(containsString(NOTE)))
                .andExpect(content().string(containsString(">Hidden</span>")))
                .andExpect(content().string(containsString("href=\"/admin/locations/7/edit\"")))
                .andExpect(content().string(not(containsString("Delete"))));
    }

    @Test
    void anEmptyListSaysSo() throws Exception {
        when(locationService.listAll()).thenReturn(List.of());

        mvc.perform(get("/admin/locations").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("There are no locations yet.")))
                .andExpect(content().string(not(containsString("id=\"locations\""))));
    }

    @Test
    void aScriptInANameOrNoteIsEscapedOnTheList() throws Exception {
        when(locationService.listAll()).thenReturn(List.of(
                new Location(5, "<script>alert(1)</script>", "<b>Block</b>", true, "<i>note</i>", false)));

        mvc.perform(get("/admin/locations").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))))
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)&lt;/script&gt;")))
                .andExpect(content().string(not(containsString("<b>Block</b>"))))
                .andExpect(content().string(not(containsString("<i>note</i>"))));
    }

    // ---- who may come here ----

    @Test
    void usersAndTechniciansGet403OnEveryLocationRoute() throws Exception {
        for (SessionUser other : List.of(USER, TECH)) {
            mvc.perform(get("/admin/locations").session(session(other))).andExpect(status().isForbidden());
            mvc.perform(get("/admin/locations/new").session(session(other))).andExpect(status().isForbidden());
            mvc.perform(validCreate(session(other))).andExpect(status().isForbidden());
            mvc.perform(get("/admin/locations/7/edit").session(session(other))).andExpect(status().isForbidden());
            mvc.perform(post("/admin/locations/7/edit").session(session(other)).param("_csrf", TOKEN)
                            .param("name", "Block A lift").param("building", "Block A"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/admin/locations")).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(locationService);
    }

    @Test
    void locationPostsWithoutCsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/admin/locations/new").session(session(ADMIN))
                        .param("name", "Block C lift").param("building", "Block C"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/locations/7/edit").session(session(ADMIN))
                        .param("name", "Block A lift").param("building", "Block A"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/locations/7/edit").session(session(ADMIN)).param("_csrf", "wrong-token")
                        .param("name", "Block A lift").param("building", "Block A"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(locationService);
    }

    // ---- create ----

    @Test
    void createFormStartsEmptyWithBothBoxesUnticked() throws Exception {
        mvc.perform(get("/admin/locations/new").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/location-form"))
                .andExpect(content().string(containsString("action=\"/admin/locations/new\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("name=\"critical\"")))
                .andExpect(content().string(containsString("name=\"criticalNote\"")))
                .andExpect(content().string(containsString("name=\"hidden\"")))
                .andExpect(content().string(containsString(
                        "Hidden locations are not offered on the ticket form. Existing tickets keep them.")))
                .andExpect(content().string(not(containsString("checked"))));
    }

    @Test
    void validCreatePassesTheTrimmedFormAndGoesBackToTheList() throws Exception {
        when(locationService.create(eq(ADMIN), any(), eq("127.0.0.1"))).thenReturn(12L);

        mvc.perform(post("/admin/locations/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "  Block C lift ").param("building", " Block C ")
                        .param("critical", "true").param("_critical", "on").param("criticalNote", " " + NOTE + " ")
                        .param("_hidden", "on"))
                .andExpect(redirectedUrl("/admin/locations"))
                .andExpect(flash().attributeExists("success"));

        ArgumentCaptor<LocationForm> form = ArgumentCaptor.forClass(LocationForm.class);
        verify(locationService).create(eq(ADMIN), form.capture(), eq("127.0.0.1"));
        assertThat(form.getValue().getName()).isEqualTo("Block C lift");
        assertThat(form.getValue().getBuilding()).isEqualTo("Block C");
        assertThat(form.getValue().isCritical()).isTrue();
        assertThat(form.getValue().getCriticalNote()).isEqualTo(NOTE);
        assertThat(form.getValue().isHidden()).as("an unticked box").isFalse();
    }

    @Test
    void aCriticalLocationWithoutANoteIsAnErrorUnderTheNoteField() throws Exception {
        mvc.perform(post("/admin/locations/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Block C lift").param("building", "Block C")
                        .param("critical", "true").param("_critical", "on").param("criticalNote", "   "))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/location-form"))
                .andExpect(model().attributeHasFieldErrors("form", "noteGivenWhenCritical"))
                .andExpect(model().attributeErrorCount("form", 1))
                .andExpect(content().string(containsString(
                        "<div class=\"invalid-feedback\">Explain why this location is critical.</div>")))
                .andExpect(content().string(containsString(TICKED_CRITICAL)))
                .andExpect(content().string(containsString("value=\"Block C lift\"")));

        verify(locationService, never()).create(any(), any(), any());
    }

    @Test
    void aLocationThatIsNotCriticalNeedsNoNote() throws Exception {
        when(locationService.create(eq(ADMIN), any(), eq("127.0.0.1"))).thenReturn(13L);

        mvc.perform(post("/admin/locations/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Computer Lab 3").param("building", "Block B")
                        .param("_critical", "on").param("criticalNote", "")
                        .param("hidden", "true").param("_hidden", "on"))
                .andExpect(redirectedUrl("/admin/locations"));

        ArgumentCaptor<LocationForm> form = ArgumentCaptor.forClass(LocationForm.class);
        verify(locationService).create(eq(ADMIN), form.capture(), eq("127.0.0.1"));
        assertThat(form.getValue().isCritical()).isFalse();
        assertThat(form.getValue().isHidden()).isTrue();
    }

    @Test
    void aBlankNameAndBuildingShowOnlyTheirEnterMessageOnce() throws Exception {
        String html = mvc.perform(post("/admin/locations/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "   ").param("building", ""))
                .andExpect(status().isOk())
                .andExpect(model().attributeErrorCount("form", 2))
                .andReturn().getResponse().getContentAsString();

        for (String once : List.of("Enter a name.", "Enter a building.")) {
            assertThat(html.split(java.util.regex.Pattern.quote(once), -1).length - 1).as(once).isEqualTo(1);
        }
        assertThat(html).doesNotContain("must be at most");
        verify(locationService, never()).create(any(), any(), any());
    }

    @Test
    void blankAndTooLongFieldsAreFieldErrorsAndNothingIsSaved() throws Exception {
        mvc.perform(post("/admin/locations/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", " ").param("building", "")
                        .param("critical", "true").param("criticalNote", "x".repeat(256)))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "name", "building", "criticalNote"))
                .andExpect(content().string(containsString("Enter a name.")))
                .andExpect(content().string(containsString("Enter a building.")))
                .andExpect(content().string(containsString("Note must be at most 255 characters.")));
        mvc.perform(post("/admin/locations/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "x".repeat(101)).param("building", "y".repeat(101)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Name must be at most 100 characters.")))
                .andExpect(content().string(containsString("Building must be at most 100 characters.")));

        verify(locationService, never()).create(any(), any(), any());
    }

    @Test
    void aDuplicateBuildingAndNameIsAFieldErrorOnTheName() throws Exception {
        when(locationService.create(eq(ADMIN), any(), eq("127.0.0.1"))).thenThrow(new DuplicateLocationException());

        mvc.perform(validCreate(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/location-form"))
                .andExpect(model().attributeHasFieldErrors("form", "name"))
                .andExpect(content().string(containsString(DUPLICATE)))
                .andExpect(content().string(containsString("action=\"/admin/locations/new\"")));
    }

    @Test
    void aTamperedCheckboxValueGetsANormalMessageNotAConversionError() throws Exception {
        mvc.perform(post("/admin/locations/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Computer Lab 3").param("building", "Block B")
                        .param("critical", "maybe").param("hidden", "perhaps"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "critical", "hidden"))
                .andExpect(content().string(containsString("Choose whether this location is critical.")))
                .andExpect(content().string(containsString("Choose whether this location is hidden.")))
                .andExpect(content().string(not(containsString("Failed to convert"))))
                .andExpect(content().string(not(containsString("java.lang"))));

        verify(locationService, never()).create(any(), any(), any());
    }

    @Test
    void extraPostedFieldsNeverReachTheService() throws Exception {
        when(locationService.create(eq(ADMIN), any(), eq("127.0.0.1"))).thenReturn(12L);

        mvc.perform(validCreate(session(ADMIN)).param("id", "1").param("noteGivenWhenCritical", "true"))
                .andExpect(redirectedUrl("/admin/locations"));

        verify(locationService).create(eq(ADMIN), any(LocationForm.class), eq("127.0.0.1"));
        assertThat(LocationForm.class.getDeclaredFields()).extracting(Field::getName)
                .filteredOn(name -> !name.endsWith("_CHOICE"))
                .containsExactlyInAnyOrder("name", "building", "critical", "criticalNote", "hidden");
    }

    // ---- edit ----

    @Test
    void editFormShowsTheStoredValues() throws Exception {
        when(locationService.formFor(7)).thenReturn(storedLift());

        mvc.perform(get("/admin/locations/7/edit").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/location-form"))
                .andExpect(content().string(containsString("Edit location")))
                .andExpect(content().string(containsString("action=\"/admin/locations/7/edit\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("value=\"Block A lift\"")))
                .andExpect(content().string(containsString("value=\"" + NOTE + "\"")))
                .andExpect(content().string(containsString(TICKED_CRITICAL)))
                .andExpect(content().string(containsString("Save changes")));
    }

    @Test
    void editFormOfAMissingLocationIs404() throws Exception {
        when(locationService.formFor(99)).thenThrow(new NotFoundException("Location not found"));

        mvc.perform(get("/admin/locations/99/edit").session(session(ADMIN))).andExpect(status().isNotFound());
        mvc.perform(post("/admin/locations/99/edit").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "").param("building", "Block A"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/admin/locations/abc/edit").session(session(ADMIN))).andExpect(status().isBadRequest());
    }

    @Test
    void validEditPassesTheFormForTheIdInTheUrl() throws Exception {
        mvc.perform(post("/admin/locations/7/edit").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Block A lift").param("building", "Block A")
                        .param("_critical", "on").param("criticalNote", NOTE)
                        .param("hidden", "true").param("_hidden", "on").param("id", "1"))
                .andExpect(redirectedUrl("/admin/locations"))
                .andExpect(flash().attributeExists("success"));

        ArgumentCaptor<LocationForm> form = ArgumentCaptor.forClass(LocationForm.class);
        verify(locationService).update(eq(ADMIN), eq(7L), form.capture(), eq("127.0.0.1"));
        assertThat(form.getValue().isCritical()).as("the box was unticked").isFalse();
        assertThat(form.getValue().isHidden()).isTrue();
        assertThat(form.getValue().getName()).isEqualTo("Block A lift");
    }

    @Test
    void invalidEditShowsTheFormAgainAndSavesNothing() throws Exception {
        when(locationService.formFor(7)).thenReturn(storedLift());

        mvc.perform(post("/admin/locations/7/edit").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "").param("building", "Block A")
                        .param("critical", "true").param("_critical", "on").param("criticalNote", ""))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/location-form"))
                .andExpect(model().attributeHasFieldErrors("form", "name", "noteGivenWhenCritical"))
                .andExpect(content().string(containsString("Enter a name.")))
                .andExpect(content().string(containsString("Explain why this location is critical.")))
                .andExpect(content().string(containsString("action=\"/admin/locations/7/edit\"")));

        verify(locationService, never()).update(any(), anyLong(), any(), any());
    }

    @Test
    void aDuplicateOnEditIsAFieldErrorOnTheName() throws Exception {
        doThrow(new DuplicateLocationException())
                .when(locationService).update(eq(ADMIN), eq(7L), any(), eq("127.0.0.1"));

        mvc.perform(post("/admin/locations/7/edit").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Computer Lab 1").param("building", "Block A"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "name"))
                .andExpect(content().string(containsString(DUPLICATE)))
                .andExpect(content().string(containsString("action=\"/admin/locations/7/edit\"")));
    }

    @Test
    void thereIsNoRouteThatDeletesALocation() throws Exception {
        mvc.perform(post("/admin/locations/7/delete").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isNotFound());

        verifyNoInteractions(locationService);
    }
}
