package edu.hcmus.chat.user.dao;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dedicated {@link JdbcTransactionManager} test using a fake Connection to control
 * the rollback-failure scenario.
 */
class JdbcTransactionManagerTest {

    @Test
    void commitSuccessRestoresAutoCommitAndClosesConnection() {
        FakeConnection fake = new FakeConnection();

        String result = new JdbcTransactionManager(fake::connection).inTransaction(connection -> "ok");

        assertEquals("ok", result);
        assertEquals(1, fake.commitCalls);
        assertEquals(1, fake.autoCommitFalseCalls);
        assertEquals(1, fake.autoCommitTrueCalls);
        assertTrue(fake.closed);
    }

    @Test
    void workFailureWithSuccessfulRollbackRestoresAutoCommit() {
        FakeConnection fake = new FakeConnection();

        assertThrows(DataAccessException.class, () ->
                new JdbcTransactionManager(fake::connection).inTransaction(connection -> {
                    throw new SQLException("boom");
                }));

        assertEquals(1, fake.rollbackCalls);
        assertEquals(1, fake.autoCommitTrueCalls);
        assertTrue(fake.closed);
    }

    @Test
    void rollbackFailureDoesNotReEnableAutoCommitAndDiscardsConnection() {
        FakeConnection fake = new FakeConnection();
        fake.failRollback = true;

        assertThrows(DataAccessException.class, () ->
                new JdbcTransactionManager(fake::connection).inTransaction(connection -> {
                    throw new SQLException("boom");
                }));

        assertEquals(1, fake.rollbackCalls);
        assertEquals(0, fake.autoCommitTrueCalls,
                "không được setAutoCommit(true) khi rollback thất bại");
        assertTrue(fake.aborted, "connection phải bị abort");
        assertTrue(fake.closed, "connection phải bị đóng");
    }

    @Test
    void commitFailureWithSuccessfulRollbackRestoresAutoCommit() {
        FakeConnection fake = new FakeConnection();
        fake.failCommit = true;

        assertThrows(DataAccessException.class, () ->
                new JdbcTransactionManager(fake::connection).inTransaction(connection -> "ok"));

        assertEquals(1, fake.commitCalls);
        assertEquals(1, fake.rollbackCalls);
        assertEquals(1, fake.autoCommitTrueCalls);
        assertTrue(fake.closed);
    }

    @Test
    void commitAndRollbackFailureDoesNotReEnableAutoCommit() {
        FakeConnection fake = new FakeConnection();
        fake.failCommit = true;
        fake.failRollback = true;

        assertThrows(DataAccessException.class, () ->
                new JdbcTransactionManager(fake::connection).inTransaction(connection -> "ok"));

        assertEquals(0, fake.autoCommitTrueCalls,
                "không được setAutoCommit(true) khi rollback thất bại");
        assertTrue(fake.aborted);
        assertTrue(fake.closed);
    }

    /**
     * Fake connection via dynamic proxy: only the methods the transaction
     * manager actually calls are implemented.
     */
    private static final class FakeConnection {
        final Connection connection;
        int autoCommitFalseCalls;
        int autoCommitTrueCalls;
        int commitCalls;
        int rollbackCalls;
        boolean closed;
        boolean aborted;
        boolean failCommit;
        boolean failRollback;

        FakeConnection() {
            this.connection = (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "getAutoCommit":
                                return true;
                            case "setAutoCommit":
                                if (Boolean.TRUE.equals(args[0])) {
                                    autoCommitTrueCalls++;
                                } else {
                                    autoCommitFalseCalls++;
                                }
                                return null;
                            case "commit":
                                commitCalls++;
                                if (failCommit) {
                                    throw new SQLException("commit failed");
                                }
                                return null;
                            case "rollback":
                                rollbackCalls++;
                                if (failRollback) {
                                    throw new SQLException("rollback failed");
                                }
                                return null;
                            case "abort":
                                aborted = true;
                                return null;
                            case "close":
                                closed = true;
                                return null;
                            case "isClosed":
                                return closed;
                            case "toString":
                                return "FakeConnection";
                            case "hashCode":
                                return System.identityHashCode(proxy);
                            case "equals":
                                return proxy == args[0];
                            default:
                                return defaultValue(method.getReturnType());
                        }
                    });
        }

        Connection connection() {
            return connection;
        }

        private static Object defaultValue(Class<?> type) {
            if (!type.isPrimitive()) {
                return null;
            }
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class) {
                return 0;
            }
            if (type == long.class) {
                return 0L;
            }
            if (type == short.class) {
                return (short) 0;
            }
            if (type == byte.class) {
                return (byte) 0;
            }
            if (type == char.class) {
                return (char) 0;
            }
            if (type == float.class) {
                return 0f;
            }
            if (type == double.class) {
                return 0d;
            }
            return null;
        }
    }
}
