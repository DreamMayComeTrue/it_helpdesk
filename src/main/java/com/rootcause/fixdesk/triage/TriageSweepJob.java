package com.rootcause.fixdesk.triage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Picks up the tickets that still wait for an assessment: the ones seeded with
 * the database, the ones reported while the application was down, and any whose
 * assessment failed. It is also the retry: a ticket that fails again simply
 * stays PENDING until the next run.
 *
 * <p>The two timers are placeholders with their defaults here, because
 * {@code @Scheduled} cannot read the TriageProperties record. They are listed in
 * application.properties.example under the same names.
 */
@Component
public class TriageSweepJob {

    private static final Logger log = LoggerFactory.getLogger(TriageSweepJob.class);

    private final TriageService triageService;

    public TriageSweepJob(TriageService triageService) {
        this.triageService = triageService;
    }

    @Scheduled(fixedDelayString = "${triage.sweep.delay-ms:60000}",
            initialDelayString = "${triage.sweep.initial-delay-ms:20000}")
    public void sweep() {
        try {
            int assessed = triageService.assessPending();
            if (assessed > 0) {
                log.info("Sweep assessed {} waiting ticket(s)", assessed);
            }
        } catch (RuntimeException e) {
            // Nothing may leave the scheduler thread; the next run tries again.
            log.error("The assessment sweep failed ({})", e.getClass().getSimpleName());
        }
    }
}
