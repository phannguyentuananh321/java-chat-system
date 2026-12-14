package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Connection source for {@link JdbcTransactionManager}.
 *
 * <p>Extracted so unit tests can supply a fake connection and control
 * the rollback-failure scenario.</p>
 */
@FunctionalInterface
public interface ConnectionFactory {

    Connection open() throws SQLException;
}
