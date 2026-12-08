package com.rootcause.fixdesk.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Every rule of the audit filters, each with a value that passes and values that
 * do not. A value that is not valid is never an exception: it gives one fixed
 * message and the default of that filter.
 */
class AuditFilterTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final LocalDate DEFAULT_FROM = LocalDate.of(2026, 11, 9);

    private static AuditSearchForm form() {
        return new AuditSearchForm();
    }

    private static AuditFilter parse(AuditSearchForm form) {
        return AuditFilter.parse(form, TODAY);
    }

    /** Everything is at its default except what the test looks at. */
    private static void datesAreTheDefault(AuditFilter filter) {
        assertThat(filter.from()).isEqualTo(DEFAULT_FROM);
        assertThat(filter.to()).isEqualTo(TODAY);
    }

    // ---- no filter at all ----

    @Test
    void withoutAnyValueTheLast30DaysAreShownOnPage1With50Rows() {
        AuditFilter filter = parse(form());

        assertThat(filter).isEqualTo(new AuditFilter(null, false, null, null, null, DEFAULT_FROM, TODAY, 1, 50,
                false, List.of()));
        // Today and the 29 days before it: 30 days.
        assertThat(filter.from().datesUntil(filter.to().plusDays(1)).count()).isEqualTo(30);
        assertThat(filter.errors()).isEmpty();
    }

    @Test
    void aMissingFormIsReadAsNoFilterAtAll() {
        assertThat(AuditFilter.parse(null, TODAY)).isEqualTo(parse(form()));
    }

    @Test
    void emptyAndBlankValuesAreNoFilterAndNoError() {
        AuditSearchForm form = form();
        form.setActor("");
        form.setAction("  ");
        form.setEntityType("");
        form.setEntityId(" ");
        form.setFrom("");
        form.setTo("\t");
        form.setPage("");
        form.setSize(" ");
        form.setSecurity("");

        assertThat(parse(form)).isEqualTo(parse(form()));
    }

    @Test
    void theRangeStartsAtMidnightOfTheFirstDayAndEndsBeforeMidnightAfterTheLast() {
        AuditSearchForm form = form();
        form.setFrom("2026-12-01");
        form.setTo("2026-12-07");

        AuditFilter filter = parse(form);

        assertThat(filter.start()).isEqualTo(LocalDateTime.of(2026, 12, 1, 0, 0));
        // Exclusive: a row of 7 December 23:59:59 is inside, one of 8 December 00:00:00 is not.
        assertThat(filter.endExclusive()).isEqualTo(LocalDateTime.of(2026, 12, 8, 0, 0));
    }

    // ---- actor ----

    @ParameterizedTest
    @CsvSource({"1, 1", "7, 7", "200, 200", "999999999999999999, 999999999999999999"})
    void anActorIdOfUpTo18DigitsIsUsed(String typed, long expected) {
        AuditSearchForm form = form();
        form.setActor(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.actorId()).isEqualTo(expected);
        assertThat(filter.systemOnly()).isFalse();
        assertThat(filter.errors()).isEmpty();
        assertThat(filter.actorParam()).isEqualTo(typed);
    }

    @Test
    void theWordSystemMeansRowsWithoutAnActor() {
        AuditSearchForm form = form();
        form.setActor("system");

        AuditFilter filter = parse(form);

        assertThat(filter.systemOnly()).isTrue();
        assertThat(filter.actorId()).isNull();
        assertThat(filter.errors()).isEmpty();
        assertThat(filter.actorParam()).isEqualTo("system");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "07", "abc", "1.5", "1 OR 1=1", "1;DROP TABLE users", "System", "SYSTEM",
            "1234567890123456789", "9223372036854775808", " 7", "7 ", "١٢"})
    void anActorThatIsNotAPositiveNumberGivesAMessageAndAnyActor(String typed) {
        AuditSearchForm form = form();
        form.setActor(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.actorId()).isNull();
        assertThat(filter.systemOnly()).isFalse();
        assertThat(filter.errors()).containsExactly(AuditFilter.ACTOR_INVALID);
        assertThat(filter.actorParam()).isEmpty();
    }

    // ---- action ----

    @ParameterizedTest
    @ValueSource(strings = {"A", "LOGOUT", "LOGIN_FAILED", "TICKET_ACCESS_DENIED", "ESCALATION_NO_STAFF_ON_DUTY"})
    void anActionNameInCapitalsAndUnderscoresIsUsedAsItIs(String typed) {
        AuditSearchForm form = form();
        form.setAction(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.action()).isEqualTo(typed);
        assertThat(filter.errors()).isEmpty();
        assertThat(filter.actionParam()).isEqualTo(typed);
    }

    @Test
    void anActionNameMayBe60CharactersLongAndNoLonger() {
        AuditSearchForm sixty = form();
        sixty.setAction("A".repeat(60));
        AuditSearchForm sixtyOne = form();
        sixtyOne.setAction("A".repeat(61));

        assertThat(parse(sixty).action()).hasSize(60);
        assertThat(parse(sixty).errors()).isEmpty();
        assertThat(parse(sixtyOne).action()).isNull();
        assertThat(parse(sixtyOne).errors()).containsExactly(AuditFilter.ACTION_INVALID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"login_failed", "Login_Failed", "LOGIN FAILED", "_LOGIN", "LOGIN1", "LOGIN-FAILED",
            "LOGIN%", "X' OR '1'='1", "LOGOUT;", "LOGOUT\n", "<script>"})
    void anActionThatIsNotSuchANameGivesAMessageAndAnyAction(String typed) {
        AuditSearchForm form = form();
        form.setAction(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.action()).isNull();
        assertThat(filter.errors()).containsExactly(AuditFilter.ACTION_INVALID);
        assertThat(filter.actionParam()).isEmpty();
    }

    // ---- entity type ----

    @ParameterizedTest
    @ValueSource(strings = {"TICKET", "USER", "INCIDENT", "KB_ARTICLE", "LOCATION", "NOTIFICATION", "ESCALATION"})
    void eachOfTheSevenEntityTypesIsUsed(String typed) {
        AuditSearchForm form = form();
        form.setEntityType(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.entityType()).isEqualTo(typed);
        assertThat(filter.errors()).isEmpty();
        assertThat(AuditFilter.ENTITY_TYPES).hasSize(7).contains(typed);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ticket", "Ticket", "TICKETS", "COMMENT", "AI_ACTION", "TICKET ", "TICKET' --", "*"})
    void anEntityTypeThatIsNotOnTheListGivesAMessageAndAnyType(String typed) {
        AuditSearchForm form = form();
        form.setEntityType(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.entityType()).isNull();
        assertThat(filter.errors()).containsExactly(AuditFilter.ENTITY_TYPE_INVALID);
        assertThat(filter.entityTypeParam()).isEmpty();
    }

    // ---- entity id ----

    @ParameterizedTest
    @CsvSource({"1, 1", "104, 104", "999999999999999999, 999999999999999999"})
    void anEntityIdOfUpTo18DigitsIsUsed(String typed, long expected) {
        AuditSearchForm form = form();
        form.setEntityId(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.entityId()).isEqualTo(expected);
        assertThat(filter.errors()).isEmpty();
        assertThat(filter.entityIdParam()).isEqualTo(typed);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "007", "1.5", "1e3", "abc", "7 OR 1=1", "1234567890123456789", "system"})
    void anEntityIdThatIsNotAPositiveNumberGivesAMessageAndAnyId(String typed) {
        AuditSearchForm form = form();
        form.setEntityId(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.entityId()).isNull();
        assertThat(filter.errors()).containsExactly(AuditFilter.ENTITY_ID_INVALID);
        assertThat(filter.entityIdParam()).isEmpty();
    }

    // ---- dates ----

    @Test
    void twoValidDatesAreUsed() {
        AuditSearchForm form = form();
        form.setFrom("2026-10-01");
        form.setTo("2026-10-31");

        AuditFilter filter = parse(form);

        assertThat(filter.from()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(filter.to()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(filter.errors()).isEmpty();
        assertThat(filter.fromParam()).isEqualTo("2026-10-01");
        assertThat(filter.toParam()).isEqualTo("2026-10-31");
    }

    @Test
    void oneDayIsARange() {
        AuditSearchForm form = form();
        form.setFrom("2026-12-08");
        form.setTo("2026-12-08");

        AuditFilter filter = parse(form);

        assertThat(filter.from()).isEqualTo(TODAY);
        assertThat(filter.to()).isEqualTo(TODAY);
        assertThat(filter.errors()).isEmpty();
    }

    @Test
    void aDateThatIsLeftOutTakesItsDefault() {
        AuditSearchForm onlyFrom = form();
        onlyFrom.setFrom("2026-12-01");
        AuditSearchForm onlyTo = form();
        onlyTo.setTo("2026-12-01");

        // The end is today.
        assertThat(parse(onlyFrom).from()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(parse(onlyFrom).to()).isEqualTo(TODAY);
        assertThat(parse(onlyFrom).errors()).isEmpty();
        // The start is 29 days before today.
        assertThat(parse(onlyTo).from()).isEqualTo(DEFAULT_FROM);
        assertThat(parse(onlyTo).to()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(parse(onlyTo).errors()).isEmpty();
    }

    @Test
    void whiteSpaceAroundADateIsRemovedByTheFilterItself() {
        // The web binder trims first, but the record does not rely on it: the same rule as the report range.
        AuditSearchForm form = form();
        form.setFrom("  2026-12-01\t");
        form.setTo("\n2026-12-07 ");

        AuditFilter filter = parse(form);

        assertThat(filter.errors()).isEmpty();
        assertThat(filter.from()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(filter.to()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(filter.fromParam()).isEqualTo("2026-12-01");
        assertThat(filter.toParam()).isEqualTo("2026-12-07");
        // The same answer as for the dates without the white space.
        AuditSearchForm plain = form();
        plain.setFrom("2026-12-01");
        plain.setTo("2026-12-07");
        assertThat(filter).isEqualTo(parse(plain));

        // White space inside a date is still no date, and a long run of spaces is not what makes it too long.
        AuditSearchForm inside = form();
        inside.setFrom("2026-12 -01");
        assertThat(parse(inside).errors()).containsExactly(AuditFilter.DATES_INVALID);
        AuditSearchForm padded = form();
        padded.setFrom(" ".repeat(40) + "2026-12-01");
        assertThat(parse(padded).errors()).isEmpty();
        assertThat(parse(padded).from()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-13-01", "2026-02-30", "2026-12-8", "2026-1-01", "08/12/2026", "20261208",
            "2026-12-08T00:00", " 2026-12-08", "+2026-12-08", "yesterday", "2026-12-08' OR '1'='1"})
    void aStartDateThatIsNotARealIsoDateGivesAMessageAndTheDefaultRange(String typed) {
        AuditSearchForm form = form();
        form.setFrom(typed);
        form.setTo("2026-12-01");

        AuditFilter filter = parse(form);

        // Both dates go back to the default, also the one that was valid.
        datesAreTheDefault(filter);
        assertThat(filter.errors()).containsExactly(AuditFilter.DATES_INVALID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-13-01", "2026-11-31", "2026-12-8", "tomorrow", "2026-12-08-01"})
    void anEndDateThatIsNotARealIsoDateGivesAMessageAndTheDefaultRange(String typed) {
        AuditSearchForm form = form();
        form.setFrom("2026-12-01");
        form.setTo(typed);

        AuditFilter filter = parse(form);

        datesAreTheDefault(filter);
        assertThat(filter.errors()).containsExactly(AuditFilter.DATES_INVALID);
    }

    @Test
    void theFirstDayOf2020IsTheEarliestStartAndTheDayBeforeIsRefused() {
        LocalDate midYear = LocalDate.of(2020, 6, 30);
        AuditSearchForm earliest = form();
        earliest.setFrom("2020-01-01");
        earliest.setTo("2020-06-30");
        AuditSearchForm before = form();
        before.setFrom("2019-12-31");
        before.setTo("2020-06-30");

        AuditFilter allowed = AuditFilter.parse(earliest, midYear);
        AuditFilter refused = AuditFilter.parse(before, midYear);

        assertThat(allowed.from()).isEqualTo(LocalDate.of(2020, 1, 1));
        assertThat(allowed.errors()).isEmpty();
        assertThat(refused.from()).isEqualTo(midYear.minusDays(29));
        assertThat(refused.to()).isEqualTo(midYear);
        assertThat(refused.errors()).containsExactly(AuditFilter.DATES_INVALID);
    }

    @Test
    void todayIsTheLatestEndAndTomorrowIsRefused() {
        AuditSearchForm today = form();
        today.setTo("2026-12-08");
        AuditSearchForm tomorrow = form();
        tomorrow.setTo("2026-12-09");

        assertThat(parse(today).to()).isEqualTo(TODAY);
        assertThat(parse(today).errors()).isEmpty();
        datesAreTheDefault(parse(tomorrow));
        assertThat(parse(tomorrow).errors()).containsExactly(AuditFilter.DATES_INVALID);
    }

    @Test
    void aStartInTheFutureIsRefused() {
        AuditSearchForm form = form();
        form.setFrom("2026-12-09");

        // The end defaults to today, so the start is after the end.
        datesAreTheDefault(parse(form));
        assertThat(parse(form).errors()).containsExactly(AuditFilter.DATES_INVALID);
    }

    @Test
    void aStartAfterTheEndIsRefused() {
        AuditSearchForm form = form();
        form.setFrom("2026-12-08");
        form.setTo("2026-12-07");

        AuditFilter filter = parse(form);

        datesAreTheDefault(filter);
        assertThat(filter.errors()).containsExactly(AuditFilter.DATES_INVALID);
    }

    @Test
    void anEndBeforeTheDefaultStartIsRefusedWhenNoStartIsGiven() {
        AuditSearchForm form = form();
        form.setTo("2026-10-01");

        // The start that was left out is 9 November, which is after 1 October.
        datesAreTheDefault(parse(form));
        assertThat(parse(form).errors()).containsExactly(AuditFilter.DATES_INVALID);
    }

    @Test
    void aSpanOf366DaysIsAllowedAndOneOf367IsRefused() {
        AuditSearchForm allowed = form();
        allowed.setFrom("2025-12-08");
        allowed.setTo("2026-12-08");
        AuditSearchForm tooLong = form();
        tooLong.setFrom("2025-12-07");
        tooLong.setTo("2026-12-08");

        AuditFilter widest = parse(allowed);

        // Both days count: 8 December 2025 to 8 December 2026 is 366 days.
        assertThat(widest.from().datesUntil(widest.to().plusDays(1)).count()).isEqualTo(366);
        assertThat(widest.from()).isEqualTo(LocalDate.of(2025, 12, 8));
        assertThat(widest.errors()).isEmpty();
        datesAreTheDefault(parse(tooLong));
        assertThat(parse(tooLong).errors()).containsExactly(AuditFilter.DATES_INVALID);
    }

    @Test
    void twoBrokenDatesGiveOneMessage() {
        AuditSearchForm form = form();
        form.setFrom("x");
        form.setTo("y");

        assertThat(parse(form).errors()).containsExactly(AuditFilter.DATES_INVALID);
    }

    // ---- page ----

    @ParameterizedTest
    @CsvSource({"1, 1", "2, 2", "37, 37", "500, 500"})
    void aPageFrom1To500IsUsed(String typed, int expected) {
        AuditSearchForm form = form();
        form.setPage(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.page()).isEqualTo(expected);
        assertThat(filter.errors()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "501", "1000", "-1", "01", "1.0", "abc", "2147483648", "99999999999999999999",
            "1 ", "2;"})
    void aPageOutsideThatGivesAMessageAndPage1(String typed) {
        AuditSearchForm form = form();
        form.setPage(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.page()).isEqualTo(1);
        assertThat(filter.errors()).containsExactly(AuditFilter.PAGE_INVALID);
    }

    // ---- size ----

    @ParameterizedTest
    @CsvSource({"25, 25", "50, 50", "100, 100"})
    void aSizeOf25Or50Or100IsUsed(String typed, int expected) {
        AuditSearchForm form = form();
        form.setSize(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.size()).isEqualTo(expected);
        assertThat(filter.errors()).isEmpty();
        assertThat(AuditFilter.SIZES).containsExactly(25, 50, 100);
    }

    @ParameterizedTest
    @ValueSource(strings = {"999", "0", "1", "26", "101", "10000", "-25", "025", "50.0", "all", "25 OR 1=1"})
    void anyOtherSizeGivesAMessageAnd50(String typed) {
        AuditSearchForm form = form();
        form.setSize(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.size()).isEqualTo(50);
        assertThat(filter.errors()).containsExactly(AuditFilter.SIZE_INVALID);
    }

    // ---- security events ----

    @Test
    void theValue1TurnsTheSecurityFilterOn() {
        AuditSearchForm form = form();
        form.setSecurity("1");

        AuditFilter filter = parse(form);

        assertThat(filter.securityOnly()).isTrue();
        assertThat(filter.errors()).isEmpty();
        assertThat(filter.securityParam()).isEqualTo("1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "true", "on", "yes", "01", "1 ", "11"})
    void anyOtherValueLeavesItOffWithoutAMessage(String typed) {
        AuditSearchForm form = form();
        form.setSecurity(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.securityOnly()).isFalse();
        assertThat(filter.errors()).isEmpty();
        assertThat(filter.securityParam()).isEmpty();
    }

    // ---- all together ----

    @Test
    void everyValidFilterIsUsedTogether() {
        AuditSearchForm form = form();
        form.setActor("2");
        form.setAction("TICKET_ASSIGNED");
        form.setEntityType("TICKET");
        form.setEntityId("7");
        form.setFrom("2026-11-01");
        form.setTo("2026-11-30");
        form.setPage("3");
        form.setSize("25");
        form.setSecurity("1");

        assertThat(parse(form)).isEqualTo(new AuditFilter(2L, false, "TICKET_ASSIGNED", "TICKET", 7L,
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), 3, 25, true, List.of()));
    }

    @Test
    void everyBrokenFilterGivesItsOwnMessageOnceAndNothingBrokenIsKept() {
        AuditSearchForm form = form();
        form.setActor("<script>");
        form.setAction("drop table");
        form.setEntityType("EVERYTHING");
        form.setEntityId("-1");
        form.setFrom("2026-12-08");
        form.setTo("2026-01-01");
        form.setPage("9999");
        form.setSize("999");
        form.setSecurity("maybe");

        AuditFilter filter = parse(form);

        assertThat(filter.errors()).containsExactly(AuditFilter.ACTOR_INVALID, AuditFilter.ACTION_INVALID,
                AuditFilter.ENTITY_TYPE_INVALID, AuditFilter.ENTITY_ID_INVALID, AuditFilter.DATES_INVALID,
                AuditFilter.PAGE_INVALID, AuditFilter.SIZE_INVALID);
        // What is left is exactly the search without any filter.
        assertThat(filter.errors()).doesNotHaveDuplicates();
        assertThat(new AuditFilter(filter.actorId(), filter.systemOnly(), filter.action(), filter.entityType(),
                filter.entityId(), filter.from(), filter.to(), filter.page(), filter.size(), filter.securityOnly(),
                List.of())).isEqualTo(parse(form()));
    }

    @Test
    void aMessageNeverRepeatsWhatWasTyped() {
        String typed = "<img src=x onerror=alert(1)>";
        AuditSearchForm form = form();
        form.setActor(typed);
        form.setAction(typed);
        form.setEntityType(typed);
        form.setEntityId(typed);
        form.setFrom(typed);
        form.setPage(typed);
        form.setSize(typed);

        AuditFilter filter = parse(form);

        assertThat(filter.errors()).hasSize(7).allSatisfy(message -> assertThat(message)
                .doesNotContain("<").doesNotContain("img").doesNotContain("alert"));
        assertThat(filter.toString()).doesNotContain("alert");
    }

    @Test
    void theMessagesCannotBeChangedAfterwards() {
        AuditSearchForm form = form();
        form.setSize("999");
        AuditFilter filter = parse(form);

        assertThatThrownBy(() -> filter.errors().add("another")).isInstanceOf(UnsupportedOperationException.class);
    }
}
