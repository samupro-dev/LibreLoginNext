/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.database.connector;

import com.zaxxer.hikari.HikariDataSource;
import xyz.kyngs.librelogin.api.database.connector.MySQLDatabaseConnector;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;
import xyz.kyngs.librelogin.common.config.ConfigurateHelper;
import xyz.kyngs.librelogin.common.config.key.ConfigurationKey;

/** MySQL/MariaDB database connector backed by a {@link HikariDataSource} connection pool. */
public class AuthenticMySQLDatabaseConnector extends AuthenticDatabaseConnector
        implements MySQLDatabaseConnector {

    /**
     * Default value of the removed jdbc-url key, still found in configs written by older versions.
     */
    public static final String LEGACY_DEFAULT_JDBC_URL = "jdbc:mariadb://%host%:%port%/%database%";

    /**
     * Constructs a new MySQL connector with pool configurations loaded from the plugin
     * configuration.
     *
     * @param plugin the plugin instance
     * @param prefix the configuration key prefix
     */
    public AuthenticMySQLDatabaseConnector(AuthenticLibreLogin<?, ?> plugin, String prefix) {
        super(plugin, prefix);

        hikariConfig.setPoolName("LibreLogin Next MySQL Pool");
        hikariConfig.setDriverClassName("xyz.kyngs.librelogin.lib.mariadb.jdbc.Driver");
        hikariConfig.addDataSourceProperty("cachePrepStmts", "true");
        hikariConfig.addDataSourceProperty("prepStmtCacheSize", "250");
        hikariConfig.addDataSourceProperty("useServerPrepStmts", "true");
        // MariaDB Connector/J 4 defaults to sslMode=verify-full; keep the configured mode explicit.
        var sslMode = get(Configuration.SSL_MODE);
        hikariConfig.addDataSourceProperty(
                "sslMode", sslMode == null || sslMode.isBlank() ? "disable" : sslMode);
        hikariConfig.setUsername(get(Configuration.USER));
        hikariConfig.setPassword(get(Configuration.PASSWORD));
        var url =
                "jdbc:mariadb://"
                        + get(Configuration.HOST)
                        + ":"
                        + get(Configuration.PORT)
                        + "/"
                        + get(Configuration.NAME);
        // jdbc-url was replaced by host/port/database plus "properties"; a customized one from an
        // older config still works for now.
        var legacyUrl = plugin.getConfiguration().getHelper().getString(prefix + "jdbc-url");
        if (legacyUrl != null
                && !legacyUrl.isBlank()
                && !legacyUrl.equals(LEGACY_DEFAULT_JDBC_URL)) {
            plugin.getLogger()
                    .warn(
                            prefix
                                    + "jdbc-url is deprecated and will be removed: move its"
                                    + " parameters to "
                                    + prefix
                                    + "properties and remove it.");
            url =
                    legacyUrl
                            .replace("%host%", get(Configuration.HOST))
                            .replace("%port%", String.valueOf(get(Configuration.PORT)))
                            .replace("%database%", get(Configuration.NAME));
        }
        hikariConfig.setJdbcUrl(url);
        get(Configuration.PROPERTIES).forEach(hikariConfig::addDataSourceProperty);
        hikariConfig.setMaximumPoolSize(get(Configuration.POOL_SIZE));
        hikariConfig.setMaxLifetime(get(Configuration.MAX_LIFE_TIME));
        hikariConfig.setKeepaliveTime(keepaliveFor(get(Configuration.MAX_LIFE_TIME)));
        hikariConfig.setConnectionTimeout(get(Configuration.CONNECTION_TIMEOUT));
        hikariConfig.setLeakDetectionThreshold(get(Configuration.LEAK_DETECTION_THRESHOLD));
    }

    /** Configuration keys specific to MySQL database connections. */
    public static final class Configuration {

        public static final ConfigurationKey<String> HOST =
                new ConfigurationKey<>(
                        "host",
                        "localhost",
                        "The host of the database.",
                        ConfigurateHelper::getString);

        public static final ConfigurationKey<String> NAME =
                new ConfigurationKey<>(
                        "database",
                        "librelogin",
                        "The name of the database.",
                        ConfigurateHelper::getString);

        public static final ConfigurationKey<String> PASSWORD =
                new ConfigurationKey<>(
                        "password",
                        "",
                        "The password of the database.",
                        ConfigurateHelper::getString);

        public static final ConfigurationKey<Integer> PORT =
                new ConfigurationKey<>(
                        "port", 3306, "The port of the database.", ConfigurateHelper::getInt);

        public static final ConfigurationKey<String> USER =
                new ConfigurationKey<>(
                        "user", "root", "The user of the database.", ConfigurateHelper::getString);

        public static final ConfigurationKey<Integer> MAX_LIFE_TIME =
                new ConfigurationKey<>(
                        "max-life-time",
                        600000,
                        "The maximum lifetime of a database connection in milliseconds. Don't touch"
                                + " this if you don't know what you're doing.",
                        ConfigurateHelper::getInt);

        public static final ConfigurationKey<java.util.Map<String, String>> PROPERTIES =
                new ConfigurationKey<>(
                        "properties",
                        java.util.Map.of(),
                        "Extra connection properties passed to the MariaDB/MySQL driver, as"
                            + " strings. They are applied last and can override the defaults"
                            + " above.\n"
                            + "Example (use only the ones you need; timeouts are in milliseconds,"
                            + " serverSslCert is used with sslmode verify-ca or verify-full):\n"
                            + "properties {\n"
                            + "    allowPublicKeyRetrieval = \"true\"\n"
                            + "    connectTimeout = \"10000\"\n"
                            + "    socketTimeout = \"60000\"\n"
                            + "    tcpKeepAlive = \"true\"\n"
                            + "    useCompression = \"true\"\n"
                            + "    sessionVariables = \"wait_timeout=28800\"\n"
                            + "    serverSslCert = \"/path/to/server-ca.pem\"\n"
                            + "}",
                        ConfigurateHelper::getStringMap);

        public static final ConfigurationKey<String> SSL_MODE =
                new ConfigurationKey<>(
                        "sslmode",
                        "disable",
                        "The SSL mode of the MySQL/MariaDB connection (disable, trust, verify-ca,"
                                + " verify-full or allow).",
                        ConfigurateHelper::getString);

        public static final ConfigurationKey<Integer> POOL_SIZE =
                new ConfigurationKey<>(
                        "pool-size",
                        10,
                        "The maximum pool size of database connections.",
                        ConfigurateHelper::getInt);

        public static final ConfigurationKey<Integer> CONNECTION_TIMEOUT =
                new ConfigurationKey<>(
                        "connection-timeout",
                        30000,
                        "The connection timeout of the database in milliseconds.",
                        ConfigurateHelper::getInt);

        public static final ConfigurationKey<Integer> LEAK_DETECTION_THRESHOLD =
                new ConfigurationKey<>(
                        "leak-detection-threshold",
                        10000,
                        "The leak detection threshold of database connections in milliseconds.",
                        ConfigurateHelper::getInt);

        private Configuration() {}
    }
}
