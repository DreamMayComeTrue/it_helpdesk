package com.rootcause.fixdesk.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** QA: the "nothing changed" comparison of TicketServiceImpl.update. */
class TicketServiceNoChangeQaTest {

    private static final String IP = "10.0.0.1";
    private static final String TITLE = "Projector will not turn on";
    private static final String DESCRIPTION = "Line one of the problem.\nLine two of the problem.";
    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    private final TicketDao ticketDao = mock(TicketDao.class);
    private final CategoryDao categoryDao = mock(CategoryDao.class);
    private final LocationDao locationDao = mock(LocationDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final TicketServiceImpl service = new TicketServiceImpl(ticketDao, categoryDao, locationDao,
            new OwnershipChecker(), audit, events, new CampusProperties("07-555 0100"));

    private void stored(String description) {
        when(ticketDao.findById(7)).thenReturn(Optional.of(new Ticket(7, TITLE, description, 2, 4, null,
                OWNER.id(), null, "OPEN", "PENDING", null, null, "NONE", false, true, null, null, null, CREATED,
                CREATED, null, "Projector / AV", "Lecture Room 1", "Block A", "Aina", null)));
        when(categoryDao.exists(anyLong())).thenReturn(true);
        when(ticketDao.updateByOwnerWhileOpen(anyLong(), anyLong(), any(), any(), anyLong(), anyLong()))
                .thenReturn(1);
    }

    private static TicketEditForm form(String title, String description, long category, long location) {
        TicketEditForm form = new TicketEditForm();
        form.setTitle(title);
        form.setDescription(description);
        form.setCategoryId(category);
        form.setLocationId(location);
        return form;
    }

    private void nothingWritten() {
        verify(ticketDao, never()).updateByOwnerWhileOpen(anyLong(), anyLong(), any(), any(), anyLong(), anyLong());
        verifyNoInteractions(audit, events);
    }

    @Test
    void trailingSpacesAroundTheSameTextAreNoChange() {
        stored(DESCRIPTION);

        assertThat(service.update(OWNER, 7, form("  " + TITLE + "  ", "\n" + DESCRIPTION + "  \n", 2, 4), IP))
                .isFalse();

        nothingWritten();
    }

    @Test
    void changingOnlyTheCategoryIsAChange() {
        stored(DESCRIPTION);

        assertThat(service.update(OWNER, 7, form(TITLE, DESCRIPTION, 3, 4), IP)).isTrue();

        verify(ticketDao).updateByOwnerWhileOpen(7, 10, TITLE, DESCRIPTION, 3, 4);
        verify(audit).log(10L, "TICKET_UPDATED", "TICKET", 7L, "changed: category", IP);
    }

    @Test
    void changingOnlyTheLocationIsAChange() {
        stored(DESCRIPTION);
        when(locationDao.isVisible(5)).thenReturn(true);

        assertThat(service.update(OWNER, 7, form(TITLE, DESCRIPTION, 2, 5), IP)).isTrue();

        verify(ticketDao).updateByOwnerWhileOpen(7, 10, TITLE, DESCRIPTION, 2, 5);
        verify(audit).log(10L, "TICKET_UPDATED", "TICKET", 7L, "changed: location", IP);
    }

    @Test
    void keepingAHiddenLocationTheTicketAlreadyHasIsNoChangeAndNeedsNoVisibilityCheck() {
        stored(DESCRIPTION);
        when(locationDao.isVisible(4)).thenReturn(false);

        assertThat(service.update(OWNER, 7, form(TITLE, DESCRIPTION, 2, 4), IP)).isFalse();

        nothingWritten();
    }

    @Test
    void aChangeOnlyInLetterCaseIsAChange() {
        stored(DESCRIPTION);

        assertThat(service.update(OWNER, 7, form(TITLE.toUpperCase(), DESCRIPTION, 2, 4), IP)).isTrue();

        verify(audit).log(10L, "TICKET_UPDATED", "TICKET", 7L, "changed: title", IP);
    }

    @Test
    void aNoChangeSaveOfATicketThatIsNoLongerOpenIsStillRefused() {
        when(ticketDao.findById(7)).thenReturn(Optional.of(new Ticket(7, TITLE, DESCRIPTION, 2, 4, null,
                OWNER.id(), 20L, "IN_PROGRESS", "PENDING", null, null, "NONE", false, true, null, null, null,
                CREATED, CREATED, null, "Projector / AV", "Lecture Room 1", "Block A", "Aina", "Farid")));

        assertThatThrownBy(() -> service.update(OWNER, 7, form(TITLE, DESCRIPTION, 2, 4), IP))
                .isInstanceOf(TicketStateException.class);

        nothingWritten();
    }

    @Test
    void aNoChangeSaveByAnotherUserIsStillDeniedAndAudited() {
        stored(DESCRIPTION);
        SessionUser other = new SessionUser(11, "Daniel", Role.USER);

        assertThatThrownBy(() -> service.update(other, 7, form(TITLE, DESCRIPTION, 2, 4), IP))
                .isInstanceOf(com.rootcause.fixdesk.common.ForbiddenException.class);

        verify(audit).log(11L, "TICKET_ACCESS_DENIED", "TICKET", 7L, "edit", IP);
        verify(ticketDao, never()).updateByOwnerWhileOpen(anyLong(), anyLong(), anyString(), anyString(), anyLong(),
                anyLong());
    }

    /**
     * A description stored with CR LF (a row written before the line-break normalisation, or
     * outside the form) is saved with LF only on the next edit. The service reports that as a
     * change (true, "changed: description"), which is correct: the stored bytes do change.
     */
    @Test
    void aDescriptionStoredWithCrLfIsRewrittenWithLfOnlyAndReportedAsChanged() {
        stored(DESCRIPTION.replace("\n", "\r\n"));

        assertThat(service.update(OWNER, 7, form(TITLE, DESCRIPTION, 2, 4), IP)).isTrue();

        verify(ticketDao).updateByOwnerWhileOpen(7, 10, TITLE, DESCRIPTION, 2, 4);
        verify(audit).log(10L, "TICKET_UPDATED", "TICKET", 7L, "changed: description", IP);
    }
}
