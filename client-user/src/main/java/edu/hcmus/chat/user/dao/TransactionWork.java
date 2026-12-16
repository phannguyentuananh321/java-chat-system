package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * A unit of work running inside a single JDBC transaction.
 */
@FunctionalInterface
public interface TransactionWork<T> {

    T run(Connection connection) throws SQLException;
}
