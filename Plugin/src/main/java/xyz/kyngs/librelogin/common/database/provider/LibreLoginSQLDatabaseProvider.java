/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.database.provider;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.Nullable;
import xyz.kyngs.librelogin.api.crypto.HashedPassword;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.database.connector.SQLDatabaseConnector;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;
import xyz.kyngs.librelogin.common.crypto.LegacyHashNormalizer;
import xyz.kyngs.librelogin.common.database.AuthenticDatabaseProvider;
import xyz.kyngs.librelogin.common.database.AuthenticUser;

/**
 * Abstract SQL-based implementation of {@link AuthenticDatabaseProvider} managing user data
 * persistence across various SQL engines (MySQL, PostgreSQL, SQLite).
 */
public abstract class LibreLoginSQLDatabaseProvider
        extends AuthenticDatabaseProvider<SQLDatabaseConnector> {

    private final Cache<UUID, User> userByUuidCache;
    // Secondary keys map to the UUID only: evicting an account is then a single invalidation of
    // userByUuidCache, and a stale secondary entry is detected by checking the cached user's
    // fields.
    private final Cache<String, UUID> userByNameCache;
    private final Cache<UUID, UUID> userByPremiumUuidCache;

    /**
     * Constructs a new SQL database provider instance.
     *
     * @param connector the SQL connector to use for query execution
     * @param plugin the plugin instance
     */
    public LibreLoginSQLDatabaseProvider(
            SQLDatabaseConnector connector, AuthenticLibreLogin<?, ?> plugin) {
        super(connector, plugin);
        this.userByUuidCache = newCache();
        this.userByNameCache = newCache();
        this.userByPremiumUuidCache = newCache();
    }

    /**
     * Entries live 5 minutes when Redis broadcasts invalidations to the other instances, and only
     * 30 seconds otherwise: without that channel another proxy or backend on the same database
     * could change the row, and a long-lived stale copy would be written back by updateUser.
     */
    private <K, V> Cache<K, V> newCache() {
        return Caffeine.newBuilder()
                .maximumSize(10_000)
                .expireAfter(
                        new Expiry<K, V>() {
                            private long ttl() {
                                // Only while invalidations are actually received.
                                var redis = plugin.getRedisService();
                                return redis != null && redis.isConnected()
                                        ? TimeUnit.MINUTES.toNanos(5)
                                        : TimeUnit.SECONDS.toNanos(30);
                            }

                            @Override
                            public long expireAfterCreate(K key, V value, long currentTime) {
                                return ttl();
                            }

                            @Override
                            public long expireAfterUpdate(
                                    K key, V value, long currentTime, long currentDuration) {
                                return ttl();
                            }

                            @Override
                            public long expireAfterRead(
                                    K key, V value, long currentTime, long currentDuration) {
                                return currentDuration;
                            }
                        })
                .build();
    }

    /**
     * Returns the cached copy of a freshly read account when there is one, so every caller edits
     * the same object; otherwise caches the new one.
     *
     * @param user the account read from the database
     * @return the shared copy
     */
    private User canonical(User user) {
        // Atomic: two concurrent misses for one account must not leave two live copies.
        var existing = userByUuidCache.asMap().putIfAbsent(user.getUuid(), user);
        if (existing != null) return existing;
        cacheUser(user);
        return user;
    }

    private void cacheUser(User user) {
        if (user == null) return;
        userByUuidCache.put(user.getUuid(), user);
        if (user.getLastNickname() != null) {
            userByNameCache.put(user.getLastNickname().toLowerCase(Locale.ROOT), user.getUuid());
        }
        if (user.getPremiumUUID() != null) {
            userByPremiumUuidCache.put(user.getPremiumUUID(), user.getUuid());
        }
    }

    /**
     * Evicts the given account. Name and premium-UUID entries only point at the UUID, so they stop
     * resolving with it; users are changed in place (rename, premium switch), which is why a hit is
     * only trusted when the cached user still has that name or premium UUID.
     */
    private void evictAllKeysFor(UUID uuid) {
        if (uuid == null) return;
        userByUuidCache.invalidate(uuid);
    }

    private @Nullable User cachedByName(String lowerName) {
        var uuid = userByNameCache.getIfPresent(lowerName);
        var user = uuid == null ? null : userByUuidCache.getIfPresent(uuid);
        return user != null
                        && user.getLastNickname() != null
                        && user.getLastNickname().toLowerCase(Locale.ROOT).equals(lowerName)
                ? user
                : null;
    }

    private @Nullable User cachedByPremiumUuid(UUID premiumUuid) {
        var uuid = userByPremiumUuidCache.getIfPresent(premiumUuid);
        var user = uuid == null ? null : userByUuidCache.getIfPresent(uuid);
        return user != null && premiumUuid.equals(user.getPremiumUUID()) ? user : null;
    }

    /**
     * Invalidates any cached user entries for the given UUID.
     *
     * @param uuid the unique identifier of the user to invalidate
     */
    public void invalidateUserByUuid(UUID uuid) {
        evictAllKeysFor(uuid);
    }

    @Override
    public long countRegisteredByIP(String ip) {
        plugin.reportMainThread();
        return connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "SELECT COUNT(*) FROM librepremium_data WHERE ip=? AND hashed_password"
                                    + " IS NOT NULL")) {
                ps.setString(1, ip);
                try (var rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : 0L;
                }
            }
        });
    }

    @Override
    public @Nullable User getByDiscordId(String discordId) {
        plugin.reportMainThread();
        return connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "SELECT * FROM librepremium_data WHERE discord_id=?")) {
                ps.setString(1, discordId);
                try (var rs = ps.executeQuery()) {
                    var user = getUserFromResult(rs);
                    if (user == null) return null;
                    // Callers edit the shared copy, so a later save cannot undo an unlink.
                    var shared = canonical(user);
                    return discordId.equals(shared.getDiscordId()) ? shared : null;
                }
            }
        });
    }

    @Override
    public long countByEmail(String email, UUID except) {
        plugin.reportMainThread();
        return connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "SELECT COUNT(*) FROM librepremium_data WHERE LOWER(email)=? AND"
                                    + " uuid<>?")) {
                ps.setString(1, email.trim().toLowerCase(java.util.Locale.ROOT));
                ps.setString(2, except.toString());
                try (var rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : 0L;
                }
            }
        });
    }

    @Override
    public Collection<User> getByIP(String ip) {
        plugin.reportMainThread();
        return connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement("SELECT * FROM librepremium_data WHERE ip=?")) {
                ps.setString(1, ip);
                try (var rs = ps.executeQuery()) {
                    var users = new ArrayList<User>();
                    User user;
                    while ((user = getUserFromResult(rs)) != null) {
                        users.add(canonical(user));
                    }
                    return users;
                }
            }
        });
    }

    @Override
    public User getByName(String name) {
        if (name == null) return null;
        var lower = name.toLowerCase(Locale.ROOT);
        var cached = cachedByName(lower);
        if (cached != null) return cached;
        plugin.reportMainThread();
        // Resolved before borrowing a connection: on MySQL the first call runs its own query.
        var sql = nicknameLookupQuery();
        var user =
                connector.runQuery(connection -> {
                    try (var ps = connection.prepareStatement(sql)) {
                        ps.setString(1, name);
                        try (var rs = ps.executeQuery()) {
                            return getUserFromResult(rs);
                        }
                    }
                });
        return user == null ? null : canonical(user);
    }

    @Override
    public Collection<User> getAllUsers() {
        plugin.reportMainThread();
        return connector.runQuery(connection -> {
            try (var ps = connection.prepareStatement("SELECT * FROM librepremium_data");
                    var rs = ps.executeQuery()) {
                var users = new ArrayList<User>();
                User user;
                while ((user = getUserFromResult(rs)) != null) {
                    var cached = userByUuidCache.getIfPresent(user.getUuid());
                    users.add(cached != null ? cached : user);
                }
                return users;
            }
        });
    }

    @Override
    public User getByUUID(UUID uuid) {
        if (uuid == null) return null;
        var cached = userByUuidCache.getIfPresent(uuid);
        if (cached != null) return cached;
        plugin.reportMainThread();
        var user =
                connector.runQuery(connection -> {
                    try (var ps =
                            connection.prepareStatement(
                                    "SELECT * FROM librepremium_data WHERE uuid=?")) {
                        ps.setString(1, uuid.toString());
                        try (var rs = ps.executeQuery()) {
                            return getUserFromResult(rs);
                        }
                    }
                });
        return user == null ? null : canonical(user);
    }

    @Override
    public User getByPremiumUUID(UUID uuid) {
        if (uuid == null) return null;
        var cached = cachedByPremiumUuid(uuid);
        if (cached != null) return cached;
        plugin.reportMainThread();
        var user =
                connector.runQuery(connection -> {
                    try (var ps =
                            connection.prepareStatement(
                                    "SELECT * FROM librepremium_data WHERE premium_uuid=?")) {
                        ps.setString(1, uuid.toString());
                        try (var rs = ps.executeQuery()) {
                            return getUserFromResult(rs);
                        }
                    }
                });
        return user == null ? null : canonical(user);
    }

    @Nullable
    private User getUserFromResult(ResultSet rs) throws SQLException {
        if (rs.next()) {
            var id = UUID.fromString(rs.getString("uuid"));
            var premiumUUID = rs.getString("premium_uuid");
            var hashedPassword = rs.getString("hashed_password");
            var salt = rs.getString("salt");
            var algo = rs.getString("algo");
            var lastNickname = rs.getString("last_nickname");
            var joinDate = rs.getTimestamp("joined");
            var lastSeen = rs.getTimestamp("last_seen");

            var user =
                    new AuthenticUser(
                            id,
                            premiumUUID == null ? null : UUID.fromString(premiumUUID),
                            hashedPassword == null
                                    ? null
                                    : LegacyHashNormalizer.normalize(
                                            new HashedPassword(hashedPassword, salt, algo)),
                            lastNickname,
                            joinDate,
                            lastSeen,
                            rs.getString("secret"),
                            rs.getString("ip"),
                            rs.getTimestamp("last_authentication"),
                            rs.getString("last_server"),
                            rs.getString("email"));
            // New users never have codes, so the INSERT statements leave this column out.
            user.setRecoveryCodes(rs.getString("recovery_codes"));
            user.setDiscordId(rs.getString("discord_id"));
            user.setDiscordFlags(rs.getInt("discord_flags"));
            return user;
        } else {
            return null;
        }
    }

    @Override
    public void insertUser(User user) {
        plugin.reportMainThread();
        connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "INSERT INTO librepremium_data(uuid, premium_uuid,"
                                    + " hashed_password, salt, algo, last_nickname, joined,"
                                    + " last_seen, secret, ip, last_authentication,"
                                    + " last_server, email, recovery_codes, discord_id,"
                                    + " discord_flags) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                                    + " ?, ?, ?, ?, ?)")) {
                insertToStatement(ps, user);
                ps.executeUpdate();
            }
        });
        cacheUser(user);
    }

    @Override
    public void insertUsers(Collection<User> users) {
        if (users == null || users.isEmpty()) {
            logMigrationSummary(0, 0, 0, 0, 0);
            return;
        }
        plugin.reportMainThread();
        var valid = new ArrayList<User>(users.size());
        for (User user : users) {
            var name = user.getLastNickname();
            if (user.getUuid() == null || name == null || name.isBlank() || name.length() > 255) {
                plugin.getLogger()
                        .warn(
                                "Skipping invalid migrated row (uuid={}, name={})",
                                user.getUuid(),
                                name);
                continue;
            }
            valid.add(user);
        }
        var invalid = users.size() - valid.size();
        if (valid.isEmpty()) {
            logMigrationSummary(users.size(), 0, 0, invalid, 0);
            return;
        }
        // Counted on the table: batch update counts are unreliable across drivers.
        long before =
                connector.runQuery(connection -> {
                    return countUsers(connection);
                });
        int failed = 0;
        // Bounded chunks, each on its own connection and transaction: a long import no longer
        // holds one connection past the leak-detection threshold, and a failed chunk only
        // retries its own rows one by one.
        for (int from = 0; from < valid.size(); from += INSERT_CHUNK_SIZE) {
            var chunk = valid.subList(from, Math.min(valid.size(), from + INSERT_CHUNK_SIZE));
            failed +=
                    connector.runQuery(connection -> {
                        return insertChunk(connection, chunk);
                    });
        }
        long imported =
                connector.runQuery(connection -> {
                    return countUsers(connection);
                })
                        - before;
        logMigrationSummary(
                users.size(), imported, valid.size() - imported - failed, invalid, failed);
        // Not cached: INSERT IGNORE may have skipped some of them as duplicates, and a cached
        // import would then overwrite the existing account on its next save.
        userByUuidCache.invalidateAll();
        userByNameCache.invalidateAll();
        userByPremiumUuidCache.invalidateAll();
        if (failed > 0) {
            // The migration must not be marked as done. Repeating it is safe: accounts already
            // imported are ignored.
            throw new IllegalStateException(
                    failed
                            + " accounts were not imported; fix the errors above and run the"
                            + " migration again");
        }
    }

    private static final int INSERT_CHUNK_SIZE = 1000;

    private int insertChunk(java.sql.Connection connection, List<User> chunk) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        try {
            connection.setAutoCommit(false);
            try (var ps =
                    connection.prepareStatement(
                            "INSERT "
                                    + getIgnoreSyntax()
                                    + " INTO librepremium_data(uuid, premium_uuid, hashed_password,"
                                    + " salt, algo, last_nickname, joined, last_seen, secret, ip,"
                                    + " last_authentication, last_server, email, recovery_codes,"
                                    + " discord_id, discord_flags) VALUES (?, ?, ?, ?, ?, ?, ?, ?,"
                                    + " ?, ?, ?, ?, ?, ?, ?, ?)"
                                    + getIgnoreSuffix())) {
                for (User user : chunk) {
                    insertToStatement(ps, user);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            connection.commit();
            return 0;
        } catch (SQLException e) {
            try {
                connection.rollback();
            } catch (SQLException rollbackEx) {
                e.addSuppressed(rollbackEx);
            }
            // One bad row aborted the batch (e.g. on PostgreSQL): insert row by row and report
            // each failure instead of losing every account of the chunk.
            plugin.getLogger()
                    .warn("Batch insert failed ({}); retrying row by row.", e.getMessage());
            connection.setAutoCommit(true);
            return insertOneByOne(connection, chunk);
        } finally {
            try {
                connection.setAutoCommit(autoCommit);
            } catch (SQLException ignored) {
            }
        }
    }

    private long countUsers(java.sql.Connection connection) throws SQLException {
        try (var ps = connection.prepareStatement("SELECT COUNT(*) FROM librepremium_data");
                var rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    private void logMigrationSummary(
            long read, long imported, long duplicates, long invalid, long failed) {
        plugin.getLogger()
                .info(
                        "Migration summary: {} read, {} imported, {} already present (UUID, premium"
                                + " UUID or name; ignored), {} invalid (skipped), {} failed.",
                        read,
                        imported,
                        duplicates,
                        invalid,
                        failed);
    }

    private int insertOneByOne(java.sql.Connection connection, Collection<User> users) {
        int failed = 0;
        for (User user : users) {
            try (var ps =
                    connection.prepareStatement(
                            "INSERT "
                                    + getIgnoreSyntax()
                                    + " INTO librepremium_data(uuid, premium_uuid,"
                                    + " hashed_password, salt, algo, last_nickname, joined,"
                                    + " last_seen, secret, ip, last_authentication,"
                                    + " last_server, email, recovery_codes, discord_id,"
                                    + " discord_flags) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                                    + " ?, ?, ?, ?, ?)"
                                    + getIgnoreSuffix())) {
                insertToStatement(ps, user);
                ps.executeUpdate();
            } catch (SQLException e) {
                failed++;
                plugin.getLogger()
                        .error(
                                "Could not import user {} ({}): {}",
                                user.getLastNickname(),
                                user.getUuid(),
                                e.getMessage());
            }
        }
        if (failed > 0) {
            plugin.getLogger()
                    .error(
                            "{} of {} migrated users could not be imported; see above.",
                            failed,
                            users.size());
        }
        return failed;
    }

    private void insertToStatement(PreparedStatement ps, User user) throws SQLException {
        ps.setString(1, user.getUuid().toString());
        ps.setString(2, user.getPremiumUUID() == null ? null : user.getPremiumUUID().toString());
        ps.setString(3, user.getHashedPassword() == null ? null : user.getHashedPassword().hash());
        ps.setString(4, user.getHashedPassword() == null ? null : user.getHashedPassword().salt());
        ps.setString(5, user.getHashedPassword() == null ? null : user.getHashedPassword().algo());
        ps.setString(6, user.getLastNickname());
        ps.setTimestamp(7, user.getJoinDate());
        ps.setTimestamp(8, user.getLastSeen());
        ps.setString(9, user.getSecret());
        ps.setString(10, user.getIp());
        ps.setTimestamp(11, user.getLastAuthentication());
        ps.setString(12, user.getLastServer());
        ps.setString(13, user.getEmail());
        ps.setString(14, user.getRecoveryCodes());
        ps.setString(15, user.getDiscordId());
        ps.setInt(
                16,
                (user.isDiscordTwoFactorEnabled() ? 1 : 0)
                        | (user.isDiscordLoginAlertsEnabled() ? 2 : 0));
    }

    @Override
    public void updateUser(User user) {
        plugin.reportMainThread();
        try {
            runUpdate(user);
        } catch (RuntimeException e) {
            // The object may already hold the uncommitted change: never keep serving it.
            evictAllKeysFor(user.getUuid());
            throw e;
        }
        evictAllKeysFor(user.getUuid());
        cacheUser(user);
        broadcastInvalidate(user.getUuid());
    }

    /**
     * Saves the last server of many accounts in one batch (shutdown). Only that column is written,
     * so nothing needs to be read first; cached copies are updated in place.
     *
     * @param servers account UUID to server name
     */
    public void saveLastServers(java.util.Map<UUID, String> servers) {
        if (servers.isEmpty()) return;
        connector.runQuery(connection -> {
            // One commit for all of them: the shutdown waits for this.
            return inTransaction(
                    connection,
                    () -> {
                        try (var ps =
                                connection.prepareStatement(
                                        "UPDATE librepremium_data SET last_server=? WHERE"
                                                + " uuid=?")) {
                            for (var entry : servers.entrySet()) {
                                ps.setString(1, entry.getValue());
                                ps.setString(2, entry.getKey().toString());
                                ps.addBatch();
                            }
                            ps.executeBatch();
                        }
                        return null;
                    });
        });
        servers.forEach((uuid, server) -> {
            var cached = userByUuidCache.getIfPresent(uuid);
            if (cached != null) cached.setLastServer(server);
            broadcastInvalidate(uuid);
        });
    }

    /**
     * Saves only the last seen date of an account; the cached copy is updated in place.
     *
     * @param uuid the account UUID
     * @param lastSeen the new date
     */
    public void saveLastSeen(UUID uuid, java.sql.Timestamp lastSeen) {
        connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "UPDATE librepremium_data SET last_seen=? WHERE uuid=?")) {
                ps.setTimestamp(1, lastSeen);
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            }
            return null;
        });
        var cached = userByUuidCache.getIfPresent(uuid);
        if (cached != null) cached.setLastSeen(lastSeen);
        broadcastInvalidate(uuid);
    }

    private void runUpdate(User user) {
        connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "UPDATE librepremium_data SET premium_uuid=?,"
                                    + " hashed_password=?, salt=?, algo=?, last_nickname=?,"
                                    + " joined=?, last_seen=?, secret=?, ip=?,"
                                    + " last_authentication=?, last_server=?, email=?,"
                                    + " recovery_codes=?, discord_id=?, discord_flags=? WHERE"
                                    + " uuid=?")) {
                ps.setString(
                        1, user.getPremiumUUID() == null ? null : user.getPremiumUUID().toString());
                ps.setString(
                        2,
                        user.getHashedPassword() == null ? null : user.getHashedPassword().hash());
                ps.setString(
                        3,
                        user.getHashedPassword() == null ? null : user.getHashedPassword().salt());
                ps.setString(
                        4,
                        user.getHashedPassword() == null ? null : user.getHashedPassword().algo());
                ps.setString(5, user.getLastNickname());
                ps.setTimestamp(6, user.getJoinDate());
                ps.setTimestamp(7, user.getLastSeen());
                ps.setString(8, user.getSecret());
                ps.setString(9, user.getIp());
                ps.setTimestamp(10, user.getLastAuthentication());
                ps.setString(11, user.getLastServer());
                ps.setString(12, user.getEmail());
                ps.setString(13, user.getRecoveryCodes());
                ps.setString(14, user.getDiscordId());
                // Same encoding as insertToStatement, so other User implementations keep theirs.
                ps.setInt(
                        15,
                        (user.isDiscordTwoFactorEnabled() ? 1 : 0)
                                | (user.isDiscordLoginAlertsEnabled() ? 2 : 0));
                ps.setString(16, user.getUuid().toString());
                if (ps.executeUpdate() == 0) {
                    plugin.getLogger()
                            .warn(
                                    "Saving account "
                                            + user.getLastNickname()
                                            + " changed nothing: it was deleted meanwhile.");
                }
            }
            return null;
        });
    }

    @Override
    public void addLoginRecord(UUID uuid, LoginRecord record, int keep) {
        plugin.reportMainThread();
        connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "INSERT INTO librepremium_login_history (uuid, logged_at, ip, reason)"
                                    + " VALUES (?, ?, ?, ?)")) {
                ps.setString(1, uuid.toString());
                ps.setLong(2, record.time());
                ps.setString(3, record.ip());
                ps.setString(4, record.reason());
                ps.executeUpdate();
            }
            // Everything older than the keep-th newest record goes. The derived table lets MySQL
            // and MariaDB read the table being deleted from; with fewer records the sub-query
            // is empty and nothing is deleted.
            try (var ps =
                    connection.prepareStatement(
                            "DELETE FROM librepremium_login_history WHERE uuid=? AND logged_at <"
                                    + " (SELECT logged_at FROM (SELECT logged_at FROM"
                                    + " librepremium_login_history WHERE uuid=? ORDER BY logged_at"
                                    + " DESC LIMIT 1 OFFSET ?) newest)")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, uuid.toString());
                ps.setInt(3, keep - 1);
                ps.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public java.util.List<LoginRecord> getLoginHistory(UUID uuid, int limit) {
        plugin.reportMainThread();
        return connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "SELECT logged_at, ip, reason FROM librepremium_login_history WHERE"
                                    + " uuid=? ORDER BY logged_at DESC")) {
                ps.setString(1, uuid.toString());
                ps.setMaxRows(limit);
                try (var rs = ps.executeQuery()) {
                    var records = new ArrayList<LoginRecord>();
                    while (rs.next()) {
                        records.add(
                                new LoginRecord(rs.getLong(1), rs.getString(2), rs.getString(3)));
                    }
                    return records;
                }
            }
        });
    }

    @Override
    public void saveBedrockPlayer(UUID uuid, String name, String ip, long time) {
        plugin.reportMainThread();
        connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "UPDATE librepremium_bedrock SET name=?, last_seen=?, ip=? WHERE"
                                    + " uuid=?")) {
                ps.setString(1, name);
                ps.setLong(2, time);
                ps.setString(3, ip);
                ps.setString(4, uuid.toString());
                if (ps.executeUpdate() > 0) return null;
            }
            try (var ps =
                    connection.prepareStatement(
                            "INSERT INTO librepremium_bedrock (uuid, name, first_seen, last_seen,"
                                    + " ip) VALUES (?, ?, ?, ?, ?)")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, name);
                ps.setLong(3, time);
                ps.setLong(4, time);
                ps.setString(5, ip);
                ps.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public java.util.List<BedrockPlayer> getBedrockPlayers(String name) {
        return findBedrockPlayers("LOWER(name)=LOWER(?)", name);
    }

    @Override
    public java.util.List<BedrockPlayer> getBedrockPlayersByIP(String ip) {
        return findBedrockPlayers("ip=?", ip);
    }

    private java.util.List<BedrockPlayer> findBedrockPlayers(String where, String value) {
        plugin.reportMainThread();
        return connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "SELECT uuid, name, first_seen, last_seen, ip FROM"
                                    + " librepremium_bedrock WHERE "
                                    + where
                                    + " ORDER BY last_seen DESC")) {
                ps.setString(1, value);
                try (var rs = ps.executeQuery()) {
                    var players = new ArrayList<BedrockPlayer>();
                    while (rs.next()) {
                        players.add(
                                new BedrockPlayer(
                                        UUID.fromString(rs.getString(1)),
                                        rs.getString(2),
                                        rs.getLong(3),
                                        rs.getLong(4),
                                        rs.getString(5)));
                    }
                    return players;
                }
            }
        });
    }

    @Override
    public int deleteBedrockPlayers(String name) {
        return deleteBedrockPlayers("LOWER(name)=LOWER(?)", name);
    }

    private int deleteBedrockPlayers(String where, Object value) {
        plugin.reportMainThread();
        return connector.runQuery(connection -> {
            return inTransaction(
                    connection,
                    () -> {
                        // A linked player can share the UUID of an account, which keeps its
                        // history.
                        try (var ps =
                                connection.prepareStatement(
                                        "DELETE FROM librepremium_login_history WHERE uuid IN"
                                                + " (SELECT uuid FROM librepremium_bedrock WHERE "
                                                + where
                                                + ") AND uuid NOT IN (SELECT uuid FROM"
                                                + " librepremium_data)")) {
                            ps.setObject(1, value);
                            ps.executeUpdate();
                        }
                        try (var ps =
                                connection.prepareStatement(
                                        "DELETE FROM librepremium_bedrock WHERE " + where)) {
                            ps.setObject(1, value);
                            return ps.executeUpdate();
                        }
                    });
        });
    }

    private static void deleteLoginHistory(java.sql.Connection connection, UUID uuid)
            throws SQLException {
        try (var ps =
                connection.prepareStatement(
                        "DELETE FROM librepremium_login_history WHERE uuid=?")) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        }
    }

    @Override
    public void deleteUser(User user) {
        plugin.reportMainThread();
        try {
            connector.runQuery(connection -> {
                return inTransaction(
                        connection,
                        () -> {
                            try (var ps =
                                    connection.prepareStatement(
                                            "DELETE FROM librepremium_data WHERE uuid=?")) {
                                ps.setString(1, user.getUuid().toString());
                                ps.executeUpdate();
                            }
                            deleteLoginHistory(connection, user.getUuid());
                            // Erasing an account also erases its archived copy (GDPR).
                            try (var ps =
                                    connection.prepareStatement(
                                            "DELETE FROM librepremium_data_archive WHERE"
                                                    + " uuid=?")) {
                                ps.setString(1, user.getUuid().toString());
                                ps.executeUpdate();
                            }
                            return null;
                        });
            });
        } finally {
            // Also after a failure: the cached copy may no longer match the database.
            evictAllKeysFor(user.getUuid());
            broadcastInvalidate(user.getUuid());
        }
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run() throws SQLException;
    }

    /** Runs the statements as one transaction, restoring the connection's auto-commit mode. */
    private static <T> T inTransaction(Connection connection, SqlWork<T> work) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        try {
            connection.setAutoCommit(false);
            var result = work.run();
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException e) {
            try {
                connection.rollback();
            } catch (SQLException rollbackEx) {
                e.addSuppressed(rollbackEx);
            }
            throw e;
        } finally {
            try {
                connection.setAutoCommit(autoCommit);
            } catch (SQLException ignored) {
                // The pool resets the connection anyway
            }
        }
    }

    private void broadcastInvalidate(UUID uuid) {
        if (uuid == null) return;
        var redisService = plugin.getRedisService();
        if (redisService != null && redisService.getPubSubHandler() != null) {
            redisService.getPubSubHandler().publishInvalidateUser(uuid);
        }
    }

    /**
     * Drops every cached user. Called when the Redis connection goes up or down: invalidations sent
     * while it was down are lost, so cached copies may be stale.
     */
    public void invalidateAllUsers() {
        userByUuidCache.invalidateAll();
        userByNameCache.invalidateAll();
        userByPremiumUuidCache.invalidateAll();
    }

    @Override
    public int purgeInactiveUsers(int days) {
        if (days <= 0) return 0;
        plugin.reportMainThread();
        var cutoff = java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusDays(days));
        int affected = deleteInBatches("last_seen < ?", cutoff);
        // Archived copies follow the same retention (last_seen is stored like in the main table).
        connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "DELETE FROM librepremium_data_archive WHERE last_seen < ?")) {
                ps.setTimestamp(1, cutoff);
                return ps.executeUpdate();
            }
        });
        deleteBedrockPlayers("last_seen < ?", cutoff.getTime());
        userByUuidCache.invalidateAll();
        userByNameCache.invalidateAll();
        userByPremiumUuidCache.invalidateAll();
        return affected;
    }

    @Override
    public int purgeAbandonedUsers(int days) {
        if (days <= 0) return 0;
        plugin.reportMainThread();
        var cutoff = java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusDays(days));
        int affected =
                deleteInBatches(
                        "hashed_password IS NULL AND premium_uuid IS NULL"
                                + " AND last_authentication IS NULL AND secret IS NULL"
                                + " AND email IS NULL AND joined < ?"
                                // also unseen since the cutoff, so an online player is never hit
                                + " AND (last_seen IS NULL OR last_seen < ?)",
                        cutoff,
                        cutoff);
        if (affected > 0) {
            userByUuidCache.invalidateAll();
            userByNameCache.invalidateAll();
            userByPremiumUuidCache.invalidateAll();
        }
        return affected;
    }

    private static final int DELETE_BATCH = 500;

    /**
     * Deletes matching rows in batches of {@value #DELETE_BATCH}, one short transaction each, with
     * SQL every supported engine accepts (SELECT ... LIMIT, then DELETE ... WHERE uuid IN).
     */
    private int deleteInBatches(String where, Object... parameters) {
        int total = 0;
        var purged = new ArrayList<String>();
        while (true) {
            int deleted =
                    connector.runQuery(connection -> {
                        return inTransaction(
                                connection,
                                () -> {
                                    var uuids = new ArrayList<String>();
                                    try (var ps =
                                            connection.prepareStatement(
                                                    "SELECT uuid FROM librepremium_data WHERE "
                                                            + where
                                                            + " LIMIT "
                                                            + DELETE_BATCH)) {
                                        for (int i = 0; i < parameters.length; i++) {
                                            ps.setObject(i + 1, parameters[i]);
                                        }
                                        try (var rs = ps.executeQuery()) {
                                            while (rs.next()) {
                                                uuids.add(rs.getString(1));
                                            }
                                        }
                                    }
                                    if (uuids.isEmpty()) {
                                        return 0;
                                    }
                                    var marks =
                                            String.join(
                                                    ",",
                                                    java.util.Collections.nCopies(
                                                            uuids.size(), "?"));
                                    // The login history goes with the accounts.
                                    int deletedRows;
                                    // The condition is checked again: an account that logged in
                                    // or
                                    // registered since the SELECT is not deleted.
                                    try (var ps =
                                            connection.prepareStatement(
                                                    "DELETE FROM librepremium_data WHERE uuid"
                                                            + " IN ("
                                                            + marks
                                                            + ") AND ("
                                                            + where
                                                            + ")")) {
                                        int index = 1;
                                        for (var uuid : uuids) {
                                            ps.setString(index++, uuid);
                                        }
                                        for (var parameter : parameters) {
                                            ps.setObject(index++, parameter);
                                        }
                                        deletedRows = ps.executeUpdate();
                                    }
                                    purged.addAll(uuids);
                                    // The login history goes with the accounts that were
                                    // deleted.
                                    try (var ps =
                                            connection.prepareStatement(
                                                    "DELETE FROM librepremium_login_history"
                                                            + " WHERE uuid IN ("
                                                            + marks
                                                            + ") AND NOT EXISTS (SELECT 1 FROM"
                                                            + " librepremium_data WHERE"
                                                            + " librepremium_data.uuid ="
                                                            + " librepremium_login_history.uuid)")) {
                                        for (int i = 0; i < uuids.size(); i++) {
                                            ps.setString(i + 1, uuids.get(i));
                                        }
                                        ps.executeUpdate();
                                    }
                                    return deletedRows;
                                });
                    });
            total += deleted;
            if (deleted < DELETE_BATCH) {
                // Other proxies must not keep (and save back) the deleted accounts.
                for (var uuid : purged) {
                    broadcastInvalidate(UUID.fromString(uuid));
                }
                return total;
            }
        }
    }

    @Override
    public void archiveUser(User user) {
        plugin.reportMainThread();
        connector.runQuery(connection -> {
            return inTransaction(
                    connection,
                    () -> {
                        try (var ps =
                                connection.prepareStatement(
                                        "INSERT INTO librepremium_data_archive (uuid,"
                                                + " premium_uuid, hashed_password, salt, algo,"
                                                + " last_nickname, joined, last_seen, secret, ip,"
                                                + " last_authentication, last_server, email,"
                                                + " recovery_codes, discord_id, discord_flags,"
                                                + " archived_at) SELECT uuid, premium_uuid,"
                                                + " hashed_password, salt, algo, last_nickname,"
                                                + " joined, last_seen, secret, ip,"
                                                + " last_authentication, last_server, email,"
                                                + " recovery_codes, discord_id, discord_flags,"
                                                + " CURRENT_TIMESTAMP FROM librepremium_data WHERE"
                                                + " uuid=?")) {
                            ps.setString(1, user.getUuid().toString());
                            ps.executeUpdate();
                        }
                        try (var ps =
                                connection.prepareStatement(
                                        "DELETE FROM librepremium_data WHERE uuid=?")) {
                            ps.setString(1, user.getUuid().toString());
                            ps.executeUpdate();
                        }
                        deleteLoginHistory(connection, user.getUuid());
                        return null;
                    });
        });
        evictAllKeysFor(user.getUuid());
        broadcastInvalidate(user.getUuid());
    }

    @Override
    public long getCachedUsersCount() {
        return userByUuidCache.estimatedSize();
    }

    @Override
    public void validateSchema() {
        connector.runQuery(connection -> {
            // Fresh tables get uniqueness from the column constraints below; the extra unique
            // indexes are only for tables created by older versions without them.

            try (var ps =
                    connection.prepareStatement(
                            "CREATE TABLE IF NOT EXISTS librepremium_data("
                                    + "uuid VARCHAR(255) NOT NULL PRIMARY KEY,"
                                    + "premium_uuid VARCHAR(255) UNIQUE,"
                                    + "hashed_password VARCHAR(255),"
                                    + "salt VARCHAR(255),"
                                    + "algo VARCHAR(255),"
                                    + "last_nickname VARCHAR(255) NOT NULL UNIQUE,"
                                    + "joined TIMESTAMP NULL DEFAULT NULL,"
                                    + "last_seen TIMESTAMP NULL DEFAULT NULL,"
                                    + "last_server VARCHAR(255)"
                                    + ")")) {
                ps.executeUpdate();
            }

            var columns = getColumnNames(connection);

            ensureSingleUniqueIndex(connection, "premium_uuid");

            if (!columns.contains("secret")) {
                try (var ps =
                        connection.prepareStatement(
                                "ALTER TABLE librepremium_data ADD COLUMN secret VARCHAR(255) NULL"
                                        + " DEFAULT NULL")) {
                    ps.executeUpdate();
                }
            }
            if (!columns.contains("ip")) {
                try (var ps =
                        connection.prepareStatement(
                                "ALTER TABLE librepremium_data ADD COLUMN ip VARCHAR(255) NULL"
                                        + " DEFAULT NULL")) {
                    ps.executeUpdate();
                }
            }
            if (!columns.contains("last_authentication")) {
                try (var ps =
                        connection.prepareStatement(
                                "ALTER TABLE librepremium_data ADD COLUMN last_authentication"
                                        + " TIMESTAMP NULL DEFAULT NULL")) {
                    ps.executeUpdate();
                }
            }
            if (!columns.contains("last_server")) {
                try (var ps =
                        connection.prepareStatement(
                                "ALTER TABLE librepremium_data ADD COLUMN last_server VARCHAR(255)"
                                        + " NULL DEFAULT NULL")) {
                    ps.executeUpdate();
                }
            }
            if (!columns.contains("email")) {
                try (var ps =
                        connection.prepareStatement(
                                "ALTER TABLE librepremium_data ADD COLUMN email VARCHAR(255) NULL"
                                        + " DEFAULT NULL")) {
                    ps.executeUpdate();
                }
            }
            if (!columns.contains("discord_id")) {
                try (var ps =
                        connection.prepareStatement(
                                "ALTER TABLE librepremium_data ADD COLUMN discord_id VARCHAR(32)"
                                        + " NULL DEFAULT NULL")) {
                    ps.executeUpdate();
                }
            }
            if (!columns.contains("discord_flags")) {
                try (var ps =
                        connection.prepareStatement(
                                "ALTER TABLE librepremium_data ADD COLUMN discord_flags INTEGER NOT"
                                        + " NULL DEFAULT 0")) {
                    ps.executeUpdate();
                }
            }
            if (!columns.contains("recovery_codes")) {
                try (var ps =
                        connection.prepareStatement(
                                "ALTER TABLE librepremium_data ADD COLUMN recovery_codes TEXT"
                                        + " NULL")) {
                    ps.executeUpdate();
                }
            }

            ensureSingleUniqueIndex(connection, "last_nickname");

            if (!indexExists(connection, "librepremium_data", "ip_index"))
                try (var ps = connection.prepareStatement(addIndex("ip_index", "ip"))) {
                    ps.executeUpdate();
                } catch (SQLException ignored) {
                    // Index already exists
                }

            if (!indexExists(connection, "librepremium_data", "last_seen_index"))
                try (var ps =
                        connection.prepareStatement(addIndex("last_seen_index", "last_seen"))) {
                    ps.executeUpdate();
                } catch (SQLException ignored) {
                    // Index already exists
                }

            // Explicit columns, not CREATE TABLE ... AS SELECT: MySQL before 8.0.21 rejects that
            // under GTID consistency, and the archive would silently never exist.
            try (var ps =
                    connection.prepareStatement(
                            "CREATE TABLE IF NOT EXISTS librepremium_data_archive("
                                    + "uuid VARCHAR(255) NOT NULL,"
                                    + "premium_uuid VARCHAR(255),"
                                    + "hashed_password VARCHAR(255),"
                                    + "salt VARCHAR(255),"
                                    + "algo VARCHAR(255),"
                                    + "last_nickname VARCHAR(255),"
                                    + "joined TIMESTAMP NULL DEFAULT NULL,"
                                    + "last_seen TIMESTAMP NULL DEFAULT NULL,"
                                    + "last_server VARCHAR(255),"
                                    + "secret VARCHAR(255),"
                                    + "ip VARCHAR(255),"
                                    + "last_authentication TIMESTAMP NULL DEFAULT NULL,"
                                    + "email VARCHAR(255),"
                                    + "recovery_codes TEXT NULL,"
                                    + "discord_id VARCHAR(32) NULL,"
                                    + "discord_flags INTEGER NULL,"
                                    + "archived_at TIMESTAMP NULL DEFAULT NULL)")) {
                ps.executeUpdate();
            }
            var archiveColumns = columnsOf(connection, "librepremium_data_archive");
            if (!archiveColumns.contains("archived_at"))
                try (var ps =
                        connection.prepareStatement(
                                "ALTER TABLE librepremium_data_archive ADD COLUMN archived_at"
                                        + " TIMESTAMP NULL")) {
                    ps.executeUpdate();
                } catch (SQLException ignored) {
                    // Column already exists
                }
            // Archives created by older versions (CREATE TABLE ... AS SELECT copied the columns of
            // that time only).
            for (var column :
                    new String[] {
                        "recovery_codes TEXT NULL",
                        "discord_id VARCHAR(32) NULL",
                        "discord_flags INTEGER NULL"
                    }) {
                if (archiveColumns.contains(column.substring(0, column.indexOf(' ')))) continue;
                try (var ps =
                        connection.prepareStatement(
                                "ALTER TABLE librepremium_data_archive ADD COLUMN " + column)) {
                    ps.executeUpdate();
                } catch (SQLException ignored) {
                    // Column already exists
                }
            }

            // One Discord account per LibreLogin account; also makes Discord lookups indexed.
            // Every supported engine allows several NULLs in a unique index.
            if (!indexExists(connection, "librepremium_data", "discord_id_index"))
                try (var ps =
                        connection.prepareStatement(
                                "CREATE UNIQUE INDEX discord_id_index ON"
                                        + " librepremium_data(discord_id)")) {
                    ps.executeUpdate();
                } catch (SQLException unique) {
                    // Already exists, or duplicate links from before: fall back to a plain index.
                    try (var ps =
                            connection.prepareStatement(
                                    "CREATE INDEX discord_id_index ON"
                                            + " librepremium_data(discord_id)")) {
                        ps.executeUpdate();
                    } catch (SQLException ignored) {
                        // Index already exists
                    }
                }

            // Login history (/librelogin user history); BIGINT epoch millis works on every engine.
            try (var ps =
                    connection.prepareStatement(
                            "CREATE TABLE IF NOT EXISTS librepremium_login_history("
                                    + "uuid VARCHAR(255) NOT NULL,"
                                    + "logged_at BIGINT NOT NULL,"
                                    + "ip VARCHAR(255),"
                                    + "reason VARCHAR(32) NOT NULL)")) {
                ps.executeUpdate();
            }
            if (!indexExists(connection, "librepremium_login_history", "login_history_uuid_index"))
                try (var ps =
                        connection.prepareStatement(
                                "CREATE INDEX login_history_uuid_index ON"
                                        + " librepremium_login_history(uuid, logged_at)")) {
                    ps.executeUpdate();
                } catch (SQLException ignored) {
                    // Index already exists
                }

            // Floodgate players (bedrock.save-players): the name is not unique and never clashes
            // with an account.
            try (var ps =
                    connection.prepareStatement(
                            "CREATE TABLE IF NOT EXISTS librepremium_bedrock("
                                    + "uuid VARCHAR(255) NOT NULL PRIMARY KEY,"
                                    + "name VARCHAR(255) NOT NULL,"
                                    + "first_seen BIGINT NOT NULL,"
                                    + "last_seen BIGINT NOT NULL,"
                                    + "ip VARCHAR(255))")) {
                ps.executeUpdate();
            }

            var emailIndex = addEmailLookupIndex();
            if (emailIndex != null) {
                try (var ps = connection.prepareStatement(emailIndex)) {
                    ps.executeUpdate();
                } catch (SQLException ignored) {
                    // Index already exists or unsupported by this engine version
                }
            }

            var uniqueNames = addUniqueNicknameIndex();
            if (uniqueNames != null) {
                try (var ps = connection.prepareStatement(uniqueNames)) {
                    ps.executeUpdate();
                } catch (SQLException e) {
                    warnDuplicateNames(connection);
                    try (var ps = connection.prepareStatement(addNicknameLookupIndex())) {
                        ps.executeUpdate();
                    } catch (SQLException ignored) {
                        // Unsupported by this engine version
                    }
                }
            }
        });
    }

    /** Names the accounts that keep the unique index from being created. */
    private void warnDuplicateNames(Connection connection) {
        try (var ps =
                        connection.prepareStatement(
                                "SELECT LOWER(last_nickname) FROM librepremium_data GROUP BY"
                                        + " LOWER(last_nickname) HAVING COUNT(*) > 1");
                var rs = ps.executeQuery()) {
            var names = new ArrayList<String>();
            while (rs.next()) names.add(rs.getString(1));
            if (names.isEmpty()) return;
            plugin.getLogger()
                    .warn(
                            "{} names belong to several accounts that differ only by case, and only"
                                    + " one of each can log in. Delete or rename the others, then"
                                    + " restart: {}",
                            names.size(),
                            String.join(", ", names.subList(0, Math.min(20, names.size()))));
        } catch (SQLException ignored) {
            // the index is missing for another reason; the plain one is tried next
        }
    }

    /**
     * Returns the case-insensitive lookup by name. Names are unique case-insensitively.
     *
     * @return the SQL query with one parameter (the name)
     */
    protected String nicknameLookupQuery() {
        return "SELECT * FROM librepremium_data WHERE LOWER(last_nickname)=LOWER(?)";
    }

    /**
     * Returns the statement creating an index for the case-insensitive email lookup of {@code
     * countByEmail}.
     *
     * @return the SQL statement, or {@code null} if the engine needs none
     */
    protected String addEmailLookupIndex() {
        // Expression index for countByEmail: supported by PostgreSQL and SQLite (3.9+).
        return "CREATE INDEX IF NOT EXISTS email_lower_index ON librepremium_data(LOWER(email))";
    }

    /**
     * Whether a table has an index with this name. Errors read as "no", so the statement is simply
     * tried as before.
     */
    private static boolean indexExists(Connection connection, String table, String index) {
        try {
            var meta = connection.getMetaData();
            for (var name : new String[] {table, table.toUpperCase(Locale.ROOT)}) {
                try (var rs =
                        meta.getIndexInfo(
                                connection.getCatalog(),
                                connection.getSchema(),
                                name,
                                false,
                                true)) {
                    while (rs.next()) {
                        var found = rs.getString("INDEX_NAME");
                        if (found != null && found.equalsIgnoreCase(index)) return true;
                    }
                }
            }
        } catch (SQLException | RuntimeException ignored) {
            // fall back to trying the statement
        }
        return false;
    }

    /**
     * Makes exactly one unique index cover a {@code librepremium_data} column: adds {@code
     * <column>_index} to tables created by old versions without one, and drops it where it only
     * duplicates the column constraint (versions before 0.26.6 added it on every second start).
     */
    private void ensureSingleUniqueIndex(Connection connection, String column) {
        var named = column + "_index";
        var unique = uniqueIndexesOn(connection, "librepremium_data", column);
        if (unique == null) {
            // Metadata unreadable: only make sure uniqueness exists, as before.
            if (indexExists(connection, "librepremium_data", named)) return;
            unique = List.of();
        }
        if (unique.isEmpty()) {
            try (var ps = connection.prepareStatement(addUnique(column))) {
                ps.executeUpdate();
            } catch (SQLException ignored) {
                // Index already exists
            }
        } else if (unique.size() > 1 && unique.stream().anyMatch(named::equalsIgnoreCase)) {
            try (var ps = connection.prepareStatement(dropIndex(named))) {
                ps.executeUpdate();
                plugin.getLogger().info("Removed the duplicate database index " + named + ".");
            } catch (SQLException e) {
                plugin.getLogger()
                        .warn(
                                "Could not remove the duplicate index "
                                        + named
                                        + ": "
                                        + e.getMessage());
            }
        }
    }

    /**
     * Names of the unique single-column indexes on a column, or {@code null} if the metadata cannot
     * be read.
     */
    private static @Nullable List<String> uniqueIndexesOn(
            Connection connection, String table, String column) {
        try {
            var meta = connection.getMetaData();
            for (var name : new String[] {table, table.toUpperCase(Locale.ROOT)}) {
                var columnsPerIndex = new java.util.HashMap<String, List<String>>();
                try (var rs =
                        meta.getIndexInfo(
                                connection.getCatalog(),
                                connection.getSchema(),
                                name,
                                true,
                                true)) {
                    while (rs.next()) {
                        var index = rs.getString("INDEX_NAME");
                        var col = rs.getString("COLUMN_NAME");
                        if (index != null && col != null) {
                            columnsPerIndex
                                    .computeIfAbsent(index, k -> new ArrayList<>())
                                    .add(col.toLowerCase(Locale.ROOT));
                        }
                    }
                }
                if (columnsPerIndex.isEmpty()) continue;
                var result = new ArrayList<String>();
                columnsPerIndex.forEach((index, cols) -> {
                    if (cols.size() == 1 && cols.get(0).equals(column)) result.add(index);
                });
                return result;
            }
            return List.of();
        } catch (SQLException | RuntimeException e) {
            return null;
        }
    }

    /**
     * The lower-case column names of a table, or an empty set if they cannot be read (the
     * statements are then simply tried as before).
     */
    private static java.util.Set<String> columnsOf(Connection connection, String table) {
        var columns = new java.util.HashSet<String>();
        try {
            var meta = connection.getMetaData();
            for (var name : new String[] {table, table.toUpperCase(Locale.ROOT)}) {
                try (var rs =
                        meta.getColumns(
                                connection.getCatalog(), connection.getSchema(), name, null)) {
                    while (rs.next()) {
                        columns.add(rs.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
                    }
                }
                if (!columns.isEmpty()) break;
            }
        } catch (SQLException | RuntimeException ignored) {
            // fall back to trying the statements
        }
        return columns;
    }

    /**
     * Returns the statement creating the index that keeps names unique whatever their case, also
     * when two nodes insert at the same time. It serves {@link #nicknameLookupQuery()} too.
     *
     * @return the SQL statement, or {@code null} if the column itself ignores the case
     */
    protected String addUniqueNicknameIndex() {
        // Expression index: supported by PostgreSQL and SQLite (3.9+).
        return "CREATE UNIQUE INDEX IF NOT EXISTS last_nickname_ci_unique ON"
                + " librepremium_data(LOWER(last_nickname))";
    }

    /** The plain index used instead while accounts with duplicate names exist. */
    private static String addNicknameLookupIndex() {
        return "CREATE INDEX IF NOT EXISTS last_nickname_lower_index ON"
                + " librepremium_data(LOWER(last_nickname))";
    }

    /**
     * Retrieves the existing column names of the {@code librepremium_data} table.
     *
     * @param connection the active database connection
     * @return a list of column names present in the table
     * @throws SQLException if a database access error occurs
     */
    protected abstract List<String> getColumnNames(Connection connection) throws SQLException;

    /**
     * Returns dialect-specific insert ignore syntax keyword (e.g. {@code "IGNORE"} or {@code "OR
     * IGNORE"}).
     *
     * @return the SQL ignore syntax prefix, or empty string if not applicable
     */
    protected String getIgnoreSyntax() {
        return "";
    }

    /**
     * Returns dialect-specific insert ignore suffix clause (e.g. {@code " ON CONFLICT DO
     * NOTHING"}).
     *
     * @return the SQL ignore suffix clause, or empty string if not applicable
     */
    protected String getIgnoreSuffix() {
        return "";
    }

    /**
     * Generates a dialect-specific SQL statement to add a unique index on the given column.
     *
     * @param column the column name to create a unique index for
     * @return the SQL statement to execute
     */
    protected abstract String addUnique(String column);

    /**
     * Generates a dialect-specific SQL statement to add an index on the given column.
     *
     * @param indexName the index name to create
     * @param column the column name to create an index for
     * @return the SQL statement to execute
     */
    protected abstract String addIndex(String indexName, String column);

    /**
     * Generates a dialect-specific SQL statement to drop an index of {@code librepremium_data}.
     *
     * @param indexName the index name
     * @return the SQL statement
     */
    protected String dropIndex(String indexName) {
        return "DROP INDEX " + indexName;
    }
}
