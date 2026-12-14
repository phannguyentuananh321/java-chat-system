package edu.hcmus.chat.user.dao;

/**
 * Runs a unit of work inside a transaction.
 *
 * <p>Extracted as an interface so unit tests can substitute a fake
 * (snapshot/rollback over an in-memory store).</p>
 */
public interface TransactionManager {

    /**
     * Runs {@code work} with a connection in transaction mode.
     * Commits on success, rolls back on exception.
     */
    <T> T inTransaction(TransactionWork<T> work);
}
