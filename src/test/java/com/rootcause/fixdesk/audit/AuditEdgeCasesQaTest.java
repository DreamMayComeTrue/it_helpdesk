package com.rootcause.fixdesk.audit;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

/** Independent edge cases for AuditFilter and AuditQueryServiceImpl. */
class AuditEdgeCasesQaTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");

    private static AuditFilter parse(AuditSearchForm form) {
        return AuditFilter.parse(form, TODAY);
    }

    private static AuditSearchForm dates(String from, String to) {
        AuditSearchForm f = new AuditSearchForm();
        f.setFrom(from);
        f.setTo(to);
        return f;
    }

    private static void assertDefaultDates(AuditFilter f) {
        assertThat(f.errors()).containsExactly(AuditFilter.DATES_INVALID);
        assertThat(f.from()).isEqualTo(TODAY.minusDays(29));
        assertThat(f.to()).isEqualTo(TODAY);
    }

    // ---- dates ----

    @Test
    void todayToTodayIsOneDay() {
        AuditFilter f = parse(dates("2026-12-08", "2026-12-08"));
        assertThat(f.errors()).isEmpty();
        assertThat(f.start()).isEqualTo(LocalDateTime.of(2026, 12, 8, 0, 0));
        assertThat(f.endExclusive()).isEqualTo(LocalDateTime.of(2026, 12, 9, 0, 0));
    }

    @Test
    void boundaryDates() {
        assertDefaultDates(parse(dates(null, "2026-12-09")));
        assertDefaultDates(parse(dates("2026-12-09", null)));
        assertThat(AuditFilter.parse(dates("2020-01-01", "2020-12-31"), LocalDate.of(2021, 1, 1)).errors()).isEmpty();
        assertThat(AuditFilter.parse(dates("2019-12-31", "2020-12-30"), LocalDate.of(2021, 1, 1)).errors())
                .containsExactly(AuditFilter.DATES_INVALID);
        assertThat(parse(dates(TODAY.minusDays(365).toString(), TODAY.toString())).errors()).isEmpty();
        assertDefaultDates(parse(dates(TODAY.minusDays(366).toString(), TODAY.toString())));
        assertThat(parse(dates("2024-02-29", "2024-03-01")).errors()).isEmpty();
        assertDefaultDates(parse(dates("2025-02-29", "2025-03-01")));
    }

    @Test
    void onlyOneDateGiven() {
        AuditFilter onlyFrom = parse(dates("2026-12-01", null));
        assertThat(onlyFrom.errors()).isEmpty();
        assertThat(onlyFrom.to()).isEqualTo(TODAY);
        AuditFilter onlyTo = parse(dates(null, "2026-11-09"));
        assertThat(onlyTo.errors()).isEmpty();
        assertThat(onlyTo.from()).isEqualTo(TODAY.minusDays(29));
        assertDefaultDates(parse(dates(null, "2026-11-08")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-2-3", "20261208", "+2026-12-08", "2026/12/08",
            "2026-12-08T00:00", "２０２６-12-08", "0000-00-00", "2026-12-08'--"})
    void aStartThatIsNotAStrictIsoDateResetsBothDates(String bad) {
        AuditFilter f = parse(dates(bad, "2026-12-08"));
        assertDefaultDates(f);
        assertThat(String.join(" ", f.errors())).doesNotContain(bad.strip());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-08 ", " 2026-12-08"})
    void aSpaceAroundAStrictIsoDateIsRemovedByTheFilterItself(String spaced) {
        // The filter strips a date as the report range does; it was refused here before.
        AuditFilter f = parse(dates(spaced, "2026-12-08"));
        assertThat(f.errors()).isEmpty();
        assertThat(f.from()).isEqualTo(TODAY);
        assertThat(f.to()).isEqualTo(TODAY);
    }

    @Test
    void aVeryLongDateIsRefusedWithoutParsing() {
        assertDefaultDates(parse(dates("1".repeat(100_000), "2".repeat(100_000))));
    }

    // ---- page and size ----

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "501", "1000", "99999999999999999999", "1.0", "+1", "01", "abc", "1e2",
            "١", "5 0"})
    void aPageOutside1To500IsRefusedAndPage1Used(String page) {
        AuditSearchForm form = new AuditSearchForm();
        form.setPage(page);
        AuditFilter f = parse(form);
        assertThat(f.page()).isEqualTo(1);
        assertThat(f.errors()).containsExactly(AuditFilter.PAGE_INVALID);
    }

    @Test
    void pages1And500AreAccepted() {
        for (String p : List.of("1", "500")) {
            AuditSearchForm form = new AuditSearchForm();
            form.setPage(p);
            assertThat(parse(form).page()).isEqualTo(Integer.parseInt(p));
            assertThat(parse(form).errors()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "1", "500", "501", "-50", "050", "50.0", "99999999999999999999", "abc", "24", "101"})
    void aSizeOutside25And50And100IsRefusedAnd50Used(String size) {
        AuditSearchForm form = new AuditSearchForm();
        form.setSize(size);
        AuditFilter f = parse(form);
        assertThat(f.size()).isEqualTo(50);
        assertThat(f.errors()).containsExactly(AuditFilter.SIZE_INVALID);
    }

    // ---- actor, action, entity ----

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "01", "1.5", "SYSTEM", "System", "system ", "1234567890123456789",
            "9223372036854775808", "1 OR 1=1", "١"})
    void anActorThatIsNotSystemOrAPositiveIdIsRefused(String actor) {
        AuditSearchForm form = new AuditSearchForm();
        form.setActor(actor);
        AuditFilter f = parse(form);
        assertThat(f.actorId()).isNull();
        assertThat(f.systemOnly()).isFalse();
        assertThat(f.errors()).containsExactly(AuditFilter.ACTOR_INVALID);
    }

    @Test
    void the18DigitMaximumFitsALong() {
        AuditSearchForm form = new AuditSearchForm();
        form.setActor("999999999999999999");
        form.setEntityId("999999999999999999");
        AuditFilter f = parse(form);
        assertThat(f.actorId()).isEqualTo(999_999_999_999_999_999L);
        assertThat(f.entityId()).isEqualTo(999_999_999_999_999_999L);
        assertThat(f.errors()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"login_success", "LOGIN-SUCCESS", "_LOGIN", "LOGIN SUCCESS", "LOGIN1", "ÉTAT",
            "LOGIN_SUCCESS'--", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"})
    void anActionThatIsNotAnUpperCaseNameIsRefused(String action) {
        AuditSearchForm form = new AuditSearchForm();
        form.setAction(action);
        AuditFilter f = parse(form);
        assertThat(f.action()).isNull();
        assertThat(f.errors()).containsExactly(AuditFilter.ACTION_INVALID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ticket", "Ticket", "TICKETS", "USER ", "AUDIT", "TICKET' OR '1'='1"})
    void anEntityTypeOffTheListIsRefused(String type) {
        AuditSearchForm form = new AuditSearchForm();
        form.setEntityType(type);
        AuditFilter f = parse(form);
        assertThat(f.entityType()).isNull();
        assertThat(f.errors()).containsExactly(AuditFilter.ENTITY_TYPE_INVALID);
    }

    @Test
    void theSecurityFlagIsOnlyTheExactValue1() {
        for (String v : List.of("true", "on", "yes", "01", "1 ", "2")) {
            AuditSearchForm form = new AuditSearchForm();
            form.setSecurity(v);
            assertThat(parse(form).securityOnly()).as(v).isFalse();
            assertThat(parse(form).errors()).isEmpty();
        }
    }

    @Test
    void theParamsWrittenBackAreTheCheckedValuesOnly() {
        AuditSearchForm form = new AuditSearchForm();
        form.setActor("<x>");
        form.setAction("drop");
        form.setEntityType("evil");
        form.setEntityId("-3");
        form.setFrom("x");
        form.setPage("999");
        form.setSize("7");
        form.setSecurity("1");
        AuditFilter f = parse(form);
        assertThat(f.actorParam()).isEmpty();
        assertThat(f.actionParam()).isEmpty();
        assertThat(f.entityTypeParam()).isEmpty();
        assertThat(f.entityIdParam()).isEmpty();
        assertThat(f.fromParam()).isEqualTo("2026-11-09");
        assertThat(f.toParam()).isEqualTo("2026-12-08");
        assertThat(f.page()).isEqualTo(1);
        assertThat(f.size()).isEqualTo(50);
        assertThat(f.securityParam()).isEqualTo("1");
        assertThat(f.errors()).hasSize(7);
    }

    // ---- service ----

    private final AuditQueryDao dao = mock(AuditQueryDao.class);
    private final AuditService audit = mock(AuditService.class);

    private AuditQueryServiceImpl serviceAt(LocalDateTime now) {
        return new AuditQueryServiceImpl(dao, audit, Clock.fixed(now.atZone(ZONE).toInstant(), ZONE));
    }

    @Test
    void theServiceUsesTheClocksDayAroundMidnight() {
        AuditSearchForm form = dates(null, "2026-12-09");
        serviceAt(LocalDateTime.of(2026, 12, 8, 23, 59, 59)).search(ADMIN, form, "ip");
        serviceAt(LocalDateTime.of(2026, 12, 9, 0, 0, 0)).search(ADMIN, form, "ip");
        ArgumentCaptor<AuditFilter> filters = ArgumentCaptor.forClass(AuditFilter.class);
        verify(dao, org.mockito.Mockito.times(2)).search(filters.capture(), anyInt(), anyInt());
        assertThat(filters.getAllValues().get(0).errors()).containsExactly(AuditFilter.DATES_INVALID);
        assertThat(filters.getAllValues().get(0).to()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(filters.getAllValues().get(1).errors()).isEmpty();
        assertThat(filters.getAllValues().get(1).to()).isEqualTo(LocalDate.of(2026, 12, 9));
    }

    @Test
    void aRejectedPageAndSizeReachTheDaoAsPage1And51Rows() {
        AuditSearchForm form = new AuditSearchForm();
        form.setPage("99999999999999999999");
        form.setSize("100000");
        when(dao.search(any(), anyInt(), anyInt())).thenReturn(List.of());
        AuditSearchView view = serviceAt(LocalDateTime.of(2026, 12, 8, 12, 0)).search(ADMIN, form, "ip");
        verify(dao).search(any(), eq(51), eq(0));
        assertThat(view.hasNext()).isFalse();
        assertThat(view.older()).isFalse();
    }

    @Test
    void page500WithSize100SkipsRowsWithoutOverflow() {
        AuditSearchForm form = new AuditSearchForm();
        form.setPage("500");
        form.setSize("100");
        List<AuditRow> rows = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            rows.add(new AuditRow(i, LocalDateTime.of(2026, 12, 8, 1, 0), null, null, null, "LOGOUT", null, null,
                    null, null));
        }
        when(dao.search(any(), anyInt(), anyInt())).thenReturn(rows);
        AuditSearchView view = serviceAt(LocalDateTime.of(2026, 12, 8, 12, 0)).search(ADMIN, form, "ip");
        verify(dao).search(any(), eq(101), eq(49_900));
        assertThat(view.rows()).hasSize(100);
        assertThat(view.hasNext()).isTrue();
        assertThat(view.older()).isFalse();
    }

    @Test
    void aNegativeOrZeroTicketIdIsNotFoundAndATechnicianIsRefusedFirst() {
        when(dao.ticket(anyLong())).thenReturn(Optional.empty());
        AuditQueryServiceImpl service = serviceAt(LocalDateTime.of(2026, 12, 8, 12, 0));
        for (long id : new long[] {0, -1, Long.MAX_VALUE, Long.MIN_VALUE}) {
            assertThatThrownBy(() -> service.ticketHistory(ADMIN, id, "ip")).isInstanceOf(NotFoundException.class);
        }
        assertThatThrownBy(() -> service.ticketHistory(TECH, 7, "ip")).isInstanceOf(ForbiddenException.class);
        verify(dao, never()).ticket(7L);
        verify(audit).log(20L, "ACCESS_DENIED", null, null, "audit ticket", "ip");
        verify(dao, never()).forTicket(anyLong(), anyInt());
    }
}
