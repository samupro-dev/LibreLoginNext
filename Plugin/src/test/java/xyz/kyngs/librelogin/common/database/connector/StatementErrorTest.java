package xyz.kyngs.librelogin.common.database.connector;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/** A broken statement on a working SQLite connection must not count as a connection failure. */
class StatementErrorTest {

    @Test
    void sqliteConstraintAndSyntaxErrorsAreStatementErrors() throws SQLException {
        try (var connection = DriverManager.getConnection("jdbc:sqlite::memory:");
                var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE t(id INTEGER PRIMARY KEY)");
            statement.execute("INSERT INTO t VALUES (1)");
            var duplicate =
                    assertThrows(
                            SQLException.class,
                            () -> statement.execute("INSERT INTO t VALUES (1)"));
            assertTrue(AuthenticDatabaseConnector.isStatementError(duplicate));
            var syntax =
                    assertThrows(SQLException.class, () -> statement.execute("SELEC 1 FROM t"));
            assertTrue(AuthenticDatabaseConnector.isStatementError(syntax));
        }
    }

    @Test
    void refusedValuesAreStatementErrors() {
        // PostgreSQL 22021: a NUL byte typed by a player.
        assertTrue(
                AuthenticDatabaseConnector.isStatementError(
                        new SQLException("invalid byte sequence", "22021")));
    }

    @Test
    void otherFailuresAreNotStatementErrors() {
        assertFalse(
                AuthenticDatabaseConnector.isStatementError(new SQLException("closed", "08003")));
        assertFalse(AuthenticDatabaseConnector.isStatementError(new SQLException("busy", null, 5)));
        assertFalse(AuthenticDatabaseConnector.isStatementError(new IllegalStateException()));
    }
}
