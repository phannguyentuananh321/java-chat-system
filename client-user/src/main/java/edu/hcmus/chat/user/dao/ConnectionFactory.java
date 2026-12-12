package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Nguồn mở connection cho {@link JdbcTransactionManager}.
 *
 * <p>Tách ra để unit test có thể cấp một connection giả và kiểm soát được
 * tình huống rollback thất bại.</p>
 */
@FunctionalInterface
public interface ConnectionFactory {

    Connection open() throws SQLException;
}
