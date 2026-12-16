package edu.hcmus.chat.user.service;

/**
 * Emails a random temporary password to the user's registered address.
 *
 * <p>Normally {@code SmtpEmailSender} sends a real email in
 * production; in development without SMTP configured, {@link OutboxEmailSender}
 * writes the temporary password to a local outbox for testing without a mail server.</p>
 */
public interface EmailSender {

    /**
     * @throws Exception when delivery fails. The matching reset request
     *         must be invalidated so the old password keeps working.
     */
    void sendTemporaryPassword(String email, String temporaryPassword) throws Exception;
}
