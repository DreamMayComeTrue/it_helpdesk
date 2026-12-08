package com.rootcause.fixdesk.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

/** The audit pages with a mocked DAO, a mocked audit log and a fixed clock. */
class AuditQueryServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");
    /** 8 December 2026, 10:00 in Kuala Lumpur. */
    private static final Instant NOW_INSTANT = Instant.parse("2026-12-08T02:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 8, 9, 0);

    private static final SessionUser USER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Noraini", Role.ADMIN);

    private final AuditQueryDao dao = mock(AuditQueryDao.class);
    private final AuditService audit = mock(AuditService.class);

    private final AuditQueryServiceImpl service = new AuditQueryServiceImpl(dao, audit,
            Clock.fixed(NOW_INSTANT, ZONE));

    // ---- fixtures ----

    private static AuditRow row(long id) {
        return new AuditRow(id, AT.minusMinutes(id), 20L, "Farid", "TECHNICIAN", "TICKET_STARTED", "TICKET", 7L,
                "status: OPEN to IN_PROGRESS", IP);
    }

    /** {@code count} rows with the ids 1 to count, in the order the DAO returns them. */
    private static List<AuditRow> rows(int count) {
        List<AuditRow> rows = new ArrayList<>();
        for (long id = 1; id <= count; id++) {
            rows.add(row(id));
        }
        return rows;
    }

    private static AuditSearchForm form(String page, String size) {
        AuditSearchForm form = new AuditSearchForm();
        form.setPage(page);
        form.setSize(size);
        return form;
    }

    private void daoReturns(int count) {
        when(dao.search(any(), anyInt(), anyInt())).thenReturn(rows(count));
    }

    /** The filter, the limit and the offset of the one search that was made. */
    private Object[] searched() {
        ArgumentCaptor<AuditFilter> filter = ArgumentCaptor.forClass(AuditFilter.class);
        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> offset = ArgumentCaptor.forClass(Integer.class);
        verify(dao).search(filter.capture(), limit.capture(), offset.capture());
        return new Object[] {filter.getValue(), limit.getValue(), offset.getValue()};
    }

    // ---- searching: paging ----

    @Test
    void theFirstPageAsksForOneRowMoreThanAPageHoldsFromTheStart() {
        daoReturns(3);

        AuditSearchView view = service.search(ADMIN, new AuditSearchForm(), IP);

        Object[] searched = searched();
        // The default size is 50: 51 rows are asked for, none is skipped.
        assertThat(searched[1]).isEqualTo(51);
        assertThat(searched[2]).isEqualTo(0);
        assertThat(view.filter()).isSameAs(searched[0]);
        assertThat(view.rows()).hasSize(3);
        assertThat(view.hasNext()).isFalse();
    }

    @Test
    void aLaterPageSkipsTheRowsOfThePagesBeforeIt() {
        daoReturns(0);

        service.search(ADMIN, form("3", "25"), IP);

        Object[] searched = searched();
        assertThat(searched[1]).isEqualTo(26);
        // (3 - 1) * 25.
        assertThat(searched[2]).isEqualTo(50);
    }

    @Test
    void theLastAllowedPageOfTheLargestSizeSkips49900Rows() {
        daoReturns(0);

        service.search(ADMIN, form("500", "100"), IP);

        Object[] searched = searched();
        assertThat(searched[1]).isEqualTo(101);
        assertThat(searched[2]).isEqualTo(49_900);
    }

    @Test
    void oneRowMoreThanThePageMeansAnOlderPageFollowsAndTheExtraRowIsDropped() {
        daoReturns(26);

        AuditSearchView view = service.search(ADMIN, form("1", "25"), IP);

        assertThat(view.hasNext()).isTrue();
        assertThat(view.older()).isTrue();
        assertThat(view.rows()).hasSize(25);
        // The rows stay in the order of the DAO; the 26th is the one that is left out.
        assertThat(view.rows()).extracting(AuditRow::id).startsWith(1L, 2L).endsWith(25L).doesNotContain(26L);
    }

    @Test
    void exactlyOnePageOfRowsMeansNothingFollows() {
        daoReturns(25);

        AuditSearchView view = service.search(ADMIN, form("1", "25"), IP);

        assertThat(view.hasNext()).isFalse();
        assertThat(view.older()).isFalse();
        assertThat(view.rows()).hasSize(25);
    }

    @Test
    void noRowsIsAnEmptyPageAndNoError() {
        daoReturns(0);

        AuditSearchView view = service.search(ADMIN, new AuditSearchForm(), IP);

        assertThat(view.rows()).isEmpty();
        assertThat(view.hasNext()).isFalse();
        assertThat(view.filter().errors()).isEmpty();
    }

    @Test
    void onTheLastAllowedPageNoOlderLinkIsOfferedEvenWhenRowsFollow() {
        daoReturns(26);

        AuditSearchView view = service.search(ADMIN, form("500", "25"), IP);

        assertThat(view.hasNext()).isTrue();
        // Page 501 would only be refused.
        assertThat(view.older()).isFalse();
    }

    // ---- searching: the filter ----

    @Test
    void theDefaultRangeEndsOnTheDayOfTheClock() {
        daoReturns(0);

        AuditSearchView view = service.search(ADMIN, new AuditSearchForm(), IP);

        assertThat(view.filter().to()).isEqualTo(TODAY);
        assertThat(view.filter().from()).isEqualTo(TODAY.minusDays(29));
        assertThat(view.filter().start()).isEqualTo(LocalDateTime.of(2026, 11, 9, 0, 0));
        assertThat(view.filter().endExclusive()).isEqualTo(LocalDateTime.of(2026, 12, 9, 0, 0));
    }

    @Test
    void theCheckedFiltersReachTheDao() {
        daoReturns(0);
        AuditSearchForm form = new AuditSearchForm();
        form.setActor("20");
        form.setAction("LOGIN_FAILED");
        form.setEntityType("USER");
        form.setEntityId("20");
        form.setFrom("2026-12-01");
        form.setTo("2026-12-07");
        form.setSecurity("1");

        service.search(ADMIN, form, IP);

        assertThat(searched()[0]).isEqualTo(new AuditFilter(20L, false, "LOGIN_FAILED", "USER", 20L,
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7), 1, 50, true, List.of()));
    }

    @Test
    void aValueThatIsNotValidNeverReachesTheDaoAndItsMessageIsOnTheView() {
        daoReturns(0);
        AuditSearchForm form = form("9999", "999");
        form.setAction("x' OR '1'='1");
        form.setFrom("2019-01-01");

        AuditSearchView view = service.search(ADMIN, form, IP);

        Object[] searched = searched();
        AuditFilter filter = (AuditFilter) searched[0];
        // The defaults instead: any action, the last 30 days, page 1, 50 rows.
        assertThat(filter.action()).isNull();
        assertThat(filter.from()).isEqualTo(TODAY.minusDays(29));
        assertThat(searched[1]).isEqualTo(51);
        assertThat(searched[2]).isEqualTo(0);
        assertThat(view.filter().errors()).containsExactly(AuditFilter.ACTION_INVALID, AuditFilter.DATES_INVALID,
                AuditFilter.PAGE_INVALID, AuditFilter.SIZE_INVALID);
    }

    @Test
    void aMissingFormIsASearchWithoutFilters() {
        daoReturns(0);

        AuditSearchView view = service.search(ADMIN, null, IP);

        assertThat(view.filter()).isEqualTo(AuditFilter.parse(new AuditSearchForm(), TODAY));
    }

    @Test
    void theChoicesOfTheFiltersAreReadWithTheirLimits() {
        daoReturns(0);
        List<ActorOption> actors = List.of(new ActorOption(2, "Farid Rahman", "TECHNICIAN"));
        when(dao.actors(500)).thenReturn(actors);
        when(dao.actions(200)).thenReturn(List.of("LOGIN_FAILED", "LOGIN_SUCCESS"));

        AuditSearchView view = service.search(ADMIN, new AuditSearchForm(), IP);

        assertThat(view.actors()).isEqualTo(actors);
        assertThat(view.actions()).containsExactly("LOGIN_FAILED", "LOGIN_SUCCESS");
        assertThat(view.entityTypes()).containsExactly("TICKET", "USER", "INCIDENT", "KB_ARTICLE", "LOCATION",
                "NOTIFICATION", "ESCALATION");
        verify(dao).actors(500);
        verify(dao).actions(200);
    }

    @Test
    void theViewKnowsWhetherTheChosenActorAndActionAreAmongTheChoices() {
        daoReturns(0);
        when(dao.actors(500)).thenReturn(List.of(new ActorOption(2, "Farid Rahman", "TECHNICIAN")));
        when(dao.actions(200)).thenReturn(List.of("LOGIN_FAILED"));
        AuditSearchForm listed = new AuditSearchForm();
        listed.setActor("2");
        listed.setAction("LOGIN_FAILED");
        AuditSearchForm unlisted = new AuditSearchForm();
        unlisted.setActor("99");
        unlisted.setAction("NEVER_WRITTEN");

        assertThat(service.search(ADMIN, listed, IP).listsActor()).isTrue();
        assertThat(service.search(ADMIN, listed, IP).listsAction()).isTrue();
        assertThat(service.search(ADMIN, unlisted, IP).listsActor()).isFalse();
        assertThat(service.search(ADMIN, unlisted, IP).listsAction()).isFalse();
        assertThat(service.search(ADMIN, new AuditSearchForm(), IP).listsActor()).isFalse();
        assertThat(service.search(ADMIN, new AuditSearchForm(), IP).listsAction()).isFalse();
    }

    // ---- searching: who may, and what is recorded ----

    @Test
    void aSuccessfulSearchWritesNothingToTheAuditLog() {
        daoReturns(26);

        service.search(ADMIN, form("2", "25"), IP);

        // A view of the log is not an entry of the log.
        verifyNoInteractions(audit);
    }

    @Test
    void aTechnicianIsRefusedAndTheAttemptIsRecorded() {
        assertThatThrownBy(() -> service.search(TECH, new AuditSearchForm(), IP))
                .isInstanceOf(ForbiddenException.class);

        verify(audit).log(TECH.id(), "ACCESS_DENIED", null, null, "audit search", IP);
        verifyNoMoreInteractions(audit);
        // Nothing of the log was read.
        verifyNoInteractions(dao);
    }

    @Test
    void aUserIsRefusedAndTheAttemptIsRecorded() {
        assertThatThrownBy(() -> service.search(USER, new AuditSearchForm(), IP))
                .isInstanceOf(ForbiddenException.class);

        verify(audit).log(USER.id(), "ACCESS_DENIED", null, null, "audit search", IP);
        verifyNoMoreInteractions(audit);
        verifyNoInteractions(dao);
    }

    @Test
    void theRecordedDetailIsAFixedCodeAndNeverAFilterValue() {
        AuditSearchForm form = new AuditSearchForm();
        form.setAction("<script>alert(1)</script>");
        form.setActor("1 OR 1=1");

        assertThatThrownBy(() -> service.search(TECH, form, IP)).isInstanceOf(ForbiddenException.class);

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit).log(eq(TECH.id()), eq("ACCESS_DENIED"), any(), any(), detail.capture(), eq(IP));
        assertThat(detail.getValue()).isEqualTo(AuditQueryServiceImpl.DENIED_SEARCH).isEqualTo("audit search");
    }

    @Test
    void nobodyLoggedInIsRefusedWithoutAnAuditRow() {
        assertThatThrownBy(() -> service.search(null, new AuditSearchForm(), IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.ticketHistory(null, 7, IP)).isInstanceOf(ForbiddenException.class);

        // There is no actor to record.
        verifyNoInteractions(audit, dao);
    }

    // ---- the history of one ticket ----

    private static TicketHeader ticket() {
        return new TicketHeader(7, "Someone is stuck in the Block A escalator", "OPEN", "CRITICAL", AT);
    }

    @Test
    void theHistoryOfATicketIsItsHeaderAndFourListsEachWithItsLimit() {
        List<AuditRow> auditRows = List.of(row(1), row(2));
        List<DecisionRow> decisions = List.of(new DecisionRow(AT, "CRITICAL", 95, "Life safety", "RULES", null,
                true, false));
        List<EscalationRow> escalations = List.of(new EscalationRow(1, "LIFE_SAFETY", 1, "IN_APP", "Farid Rahman",
                AT, null, null));
        List<AiActionRow> actions = List.of(new AiActionRow(1, "ASSIGN", "PENDING", "WEB", AT, AT.plusMinutes(10),
                null, null, null));
        when(dao.ticket(7)).thenReturn(Optional.of(ticket()));
        when(dao.forTicket(7, 500)).thenReturn(auditRows);
        when(dao.decisions(7, 200)).thenReturn(decisions);
        when(dao.escalations(7, 200)).thenReturn(escalations);
        when(dao.aiActions(7, 200)).thenReturn(actions);

        TicketHistoryView view = service.ticketHistory(ADMIN, 7, IP);

        assertThat(view).isEqualTo(new TicketHistoryView(ticket(), auditRows, decisions, escalations, actions));
        verify(dao).ticket(7);
        verify(dao).forTicket(7, 500);
        verify(dao).decisions(7, 200);
        verify(dao).escalations(7, 200);
        verify(dao).aiActions(7, 200);
        verifyNoMoreInteractions(dao);
        // Reading a history is not recorded either.
        verifyNoInteractions(audit);
    }

    @Test
    void aTicketWithoutAnyHistoryHasFourEmptyLists() {
        when(dao.ticket(2)).thenReturn(Optional.of(new TicketHeader(2, "Please install MATLAB", "OPEN", "PENDING",
                AT)));

        TicketHistoryView view = service.ticketHistory(ADMIN, 2, IP);

        assertThat(view.audit()).isEmpty();
        assertThat(view.decisions()).isEmpty();
        assertThat(view.escalations()).isEmpty();
        assertThat(view.aiActions()).isEmpty();
    }

    @Test
    void anUnknownTicketIsNotFoundAndNothingElseIsRead() {
        when(dao.ticket(999)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.ticketHistory(ADMIN, 999, IP)).isInstanceOf(NotFoundException.class);

        verify(dao).ticket(999);
        verifyNoMoreInteractions(dao);
        verifyNoInteractions(audit);
    }

    @Test
    void aTechnicianAndAUserAreRefusedBeforeTheTicketIsRead() {
        for (SessionUser who : List.of(TECH, USER)) {
            assertThatThrownBy(() -> service.ticketHistory(who, 7, IP)).isInstanceOf(ForbiddenException.class);

            // The same answer for a ticket that exists and one that does not: nothing was looked up.
            verify(audit).log(who.id(), "ACCESS_DENIED", null, null, "audit ticket", IP);
        }
        verifyNoMoreInteractions(audit);
        verify(dao, never()).ticket(anyLong());
        verifyNoInteractions(dao);
    }

    // ---- the class ----

    @Test
    void noMethodOpensATransactionSoARecordedRefusalIsNeverRolledBack() {
        assertThat(AuditQueryServiceImpl.class.isAnnotationPresent(Transactional.class)).isFalse();
        for (Method method : AuditQueryServiceImpl.class.getDeclaredMethods()) {
            assertThat(method.isAnnotationPresent(Transactional.class)).as(method.getName()).isFalse();
        }
    }

    @Test
    void theServiceOnlyReads() {
        // The DAO it is given has no method that could write.
        for (Method method : AuditQueryDao.class.getDeclaredMethods()) {
            assertThat(method.getName()).as("a read method").doesNotStartWith("insert").doesNotStartWith("update")
                    .doesNotStartWith("delete").doesNotStartWith("save").doesNotStartWith("set");
            assertThat(method.getReturnType()).as(method.getName()).isNotEqualTo(void.class)
                    .isNotEqualTo(int.class);
        }
        assertThat(AuditQueryDao.class.getDeclaredMethods()).hasSize(8);
    }
}
