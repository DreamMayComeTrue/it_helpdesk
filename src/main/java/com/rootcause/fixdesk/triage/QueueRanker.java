package com.rootcause.fixdesk.triage;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Component;

/**
 * Orders the queue and works out what each row shows: the aging points, the
 * effective score, the waiting-time colour and the waiting time in words.
 * The order is fixed here in code; nothing from a request ever chooses it.
 */
@Component
public class QueueRanker {

    private static final Comparator<QueueRow> ARRIVAL = Comparator
            .comparing((QueueRow row) -> row.ticket().createdAt())
            .thenComparingLong(QueueRow::id);

    /** Most urgent first, then the highest effective score, then the oldest. */
    private static final Comparator<QueueRow> RANKED = Comparator
            .comparingInt((QueueRow row) -> UrgencyLevel.of(row.ticket().urgencyLevel()).rank()).reversed()
            .thenComparing(Comparator.comparingInt(QueueRow::effectiveScore).reversed())
            .thenComparing(ARRIVAL);

    private final TriageProperties properties;
    private final Clock clock;

    public QueueRanker(TriageProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** The moment the queue is shown. */
    public LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    /** False when so few tickets wait that they are simply shown in arrival order. */
    public boolean isRanked(int waitingTickets) {
        return waitingTickets >= properties.minQueue();
    }

    /** The points a ticket has earned by waiting: a whole number, capped, never negative. */
    public int agingPoints(LocalDateTime createdAt, LocalDateTime now) {
        long minutes = minutesWaited(createdAt, now);
        double points = Math.floor(minutes / 60.0 * properties.aging().pointsPerHour());
        return (int) Math.max(0, Math.min(properties.aging().maxPoints(), points));
    }

    /**
     * Green below the amber limit of the priority, amber below its red limit, red from
     * there on. A ticket that is still being assessed uses the limits of MEDIUM.
     */
    public WaitingColour colour(String priority, LocalDateTime createdAt, LocalDateTime now) {
        Duration waited = Duration.ofMinutes(minutesWaited(createdAt, now));
        TriageProperties.Waiting limits = properties.waiting();
        Priority known = Priority.parseOrNull(priority);
        Duration amber;
        Duration red;
        switch (known == null ? Priority.MEDIUM : known) {
            case CRITICAL -> {
                amber = limits.criticalAmber();
                red = limits.criticalRed();
            }
            case HIGH -> {
                amber = limits.highAmber();
                red = limits.highRed();
            }
            case LOW -> {
                amber = limits.lowAmber();
                red = limits.lowRed();
            }
            default -> {
                amber = limits.mediumAmber();
                red = limits.mediumRed();
            }
        }
        if (waited.compareTo(amber) < 0) {
            return WaitingColour.GREEN;
        }
        return waited.compareTo(red) < 0 ? WaitingColour.AMBER : WaitingColour.RED;
    }

    /**
     * The rows in the order the page shows them. With fewer rows than
     * {@code triage.min-queue} that is arrival order; see {@link #isRanked}.
     * The start button is left off: the service decides it for the viewer.
     */
    public List<QueueRow> rank(List<QueueRowData> rows, LocalDateTime now) {
        Comparator<QueueRow> order = isRanked(rows.size()) ? RANKED : ARRIVAL;
        return rows.stream().map(row -> toRow(row, now)).sorted(order).toList();
    }

    private QueueRow toRow(QueueRowData row, LocalDateTime now) {
        int aging = agingPoints(row.createdAt(), now);
        int stored = row.priorityScore() == null ? 0 : row.priorityScore();
        boolean unverified = UrgencyLevel.of(row.urgencyLevel()) == UrgencyLevel.LIFE_SAFETY
                && !Boolean.TRUE.equals(row.dangerNow());
        return new QueueRow(row, stored + aging, aging, colour(row.priority(), row.createdAt(), now),
                waitingText(row.createdAt(), now), unverified, false);
    }

    /** "under 1 min", "45 min", "2 h 15 min", "3 h", "2 d 3 h", "3 d". */
    public String waitingText(LocalDateTime createdAt, LocalDateTime now) {
        long minutes = minutesWaited(createdAt, now);
        if (minutes < 1) {
            return "under 1 min";
        }
        if (minutes < 60) {
            return minutes + " min";
        }
        long hours = minutes / 60;
        if (hours < 24) {
            long rest = minutes % 60;
            return rest == 0 ? hours + " h" : hours + " h " + rest + " min";
        }
        long days = hours / 24;
        long rest = hours % 24;
        return rest == 0 ? days + " d" : days + " d " + rest + " h";
    }

    /** Whole minutes since the ticket was reported; 0 when the clocks disagree and it lies in the future. */
    private static long minutesWaited(LocalDateTime createdAt, LocalDateTime now) {
        return Math.max(0, Duration.between(createdAt, now).toMinutes());
    }
}
