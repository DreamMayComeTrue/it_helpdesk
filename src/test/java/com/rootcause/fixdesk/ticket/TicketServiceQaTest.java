package com.rootcause.fixdesk.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/** QA edge cases for TicketServiceImpl: boundaries the controller normally stops, and odd stored data. */
class TicketServiceQaTest {

    private static final String IP = "10.0.0.1";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);
    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final TicketDao ticketDao = mock(TicketDao.class);
    private final CategoryDao categoryDao = mock(CategoryDao.class);
    private final LocationDao locationDao = mock(LocationDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final TicketServiceImpl service = new TicketServiceImpl(ticketDao, categoryDao, locationDao,
            new OwnershipChecker(), audit, events, new CampusProperties("07-555 0100"));

    private static Ticket ticket(long reporterId, String status) {
        return new Ticket(7, "Projector will not turn on", "No light.", 2, 4, null, reporterId, null, status,
                "PENDING", null, null, "NONE", false, true, null, null, null, CREATED, CREATED, null,
                "Projector / AV", "Lecture Room 1", "Block A", "Aina", null);
    }

    private static TicketForm form(String title, String description) {
        TicketForm form = new TicketForm();
        form.setTitle(title);
        form.setDescription(description);
        form.setCategoryId(2L);
        form.setLocationId(4L);
        form.setFormInDanger(false);
        form.setFormHasAlternative(true);
        return form;
    }

    @Test
    void createAcceptsExactly150And5000CharactersAfterTrimming() {
        when(categoryDao.exists(2)).thenReturn(true);
        when(locationDao.isVisible(4)).thenReturn(true);
        when(ticketDao.insert(any())).thenReturn(3L);

        service.create(OWNER, form("  " + "t".repeat(150) + "  ", "d".repeat(5000)), IP);

        ArgumentCaptor<NewTicket> inserted = ArgumentCaptor.forClass(NewTicket.class);
        verify(ticketDao).insert(inserted.capture());
        assertThat(inserted.getValue().title()).hasSize(150);
        assertThat(inserted.getValue().description()).hasSize(5000);
        assertThat(inserted.getValue().reporterId()).isEqualTo(OWNER.id());
    }

    @Test
    void createRefusesTextOneCharacterOverTheColumnEvenIfTheControllerMissedIt() {
        when(categoryDao.exists(2)).thenReturn(true);
        when(locationDao.isVisible(4)).thenReturn(true);

        assertThatThrownBy(() -> service.create(OWNER, form("t".repeat(151), "d".repeat(20)), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(OWNER, form("Projector", "d".repeat(5001)), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(OWNER, form(" \t\n ", "d".repeat(20)), IP))
                .isInstanceOf(IllegalArgumentException.class);

        verify(ticketDao, never()).insert(any());
    }

    @Test
    void theAuditDetailOfACreateHoldsNoTicketTextEvenUnicode() {
        when(categoryDao.exists(2)).thenReturn(true);
        when(locationDao.isVisible(4)).thenReturn(true);
        when(ticketDao.insert(any())).thenReturn(3L);
        String title = "Lif rosak 投影仪";

        service.create(OWNER, form(title, "Seseorang tersekat di dalam lif."), IP);

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit).log(eq(OWNER.id()), eq("TICKET_CREATED"), eq("TICKET"), eq(3L), detail.capture(), eq(IP));
        assertThat(detail.getValue()).doesNotContain("rosak").doesNotContain("tersekat")
                .isEqualTo("category=2 location=4 inDanger=false hasAlternative=true");
    }

    @Test
    void aBlankCancelReasonIsStoredAsNoNoteAndAReasonOf500IsKept() {
        when(ticketDao.findById(7)).thenReturn(Optional.of(ticket(OWNER.id(), "OPEN")));
        when(ticketDao.cancelByOwner(7, OWNER.id(), "OPEN")).thenReturn(1);

        service.cancel(OWNER, 7, "   \n  ", IP);
        verify(ticketDao).insertStatusHistory(7, "OPEN", "CANCELLED", OWNER.id(), null);

        String reason = "r".repeat(500);
        service.cancel(OWNER, 7, " " + reason + " ", IP);
        verify(ticketDao).insertStatusHistory(7, "OPEN", "CANCELLED", OWNER.id(), reason);
    }

    @Test
    void anAdminWhoHappensToBeTheReporterCanReadButGetsNoOwnerButtons() {
        // A user promoted to admin keeps their old tickets; RoleGuard keeps admins off edit and cancel.
        when(ticketDao.findById(7)).thenReturn(Optional.of(ticket(ADMIN.id(), "OPEN")));

        TicketView view = service.get(ADMIN, 7, IP);

        assertThat(view.canEdit()).isFalse();
        assertThat(view.canCancel()).isFalse();
    }

    @Test
    void aTicketWhoseLocationRowCannotBeReadStillRenders() {
        when(ticketDao.findById(7)).thenReturn(Optional.of(ticket(OWNER.id(), "OPEN")));
        when(locationDao.findById(4)).thenReturn(Optional.empty());

        TicketView view = service.get(OWNER, 7, IP);

        assertThat(view.locationCritical()).isFalse();
        assertThat(view.locationCriticalNote()).isNull();
        assertThat(view.canEdit()).isTrue();
    }

    @Test
    void aDeniedEditOrCancelNeverReachesAWriteAndIsAuditedOnce() {
        SessionUser other = new SessionUser(11, "Daniel", Role.USER);
        when(ticketDao.findById(7)).thenReturn(Optional.of(ticket(OWNER.id(), "OPEN")));
        TicketEditForm edit = form("Projector flickers", "It flickers then goes dark.");

        assertThatThrownBy(() -> service.update(other, 7, edit, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.cancel(other, 7, null, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.editForm(other, 7, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.editFormOptions(other, 7, IP)).isInstanceOf(ForbiddenException.class);

        verify(ticketDao, never()).updateByOwnerWhileOpen(anyLong(), anyLong(), anyString(), anyString(), anyLong(),
                anyLong());
        verify(ticketDao, never()).cancelByOwner(anyLong(), anyLong(), anyString());
        verify(audit, org.mockito.Mockito.times(4)).log(eq(other.id()), eq("TICKET_ACCESS_DENIED"), eq("TICKET"),
                eq(7L), anyString(), eq(IP));
    }
}
