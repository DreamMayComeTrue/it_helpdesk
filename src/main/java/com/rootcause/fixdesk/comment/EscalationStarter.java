package com.rootcause.fixdesk.comment;

/**
 * Writes the first step of an alert: the escalations rows, the notifications
 * and the audit row, in one transaction of its own. Kept apart from
 * EscalationService so that each attempt really runs in a new transaction: a
 * call from inside the same class would not open one, and an attempt that lost
 * a deadlock can only be repeated after its transaction has been rolled back.
 */
public interface EscalationStarter {

    /**
     * One attempt. Locks the ticket row, trusts what is stored there and not the caller,
     * and writes nothing when the alert is not due or exists already. An exception leaves
     * this method, and then nothing of the attempt is kept.
     *
     * @param level LIFE_SAFETY or ACCESS_CRITICAL, already checked by the caller
     */
    void startFirstStep(long ticketId, String level, boolean verified);

    /**
     * Records, in a transaction of its own, that the alert could not be started. The audit
     * detail holds the level and the class name of the failure, never its message.
     */
    void recordFailure(long ticketId, String level, RuntimeException failure);
}
