/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.database.connector;

import com.zaxxer.hikari.HikariDataSource;
import xyz.kyngs.librelogin.api.database.connector.SQLiteDatabaseConnector;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;
import xyz.kyngs.librelogin.common.config.ConfigurateHelper;
import xyz.kyngs.librelogin.common.config.key.ConfigurationKey;

/** SQLite database connector backed by a {@link HikariDataSource} connection pool. */
public class AuthenticSQLiteDatabaseConnector extends AuthenticDatabaseConnector
        implements SQLiteDatabaseConnector {

    /**
     * Constructs a new SQLite connector configured with the database file path relative to the
     * plugin's data folder.
     *
     * @param plugin the plugin instance
     * @param prefix the configuration key prefix
     */
    public AuthenticSQLiteDatabaseConnector(AuthenticLibreLogin<?, ?> plugin, String prefix) {
        super(plugin, prefix);

        hikariConfig.setPoolName("LibreLogin Next SQLite Pool");
        hikariConfig.setDriverClassName("org.sqlite.JDBC");
        // SQLite has a single writer: one pooled connection. Suited to small servers; use
        // MySQL/MariaDB or PostgreSQL for large ones.
        hikariConfig.setMaximumPoolSize(1);
        hikariConfig.setMaxLifetime(60000);
        // One local connection needs no keepalive; HikariCP's 2 minute default would exceed the
        // 60 s lifetime and be disabled with a warning.
        hikariConfig.setKeepaliveTime(0);
        hikariConfig.setConnectionTimeout(5000);

        hikariConfig.addDataSourceProperty("busy_timeout", "5000");
        hikariConfig.addDataSourceProperty("journal_mode", "WAL");
        hikariConfig.addDataSourceProperty("synchronous", "NORMAL");

        hikariConfig.setJdbcUrl(
                "jdbc:sqlite:"
                        + plugin.getDataFolder().getAbsolutePath()
                        + "/"
                        + get(Configuration.PATH));
    }

    /** Configuration keys specific to SQLite database connections. */
    public static final class Configuration {

        public static final ConfigurationKey<String> PATH =
                new ConfigurationKey<>(
                        "path",
                        "user-data.db",
                        "Path to SQLite database file. Relative to plugin datafolder.",
                        ConfigurateHelper::getString);

        private Configuration() {}
    }
}
