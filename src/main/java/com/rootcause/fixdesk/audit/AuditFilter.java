package com.rootcause.fixdesk.audit;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The filters of one audit search after every value was checked. A value that is
 * not valid is never used and never an error page: it adds a fixed message to
 * {@link #errors()} and that filter falls back to its default. Only what is in
 * this record reaches the DAO, where every value is a bound parameter.
 *
 * @param actorId      rows of this user only; null for any actor
 * @param systemOnly   true for rows without an actor (the system, or nobody logged in)
 * @param action       an exact action name; null for any
 * @param entityType   one of {@link #ENTITY_TYPES}; null for any
 * @param entityId     the id of the affected record; null for any
 * @param from         the first day shown
 * @param to           the last day shown
 * @param page         1 to {@link #MAX_PAGE}
 * @param size         rows on a page: one of {@link #SIZES}
 * @param securityOnly true for the fixed list of security events only
 * @param errors       one fixed message per value that was not valid; never text a person typed
 */
public record AuditFilter(Long actorId, boolean systemOnly, String action, String entityType, Long entityId,
                          LocalDate from, LocalDate to, int page, int size, boolean securityOnly,
                          List<String> errors) {

    /** The value of the actor filter that means "rows without an actor". */
    public static final String SYSTEM_ACTOR = "system";

    /** The entity types the application writes to the audit log. */
    public static final List<String> ENTITY_TYPES = List.of("TICKET", "USER", "INCIDENT", "KB_ARTICLE", "LOCATION",
            "NOTIFICATION", "ESCALATION");

    /** The page sizes the page offers. */
    public static final List<Integer> SIZES = List.of(25, 50, 100);

    static final int DEFAULT_SIZE = 50;
    static final int MAX_PAGE = 500;
    /** The default range is the last 30 days: today and the 29 days before it. */
    static final int DEFAULT_DAYS_BACK = 29;
    static final int MAX_SPAN_DAYS = 366;
    static final LocalDate EARLIEST = LocalDate.of(2020, 1, 1);
    /** The length of a date written as yyyy-MM-dd. */
    private static final int DATE_LENGTH = 10;

    static final String ACTOR_INVALID = "The actor filter was not valid and was left out.";
    static final String ACTION_INVALID = "The action filter was not valid and was left out.";
    static final String ENTITY_TYPE_INVALID = "The entity type filter was not valid and was left out.";
    static final String ENTITY_ID_INVALID = "The entity id filter was not valid and was left out.";
    static final String DATES_INVALID =
            "The dates were not valid, so the last 30 days are shown. Choose dates from 2020 up to today, at most 366 days apart.";
    static final String PAGE_INVALID = "The page number was not valid, so page 1 is shown.";
    static final String SIZE_INVALID = "The page size must be 25, 50 or 100, so 50 is used.";

    /** A positive whole number of at most 18 digits: it always fits a BIGINT. */
    private static final Pattern ID = Pattern.compile("^[1-9][0-9]{0,17}$");
    /** An action name as the application writes it; audit_log.action holds at most 60 characters. */
    private static final Pattern ACTION = Pattern.compile("^[A-Z][A-Z_]{0,59}$");
    private static final Pattern PAGE = Pattern.compile("^[1-9][0-9]{0,2}$");

    public AuditFilter {
        errors = List.copyOf(errors);
    }

    /**
     * @param form  the filters as they arrived; null is read as "no filter at all"
     * @param today the day the search is made
     */
    public static AuditFilter parse(AuditSearchForm form, LocalDate today) {
        AuditSearchForm f = form == null ? new AuditSearchForm() : form;
        List<String> errors = new ArrayList<>();

        Long actorId = null;
        boolean systemOnly = false;
        if (given(f.getActor())) {
            if (SYSTEM_ACTOR.equals(f.getActor())) {
                systemOnly = true;
            } else if (ID.matcher(f.getActor()).matches()) {
                actorId = Long.valueOf(f.getActor());
            } else {
                errors.add(ACTOR_INVALID);
            }
        }

        String action = null;
        if (given(f.getAction())) {
            if (ACTION.matcher(f.getAction()).matches()) {
                action = f.getAction();
            } else {
                errors.add(ACTION_INVALID);
            }
        }

        String entityType = null;
        if (given(f.getEntityType())) {
            if (ENTITY_TYPES.contains(f.getEntityType())) {
                entityType = f.getEntityType();
            } else {
                errors.add(ENTITY_TYPE_INVALID);
            }
        }

        Long entityId = null;
        if (given(f.getEntityId())) {
            if (ID.matcher(f.getEntityId()).matches()) {
                entityId = Long.valueOf(f.getEntityId());
            } else {
                errors.add(ENTITY_ID_INVALID);
            }
        }

        // Both dates are checked together: one that is not valid resets both to the default.
        LocalDate defaultTo = today;
        LocalDate defaultFrom = today.minusDays(DEFAULT_DAYS_BACK);
        LocalDate from = defaultFrom;
        LocalDate to = defaultTo;
        try {
            if (given(f.getFrom())) {
                from = date(f.getFrom());
            }
            if (given(f.getTo())) {
                to = date(f.getTo());
            }
            if (from.isBefore(EARLIEST) || to.isAfter(today) || from.isAfter(to)
                    || ChronoUnit.DAYS.between(from, to) + 1 > MAX_SPAN_DAYS) {
                throw new IllegalArgumentException("dates out of range");
            }
        } catch (DateTimeParseException | IllegalArgumentException e) {
            errors.add(DATES_INVALID);
            from = defaultFrom;
            to = defaultTo;
        }

        int page = 1;
        if (given(f.getPage())) {
            if (PAGE.matcher(f.getPage()).matches() && Integer.parseInt(f.getPage()) <= MAX_PAGE) {
                page = Integer.parseInt(f.getPage());
            } else {
                errors.add(PAGE_INVALID);
            }
        }

        int size = DEFAULT_SIZE;
        if (given(f.getSize())) {
            Integer chosen = SIZES.stream().filter(s -> s.toString().equals(f.getSize())).findFirst().orElse(null);
            if (chosen != null) {
                size = chosen;
            } else {
                errors.add(SIZE_INVALID);
            }
        }

        boolean securityOnly = "1".equals(f.getSecurity());

        return new AuditFilter(actorId, systemOnly, action, entityType, entityId, from, to, page, size, securityOnly,
                errors);
    }

    private static boolean given(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * Strict yyyy-MM-dd: no other length, no day that does not exist. White space around
     * the date is removed here, as the report range does, so the record does not depend on
     * the web binder having trimmed the value first.
     */
    private static LocalDate date(String text) {
        String value = text.strip();
        if (value.length() > DATE_LENGTH) {
            throw new IllegalArgumentException("date too long");
        }
        return LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE);
    }

    /** The first moment of the range. */
    public LocalDateTime start() {
        return from.atStartOfDay();
    }

    /** The first moment after the range: the start of the day after {@link #to()}. */
    public LocalDateTime endExclusive() {
        return to.plusDays(1).atStartOfDay();
    }

    // ---- the checked values as the page writes them back into its form and its paging links ----

    /** "system", the user id, or an empty text for any actor. */
    public String actorParam() {
        if (systemOnly) {
            return SYSTEM_ACTOR;
        }
        return actorId == null ? "" : actorId.toString();
    }

    public String actionParam() {
        return action == null ? "" : action;
    }

    public String entityTypeParam() {
        return entityType == null ? "" : entityType;
    }

    public String entityIdParam() {
        return entityId == null ? "" : entityId.toString();
    }

    /** yyyy-MM-dd. */
    public String fromParam() {
        return from.toString();
    }

    /** yyyy-MM-dd. */
    public String toParam() {
        return to.toString();
    }

    /** "1" when only security events are shown, otherwise an empty text. */
    public String securityParam() {
        return securityOnly ? "1" : "";
    }
}
