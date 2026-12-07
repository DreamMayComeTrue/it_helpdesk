package com.rootcause.fixdesk.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

class TicketServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final String PHONE = "07-555 0100";
    private static final long TICKET_ID = 7;
    private static final String TITLE = "Projector will not turn on";
    private static final String DESCRIPTION = "The ceiling projector shows no light at all.";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser OTHER_USER = new SessionUser(11, "Daniel", Role.USER);
    private static final SessionUser ASSIGNEE = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser OTHER_TECH = new SessionUser(21, "Mei Ling", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final TicketDao ticketDao = mock(TicketDao.class);
    private final CategoryDao categoryDao = mock(CategoryDao.class);
    private final LocationDao locationDao = mock(LocationDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final TicketServiceImpl service = new TicketServiceImpl(ticketDao, categoryDao, locationDao,
            new OwnershipChecker(), audit, events, new CampusProperties(PHONE));

    /** Ticket 7: reported by user 10, category 2, location 4, assigned to technician 20 unless OPEN. */
    private static Ticket ticket(TicketStatus status) {
        Long assignee = status == TicketStatus.OPEN ? null : ASSIGNEE.id();
        return new Ticket(TICKET_ID, TITLE, DESCRIPTION, 2, 4, null, OWNER.id(), assignee, status.name(),
                "PENDING", null, null, "NONE", true, false, null, null, null, CREATED, CREATED, null,
                "Projector / AV", "Lecture Room 1", "Block A", "Aina", assignee == null ? null : "Farid");
    }

    private void stored(TicketStatus status) {
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(ticket(status)));
    }

    private static TicketForm newTicketForm() {
        TicketForm form = new TicketForm();
        form.setTitle("  " + TITLE + " ");
        form.setDescription(DESCRIPTION + "\n");
        form.setCategoryId(2L);
        form.setLocationId(4L);
        form.setFormInDanger(true);
        form.setFormHasAlternative(false);
        return form;
    }

    private void categoryAndLocationAreOffered() {
        when(categoryDao.exists(2)).thenReturn(true);
        when(locationDao.isVisible(4)).thenReturn(true);
    }

    private void nothingWasWritten() {
        verify(ticketDao, never()).insert(any());
        verify(ticketDao, never()).insertStatusHistory(anyLong(), any(), any(), anyLong(), any());
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    // ---- newFormOptions ----

    @Test
    void newFormOptionsOfferEveryCategoryTheVisibleLocationsAndThePhone() {
        List<Category> categories = List.of(new Category(1, "Network"), new Category(5, "Software"));
        List<Location> visible = List.of(new Location(1, "Computer Lab 1", "Block A", false, null, false));
        when(categoryDao.findAll()).thenReturn(categories);
        when(locationDao.findVisible()).thenReturn(visible);

        TicketFormOptions options = service.newFormOptions();

        assertThat(options.categories()).isEqualTo(categories);
        assertThat(options.locations()).isEqualTo(visible);
        assertThat(options.campusSecurityPhone()).isEqualTo(PHONE);
        verify(locationDao, never()).findAll();
    }

    // ---- create ----

    @Test
    void createInsertsAnOpenTicketForTheActorWithItsFirstHistoryRow() {
        categoryAndLocationAreOffered();
        when(ticketDao.insert(any())).thenReturn(42L);

        long id = service.create(OWNER, newTicketForm(), IP);

        assertThat(id).isEqualTo(42L);
        // Reporter from the session; text trimmed. Status and priority are literals in the INSERT.
        verify(ticketDao).insert(new NewTicket(TITLE, DESCRIPTION, 2, 4, OWNER.id(), true, false));
        verify(ticketDao).insertStatusHistory(42L, null, "OPEN", OWNER.id(), null);
    }

    @Test
    void createIsAuditedWithoutTheTicketText() {
        categoryAndLocationAreOffered();
        when(ticketDao.insert(any())).thenReturn(42L);

        service.create(OWNER, newTicketForm(), IP);

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit).log(eq(10L), eq("TICKET_CREATED"), eq("TICKET"), eq(42L), detail.capture(), eq(IP));
        assertThat(detail.getValue()).isEqualTo("category=2 location=4 inDanger=true hasAlternative=false");
        assertThat(detail.getValue()).doesNotContain(TITLE).doesNotContain(DESCRIPTION);
    }

    @Test
    void createPublishesOneEventForTheTriageModule() {
        categoryAndLocationAreOffered();
        when(ticketDao.insert(any())).thenReturn(42L);

        service.create(OWNER, newTicketForm(), IP);

        verify(events).publishEvent(new TicketCreatedEvent(42, OWNER.id(), true));
        verifyNoMoreInteractions(events);
    }

    @Test
    void createRefusesAHiddenOrUnknownLocation() {
        when(categoryDao.exists(2)).thenReturn(true);
        when(locationDao.isVisible(4)).thenReturn(false);

        assertThatThrownBy(() -> service.create(OWNER, newTicketForm(), IP))
                .isInstanceOf(IllegalArgumentException.class);
        nothingWasWritten();
    }

    @Test
    void createRefusesAnUnknownCategory() {
        when(categoryDao.exists(2)).thenReturn(false);
        when(locationDao.isVisible(4)).thenReturn(true);

        assertThatThrownBy(() -> service.create(OWNER, newTicketForm(), IP))
                .isInstanceOf(IllegalArgumentException.class);
        nothingWasWritten();
    }

    @Test
    void createRefusesAFormWithoutASafetyAnswerOrWithBlankText() {
        categoryAndLocationAreOffered();
        TicketForm noAnswer = newTicketForm();
        noAnswer.setFormInDanger(null);
        TicketForm blankTitle = newTicketForm();
        blankTitle.setTitle("   ");

        assertThatThrownBy(() -> service.create(OWNER, noAnswer, IP)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(OWNER, blankTitle, IP)).isInstanceOf(IllegalArgumentException.class);
        nothingWasWritten();
    }

    @Test
    void onlyAUserCanCreateATicket() {
        categoryAndLocationAreOffered();

        assertThatThrownBy(() -> service.create(ASSIGNEE, newTicketForm(), IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.create(ADMIN, newTicketForm(), IP)).isInstanceOf(ForbiddenException.class);
        nothingWasWritten();
    }

    @Test
    void createRunsInOneTransactionSoTheTicketAndItsHistoryRowStandOrFallTogether() throws Exception {
        assertThat(TicketServiceImpl.class.getMethod("create", SessionUser.class, TicketForm.class, String.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
    }

    // ---- editForm and editFormOptions ----

    @Test
    void editFormCarriesTheCurrentValuesOfAnOpenTicketForItsOwner() {
        stored(TicketStatus.OPEN);

        TicketEditForm form = service.editForm(OWNER, TICKET_ID, IP);

        assertThat(form.getTitle()).isEqualTo(TITLE);
        assertThat(form.getDescription()).isEqualTo(DESCRIPTION);
        assertThat(form.getCategoryId()).isEqualTo(2L);
        assertThat(form.getLocationId()).isEqualTo(4L);
    }

    @Test
    void editFormIsRefusedOnceTheTicketIsNoLongerOpen() {
        stored(TicketStatus.IN_PROGRESS);

        assertThatThrownBy(() -> service.editForm(OWNER, TICKET_ID, IP))
                .isInstanceOf(TicketStateException.class).hasMessage("Only open tickets can be edited.");
    }

    @Test
    void editFormIsForTheReporterOnlyNotAnAdminOrTheAssignee() {
        stored(TicketStatus.IN_PROGRESS);

        assertThatThrownBy(() -> service.editForm(ADMIN, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.editForm(ASSIGNEE, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.editFormOptions(OTHER_USER, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);
        verify(audit).log(1L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "edit", IP);
        verify(audit).log(20L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "edit", IP);
        verify(audit).log(11L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "edit", IP);
    }

    @Test
    void editFormOptionsAddTheTicketsOwnLocationWhenItIsHiddenNow() {
        stored(TicketStatus.OPEN);
        Location visible = new Location(1, "Computer Lab 1", "Block A", false, null, false);
        Location hiddenOwn = new Location(4, "Lecture Room 1", "Block A", false, null, true);
        when(locationDao.findVisible()).thenReturn(List.of(visible));
        when(locationDao.findById(4)).thenReturn(Optional.of(hiddenOwn));

        assertThat(service.editFormOptions(OWNER, TICKET_ID, IP).locations()).containsExactly(visible, hiddenOwn);
    }

    @Test
    void editFormOptionsDoNotRepeatALocationThatIsStillVisible() {
        stored(TicketStatus.OPEN);
        Location own = new Location(4, "Lecture Room 1", "Block A", false, null, false);
        when(locationDao.findVisible()).thenReturn(List.of(own));

        TicketFormOptions options = service.editFormOptions(OWNER, TICKET_ID, IP);

        assertThat(options.locations()).containsExactly(own);
        assertThat(options.campusSecurityPhone()).isEqualTo(PHONE);
    }

    // ---- update ----

    private static TicketEditForm editedForm() {
        TicketEditForm form = new TicketEditForm();
        form.setTitle(" Projector flickers and then turns off ");
        form.setDescription("It now turns on, flickers for a minute and goes dark.");
        form.setCategoryId(3L);
        form.setLocationId(5L);
        return form;
    }

    private void editedChoicesAreOffered() {
        when(categoryDao.exists(3)).thenReturn(true);
        when(locationDao.isVisible(5)).thenReturn(true);
    }

    private void nothingWasUpdated() {
        verify(ticketDao, never()).updateByOwnerWhileOpen(anyLong(), anyLong(), any(), any(), anyLong(), anyLong());
        verify(ticketDao, never()).cancelByOwner(anyLong(), anyLong(), any());
        verify(ticketDao, never()).insertStatusHistory(anyLong(), any(), any(), anyLong(), any());
        verifyNoInteractions(events);
    }

    @Test
    void ownerEditOfAnOpenTicketUpdatesTheFourFieldsAndIsAuditedAndAnnounced() {
        stored(TicketStatus.OPEN);
        editedChoicesAreOffered();
        when(ticketDao.updateByOwnerWhileOpen(anyLong(), anyLong(), any(), any(), anyLong(), anyLong())).thenReturn(1);

        boolean changed = service.update(OWNER, TICKET_ID, editedForm(), IP);

        assertThat(changed).isTrue();
        verify(ticketDao).updateByOwnerWhileOpen(TICKET_ID, OWNER.id(), "Projector flickers and then turns off",
                "It now turns on, flickers for a minute and goes dark.", 3, 5);
        verify(audit).log(10L, "TICKET_UPDATED", "TICKET", TICKET_ID,
                "changed: title, description, category, location", IP);
        verify(events).publishEvent(new TicketUpdatedEvent(TICKET_ID));
        verify(ticketDao, never()).insertStatusHistory(anyLong(), any(), any(), anyLong(), any());
    }

    @Test
    void theAuditOfAnEditNamesOnlyTheFieldsThatChanged() {
        stored(TicketStatus.OPEN);
        when(categoryDao.exists(2)).thenReturn(true);
        when(ticketDao.updateByOwnerWhileOpen(anyLong(), anyLong(), any(), any(), anyLong(), anyLong())).thenReturn(1);
        TicketEditForm form = service.editForm(OWNER, TICKET_ID, IP);
        form.setDescription("A longer description with one more detail.");

        service.update(OWNER, TICKET_ID, form, IP);

        verify(audit).log(10L, "TICKET_UPDATED", "TICKET", TICKET_ID, "changed: description", IP);
    }

    @Test
    void savingAnEditThatChangesNothingWritesNothing() {
        stored(TicketStatus.OPEN);
        when(categoryDao.exists(2)).thenReturn(true);

        boolean changed = service.update(OWNER, TICKET_ID, service.editForm(OWNER, TICKET_ID, IP), IP);

        assertThat(changed).as("nothing changed, and the caller is told so").isFalse();
        nothingWasUpdated();
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void anInProgressTicketCannotBeEdited() {
        stored(TicketStatus.IN_PROGRESS);
        editedChoicesAreOffered();

        assertThatThrownBy(() -> service.update(OWNER, TICKET_ID, editedForm(), IP))
                .isInstanceOf(TicketStateException.class).hasMessage("Only open tickets can be edited.");
        nothingWasUpdated();
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void anEditThatLosesTheRaceWithAStatusChangeWritesNoAuditAndNoEvent() {
        stored(TicketStatus.OPEN);
        editedChoicesAreOffered();
        when(ticketDao.updateByOwnerWhileOpen(anyLong(), anyLong(), any(), any(), anyLong(), anyLong())).thenReturn(0);

        assertThatThrownBy(() -> service.update(OWNER, TICKET_ID, editedForm(), IP))
                .isInstanceOf(TicketStateException.class).hasMessageContaining("changed while you were editing");
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    @Test
    void anAdminOrTheAssigneeCannotEditSomeoneElsesTicket() {
        stored(TicketStatus.OPEN);
        editedChoicesAreOffered();

        assertThatThrownBy(() -> service.update(ADMIN, TICKET_ID, editedForm(), IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.update(ASSIGNEE, TICKET_ID, editedForm(), IP)).isInstanceOf(ForbiddenException.class);
        nothingWasUpdated();
        verify(audit).log(1L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "edit", IP);
        verify(audit).log(20L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "edit", IP);
    }

    @Test
    void anEditCannotMoveTheTicketToAHiddenLocationOrAnUnknownCategory() {
        stored(TicketStatus.OPEN);
        when(categoryDao.exists(3)).thenReturn(true);
        when(locationDao.isVisible(5)).thenReturn(false);
        assertThatThrownBy(() -> service.update(OWNER, TICKET_ID, editedForm(), IP))
                .isInstanceOf(IllegalArgumentException.class);

        when(categoryDao.exists(3)).thenReturn(false);
        when(locationDao.isVisible(5)).thenReturn(true);
        assertThatThrownBy(() -> service.update(OWNER, TICKET_ID, editedForm(), IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasUpdated();
    }

    @Test
    void anEditMayKeepTheTicketsOwnLocationEvenWhenItIsHiddenNow() {
        stored(TicketStatus.OPEN);
        when(categoryDao.exists(2)).thenReturn(true);
        when(locationDao.isVisible(4)).thenReturn(false);
        when(ticketDao.updateByOwnerWhileOpen(anyLong(), anyLong(), any(), any(), anyLong(), anyLong())).thenReturn(1);
        TicketEditForm form = service.editForm(OWNER, TICKET_ID, IP);
        form.setTitle("Projector is dead again");

        service.update(OWNER, TICKET_ID, form, IP);

        verify(ticketDao).updateByOwnerWhileOpen(TICKET_ID, OWNER.id(), "Projector is dead again", DESCRIPTION, 2, 4);
    }

    // ---- cancel ----

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "IN_PROGRESS"})
    void ownerCancelWritesTheStatusTheHistoryRowAndTheAudit(TicketStatus from) {
        stored(from);
        when(ticketDao.cancelByOwner(TICKET_ID, OWNER.id(), from.name())).thenReturn(1);

        service.cancel(OWNER, TICKET_ID, "  Fixed it myself.  ", IP);

        verify(ticketDao).cancelByOwner(TICKET_ID, OWNER.id(), from.name());
        verify(ticketDao).insertStatusHistory(TICKET_ID, from.name(), "CANCELLED", OWNER.id(), "Fixed it myself.");
        verify(audit).log(10L, "TICKET_CANCELLED", "TICKET", TICKET_ID, "from " + from.name(), IP);
    }

    @Test
    void cancelOfATicketInProgressAnnouncesTheOldStatusAndTheAssignee() {
        stored(TicketStatus.IN_PROGRESS);
        when(ticketDao.cancelByOwner(TICKET_ID, OWNER.id(), "IN_PROGRESS")).thenReturn(1);

        service.cancel(OWNER, TICKET_ID, null, IP);

        verify(events).publishEvent(new TicketCancelledEvent(TICKET_ID, OWNER.id(), "IN_PROGRESS", ASSIGNEE.id()));
        verifyNoMoreInteractions(events);
    }

    @Test
    void cancelOfAnOpenUnassignedTicketAnnouncesNoAssignee() {
        stored(TicketStatus.OPEN);
        when(ticketDao.cancelByOwner(TICKET_ID, OWNER.id(), "OPEN")).thenReturn(1);

        service.cancel(OWNER, TICKET_ID, "Fixed it myself", IP);

        verify(events).publishEvent(new TicketCancelledEvent(TICKET_ID, OWNER.id(), "OPEN", null));
        verifyNoMoreInteractions(events);
    }

    @Test
    void theCancelEventCarriesIdsAndTheStatusOnly() {
        assertThat(TicketCancelledEvent.class.getRecordComponents()).extracting(c -> c.getName())
                .containsExactly("ticketId", "reporterId", "fromStatus", "assigneeId");
    }

    @Test
    void aCancelWithoutAReasonStoresNoNote() {
        stored(TicketStatus.OPEN);
        when(ticketDao.cancelByOwner(TICKET_ID, OWNER.id(), "OPEN")).thenReturn(1);

        service.cancel(OWNER, TICKET_ID, "   ", IP);
        service.cancel(OWNER, TICKET_ID, null, IP);

        verify(ticketDao, times(2)).insertStatusHistory(TICKET_ID, "OPEN", "CANCELLED", OWNER.id(), null);
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"RESOLVED", "CLOSED", "CANCELLED"})
    void aTicketThatIsResolvedOrFinalCannotBeCancelled(TicketStatus status) {
        stored(status);

        assertThatThrownBy(() -> service.cancel(OWNER, TICKET_ID, null, IP))
                .isInstanceOf(TicketStateException.class).hasMessage("This ticket can no longer be cancelled.");
        nothingWasUpdated();
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void aCancelThatLosesTheRaceWithAStatusChangeWritesNoHistoryAndNoAudit() {
        stored(TicketStatus.OPEN);
        when(ticketDao.cancelByOwner(TICKET_ID, OWNER.id(), "OPEN")).thenReturn(0);

        assertThatThrownBy(() -> service.cancel(OWNER, TICKET_ID, "No longer needed", IP))
                .isInstanceOf(TicketStateException.class);
        verify(ticketDao, never()).insertStatusHistory(anyLong(), any(), any(), anyLong(), any());
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    @Test
    void anAdminOrTheAssigneeCannotCancelSomeoneElsesTicket() {
        stored(TicketStatus.IN_PROGRESS);

        assertThatThrownBy(() -> service.cancel(ADMIN, TICKET_ID, null, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.cancel(ASSIGNEE, TICKET_ID, null, IP)).isInstanceOf(ForbiddenException.class);
        nothingWasUpdated();
        verify(audit).log(1L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "cancel", IP);
        verify(audit).log(20L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "cancel", IP);
    }

    @Test
    void aReasonLongerThanTheHistoryColumnIsRefused() {
        stored(TicketStatus.OPEN);

        assertThatThrownBy(() -> service.cancel(OWNER, TICKET_ID, "x".repeat(501), IP))
                .isInstanceOf(IllegalArgumentException.class);
        nothingWasUpdated();
    }

    @Test
    void editAndCancelOfAMissingTicketAreNotFound() {
        when(ticketDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(OWNER, 99, editedForm(), IP)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.cancel(OWNER, 99, null, IP)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.editForm(OWNER, 99, IP)).isInstanceOf(NotFoundException.class);
    }

    // ---- audit detail and transactions ----

    @Test
    void noAuditDetailEverCarriesTicketTextOrTheCancelReason() {
        categoryAndLocationAreOffered();
        editedChoicesAreOffered();
        when(ticketDao.insert(any())).thenReturn(TICKET_ID);
        when(ticketDao.updateByOwnerWhileOpen(anyLong(), anyLong(), any(), any(), anyLong(), anyLong())).thenReturn(1);
        when(ticketDao.cancelByOwner(anyLong(), anyLong(), any())).thenReturn(1);
        stored(TicketStatus.OPEN);
        String reason = "The projector works again after a restart";

        service.create(OWNER, newTicketForm(), IP);
        service.update(OWNER, TICKET_ID, editedForm(), IP);
        service.cancel(OWNER, TICKET_ID, reason, IP);
        assertThatThrownBy(() -> service.get(OTHER_USER, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit, times(4)).log(any(), anyString(), eq("TICKET"), eq(TICKET_ID), detail.capture(), any());
        assertThat(detail.getAllValues()).allSatisfy(text -> assertThat(text)
                .doesNotContain(TITLE).doesNotContain(DESCRIPTION).doesNotContain(reason)
                .doesNotContain("flickers").doesNotContain("Projector"));
    }

    @Test
    void editAndCancelRunInATransactionThatKeepsTheAuditOfARefusedAttempt() throws Exception {
        Transactional update = TicketServiceImpl.class
                .getMethod("update", SessionUser.class, long.class, TicketEditForm.class, String.class)
                .getAnnotation(Transactional.class);
        Transactional cancel = TicketServiceImpl.class
                .getMethod("cancel", SessionUser.class, long.class, String.class, String.class)
                .getAnnotation(Transactional.class);

        // A ForbiddenException must not roll back the TICKET_ACCESS_DENIED row written just before it.
        assertThat(update.noRollbackFor()).containsExactly(ForbiddenException.class);
        assertThat(cancel.noRollbackFor()).containsExactly(ForbiddenException.class);
    }

    // ---- listMine ----

    @Test
    void listMineAsksOnlyForTheActorsOwnTickets() {
        List<TicketSummary> rows = List.of(summary(3, "OPEN"), summary(2, "CANCELLED"));
        when(ticketDao.findByReporter(OWNER.id())).thenReturn(rows);

        assertThat(service.listMine(OWNER, null)).isEqualTo(rows);
        verify(ticketDao).findByReporter(10L);
    }

    @Test
    void listMineCanKeepOneStatus() {
        when(ticketDao.findByReporter(OWNER.id())).thenReturn(List.of(summary(3, "OPEN"), summary(2, "CANCELLED")));

        assertThat(service.listMine(OWNER, TicketStatus.CANCELLED)).extracting(TicketSummary::id).containsExactly(2L);
    }

    private static TicketSummary summary(long id, String status) {
        return new TicketSummary(id, TITLE, status, "PENDING", "NONE", "Network", "Computer Lab 2", "Block A",
                CREATED, CREATED);
    }

    // ---- get ----

    @Test
    void reporterAssigneeAndAdminCanOpenTheTicket() {
        stored(TicketStatus.IN_PROGRESS);

        assertThat(service.get(OWNER, TICKET_ID, IP).title()).isEqualTo(TITLE);
        assertThat(service.get(ASSIGNEE, TICKET_ID, IP).title()).isEqualTo(TITLE);
        assertThat(service.get(ADMIN, TICKET_ID, IP).title()).isEqualTo(TITLE);
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void anotherUserIsRefusedAndTheAttemptIsAudited() {
        stored(TicketStatus.IN_PROGRESS);

        assertThatThrownBy(() -> service.get(OTHER_USER, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);
        verify(audit).log(11L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "view", IP);
    }

    @Test
    void aTechnicianWhoIsNotTheAssigneeIsRefusedAndAudited() {
        stored(TicketStatus.IN_PROGRESS);

        assertThatThrownBy(() -> service.get(OTHER_TECH, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);
        verify(audit).log(21L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "view", IP);
    }

    // ---- the shared queue: a technician and an OPEN ticket ----

    /** Ticket 7 still OPEN, but already assigned to technician 20 by an admin. */
    private void storedOpenAndAssigned() {
        Ticket open = ticket(TicketStatus.OPEN);
        Ticket assigned = new Ticket(open.id(), open.title(), open.description(), open.categoryId(),
                open.locationId(), null, open.reporterId(), ASSIGNEE.id(), open.status(), open.priority(), null,
                null, "NONE", true, false, null, null, null, CREATED, CREATED, null, open.categoryName(),
                open.locationName(), open.locationBuilding(), open.reporterName(), "Farid");
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(assigned));
    }

    @Test
    void anyTechnicianCanOpenAnOpenTicketThatNobodyIsAssignedTo() {
        stored(TicketStatus.OPEN);

        assertThat(service.get(ASSIGNEE, TICKET_ID, IP).title()).isEqualTo(TITLE);
        assertThat(service.get(OTHER_TECH, TICKET_ID, IP).title()).isEqualTo(TITLE);
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void aTechnicianLookingAtAnUnassignedOpenTicketGetsNoOwnerActions() {
        stored(TicketStatus.OPEN);

        TicketView view = service.get(OTHER_TECH, TICKET_ID, IP);

        assertThat(view.canEdit()).isFalse();
        assertThat(view.canCancel()).isFalse();
    }

    @Test
    void aTechnicianIsRefusedAnOpenTicketThatIsAssignedToAnotherTechnician() {
        storedOpenAndAssigned();

        assertThat(service.get(ASSIGNEE, TICKET_ID, IP).title()).as("the assignee").isEqualTo(TITLE);
        assertThatThrownBy(() -> service.get(OTHER_TECH, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);
        verify(audit).log(21L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "view", IP);
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"IN_PROGRESS", "RESOLVED", "CLOSED", "CANCELLED"})
    void aTechnicianIsRefusedEveryTicketOfAnotherTechnicianOnceItIsNoLongerOpen(TicketStatus status) {
        stored(status);

        assertThatThrownBy(() -> service.get(OTHER_TECH, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);
        verify(audit).log(21L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "view", IP);
    }

    @Test
    void anotherUserIsStillRefusedAnOpenUnassignedTicket() {
        stored(TicketStatus.OPEN);

        assertThatThrownBy(() -> service.get(OTHER_USER, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);
        verify(audit).log(11L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "view", IP);
    }

    @Test
    void aMissingTicketIsNotFound() {
        when(ticketDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(OWNER, 99, IP)).isInstanceOf(NotFoundException.class);
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void theViewCarriesTheDisplayFieldsTheLocationNoteAndThePhone() {
        stored(TicketStatus.OPEN);
        when(locationDao.findById(4)).thenReturn(
                Optional.of(new Location(4, "Block A lift", "Block A", true, "only access to floors 2 to 5", false)));

        TicketView view = service.get(OWNER, TICKET_ID, IP);

        assertThat(view.id()).isEqualTo(TICKET_ID);
        assertThat(view.description()).isEqualTo(DESCRIPTION);
        assertThat(view.statusLabel()).isEqualTo("Open");
        assertThat(view.categoryName()).isEqualTo("Projector / AV");
        assertThat(view.locationCritical()).isTrue();
        assertThat(view.locationCriticalNote()).isEqualTo("only access to floors 2 to 5");
        assertThat(view.assigneeName()).isNull();
        assertThat(view.formInDanger()).isTrue();
        assertThat(view.formHasAlternative()).isFalse();
        assertThat(view.hasAttachment()).isFalse();
        assertThat(view.campusSecurityPhone()).isEqualTo(PHONE);
    }

    @Test
    void onlyTheOwnerMayEditWhileOpenAndCancelWhileOpenOrInProgress() {
        stored(TicketStatus.OPEN);
        assertThat(service.get(OWNER, TICKET_ID, IP).canEdit()).isTrue();
        assertThat(service.get(OWNER, TICKET_ID, IP).canCancel()).isTrue();
        assertThat(service.get(ADMIN, TICKET_ID, IP).canEdit()).isFalse();
        assertThat(service.get(ADMIN, TICKET_ID, IP).canCancel()).isFalse();

        stored(TicketStatus.IN_PROGRESS);
        assertThat(service.get(OWNER, TICKET_ID, IP).canEdit()).isFalse();
        assertThat(service.get(OWNER, TICKET_ID, IP).canCancel()).isTrue();
        assertThat(service.get(ASSIGNEE, TICKET_ID, IP).canCancel()).isFalse();

        for (TicketStatus done : List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED, TicketStatus.CANCELLED)) {
            stored(done);
            assertThat(service.get(OWNER, TICKET_ID, IP).canEdit()).as("edit " + done).isFalse();
            assertThat(service.get(OWNER, TICKET_ID, IP).canCancel()).as("cancel " + done).isFalse();
        }
    }
}
