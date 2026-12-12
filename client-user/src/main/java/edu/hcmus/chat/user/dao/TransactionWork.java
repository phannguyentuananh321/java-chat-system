package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Một khối việc chạy bên trong cùng một JDBC transaction.
 */
@FunctionalInterface
public interface TransactionWork<T> {

    T run(Connection connection) throws SQLException;
}
