/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.migrate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.UUID;
import xyz.kyngs.librelogin.api.Logger;
import xyz.kyngs.librelogin.api.crypto.HashedPassword;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.database.connector.SQLDatabaseConnector;
import xyz.kyngs.librelogin.common.crypto.LegacyHashNormalizer;
import xyz.kyngs.librelogin.common.database.AuthenticUser;
import xyz.kyngs.librelogin.common.util.GeneralUtil;

/** Migration read provider for AuthMeReloaded authentication databases. */
public class AuthMeSQLMigrateReadProvider extends SQLMigrateReadProvider {

    /** AuthMe stores this placeholder when a player has no email (PlayerAuth.DB_EMAIL_DEFAULT). */
    private static final String AUTHME_NO_EMAIL = "your@email.com";

    /**
     * Constructs a new AuthMeReloaded migration provider.
     *
     * @param tableName the AuthMe database table name
     * @param logger the logger instance
     * @param connector the SQL database connector
     */
    public AuthMeSQLMigrateReadProvider(
            String tableName, Logger logger, SQLDatabaseConnector connector) {
        super(tableName, logger, connector);
    }

    private static String getOptionalString(ResultSet rs, String column) {
        try {
            return rs.getString(column);
        } catch (SQLException e) {
            return null;
        }
    }

    /** The Mojang UUID of a premium player; null for the others and before AuthMe 6. */
    private static UUID premiumUuid(ResultSet rs) {
        try {
            var value = getOptionalString(rs, "premiumUUID");
            return value == null ? null : UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Timestamp getOptionalTimestamp(ResultSet rs, String column) {
        try {
            var ts = rs.getTimestamp(column);
            if (ts != null) {
                return ts;
            }
        } catch (SQLException ignored) {
        }
        try {
            var val = rs.getLong(column);
            if (val > 0) {
                if (val < 100_000_000_000L) {
                    val *= 1000L;
                }
                return new Timestamp(val);
            }
        } catch (SQLException ignored) {
        }
        return null;
    }

    @Override
    public Collection<User> getAllUsers() {
        return connector.runQuery(connection -> {
            try (var ps = connection.prepareStatement("SELECT * FROM " + getEscapedTableName());
                    var rs = ps.executeQuery()) {
                var users = new HashSet<User>();
                var locked = new ArrayList<String>();
                var nameless = 0;

                while (rs.next()) {
                    String nickname = null;
                    try {
                        nickname = getOptionalString(rs, "realname");
                        var username = getOptionalString(rs, "username");
                        // "Player" is AuthMe's placeholder for an unknown case of the name.
                        if (nickname == null
                                || nickname.isEmpty()
                                || (nickname.equals("Player")
                                        && username != null
                                        && !username.equalsIgnoreCase("Player"))) {
                            nickname = username;
                        }

                        if (nickname == null || nickname.isEmpty()) {
                            nameless++;
                            continue;
                        }

                        var passwordRaw = getOptionalString(rs, "password");
                        var lastSeen = getOptionalTimestamp(rs, "lastlogin");
                        var firstSeen = getOptionalTimestamp(rs, "regdate");
                        var ip = getOptionalString(rs, "ip");
                        var email = getOptionalString(rs, "email");
                        var totpSecret = getOptionalString(rs, "totp");
                        var premiumUuid = premiumUuid(rs);

                        HashedPassword password = null;

                        if (passwordRaw != null && !passwordRaw.isEmpty()) {
                            if (passwordRaw.startsWith("$2a$")
                                    || passwordRaw.startsWith("$2y$")
                                    || passwordRaw.startsWith("$2b$")) {
                                password = new HashedPassword(passwordRaw, null, "BCrypt-2A");
                            } else if (passwordRaw.startsWith("$argon2")) {
                                password = new HashedPassword(passwordRaw, null, "Argon-2ID");
                            } else {
                                // AuthMe's default SHA256 ($SHA$salt$hash), verified by the
                                // verify-only SHA-256 provider and re-hashed on next login.
                                password = LegacyHashNormalizer.fromAuthMeSha256(passwordRaw);
                            }

                            if (password == null) {
                                // Importing this row without its password would let anyone
                                // /register the name and take over the account: lock it.
                                password = locked(passwordRaw);
                                locked.add(nickname);
                            }
                        } else if (premiumUuid == null) {
                            // Without a password the name would be claimable with the old
                            // owner's email attached.
                            password = locked(null);
                            locked.add(nickname);
                        }

                        if (email != null
                                && (email.isBlank()
                                        || AUTHME_NO_EMAIL.equalsIgnoreCase(email.trim()))) {
                            // AuthMe's "no email" placeholder must not receive reset tokens.
                            email = null;
                        }

                        users.add(
                                new AuthenticUser(
                                        GeneralUtil.getCrackedUUIDFromName(nickname),
                                        premiumUuid,
                                        password,
                                        nickname,
                                        firstSeen,
                                        lastSeen,
                                        totpSecret,
                                        ip,
                                        null,
                                        null,
                                        email));

                    } catch (Exception e) {
                        if (nickname == null || nickname.isEmpty()) {
                            logger.error("Failed to read a nameless AuthMe row; omitting it.", e);
                            nameless++;
                            continue;
                        }
                        logger.error(
                                "Failed to read AuthMe user " + nickname + "; importing it locked.",
                                e);
                        users.add(
                                lockedUser(GeneralUtil.getCrackedUUIDFromName(nickname), nickname));
                        locked.add(nickname);
                    }
                }

                // Supported: $SHA$, BCrypt, Argon2.
                warnLocked("AuthMe", locked);
                warnSkipped("AuthMe", nameless, "no player name (the UUID is derived from it)");
                return users;
            }
        });
    }
}
