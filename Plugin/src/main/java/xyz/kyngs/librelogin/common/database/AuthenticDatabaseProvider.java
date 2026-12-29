/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.database;

import java.util.List;
import java.util.UUID;
import xyz.kyngs.librelogin.api.database.ReadWriteDatabaseProvider;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.database.connector.DatabaseConnector;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;

/**
 * Base abstract implementation of {@link ReadWriteDatabaseProvider} that manages an underlying
 * {@link DatabaseConnector}.
 *
 * @param <C> the type of database connector utilized by this provider
 */
public abstract class AuthenticDatabaseProvider<C extends DatabaseConnector<?, ?>>
        implements ReadWriteDatabaseProvider {

    protected final C connector;
    protected final AuthenticLibreLogin<?, ?> plugin;

    /**
     * Constructs a new database provider instance.
     *
     * @param connector the database connector to interact with the underlying database
     * @param plugin the plugin instance
     */
    protected AuthenticDatabaseProvider(C connector, AuthenticLibreLogin<?, ?> plugin) {
        this.connector = connector;
        this.plugin = plugin;
    }

    @Override
    public boolean connected() {
        return connector != null && connector.connected();
    }

    /**
     * Counts the registered accounts last seen from an IP address (as stored).
     *
     * @param ip the stored IP value
     * @return the number of registered accounts
     */
    public long countRegisteredByIP(String ip) {
        return getByIP(ip).stream().filter(User::isRegistered).count();
    }

    /**
     * Counts the other accounts using an email address, ignoring case.
     *
     * @param email the email address
     * @param except the account not to count (the one setting the address)
     * @return the number of other accounts with this address
     */
    public long countByEmail(String email, UUID except) {
        return 0;
    }

    /**
     * One successful login of an account.
     *
     * @param time when it happened, in epoch milliseconds
     * @param ip the address as stored by privacy.ip-storage-mode, or null
     * @param reason how the player logged in (an AuthenticationReason name, or BEDROCK)
     */
    public record LoginRecord(long time, String ip, String reason) {}

    /**
     * Records a login and keeps only the newest {@code keep} records of the account.
     *
     * @param uuid the account
     * @param record the login
     * @param keep how many records to keep
     */
    public void addLoginRecord(UUID uuid, LoginRecord record, int keep) {}

    /**
     * Gets the newest logins of an account, newest first.
     *
     * @param uuid the account
     * @param limit the maximum number of records
     * @return the records
     */
    public List<LoginRecord> getLoginHistory(UUID uuid, int limit) {
        return List.of();
    }

    /**
     * A Bedrock player authorized by Floodgate. Kept apart from the accounts: logins never read it.
     *
     * @param uuid the player UUID
     * @param name the name on the last join
     * @param firstSeen the first recorded join, in epoch milliseconds
     * @param lastSeen the last join, in epoch milliseconds
     * @param ip the address as stored by privacy.ip-storage-mode, or null
     */
    public record BedrockPlayer(UUID uuid, String name, long firstSeen, long lastSeen, String ip) {}

    /**
     * Records a join of a Bedrock player.
     *
     * @param uuid the player UUID
     * @param name the player name
     * @param ip the address as stored by privacy.ip-storage-mode, or null
     * @param time when the player joined, in epoch milliseconds
     */
    public void saveBedrockPlayer(UUID uuid, String name, String ip, long time) {}

    /**
     * Gets the Bedrock players last seen with a name, ignoring case, newest first.
     *
     * @param name the player name
     * @return the players
     */
    public List<BedrockPlayer> getBedrockPlayers(String name) {
        return List.of();
    }

    /**
     * Gets the Bedrock players last seen with an address, newest first.
     *
     * @param ip the address as stored by privacy.ip-storage-mode
     * @return the players
     */
    public List<BedrockPlayer> getBedrockPlayersByIP(String ip) {
        return List.of();
    }

    /**
     * Deletes the Bedrock players last seen with a name, ignoring case, and their login history.
     *
     * @param name the player name
     * @return the number of deleted players
     */
    public int deleteBedrockPlayers(String name) {
        return 0;
    }

    /**
     * Validates and initializes the database schema if necessary. Subclasses should override this
     * method to create required tables and execute migrations.
     */
    public void validateSchema() {}

    /**
     * Purges accounts inactive for longer than the specified number of days.
     *
     * @param days the retention threshold in days
     * @return the number of purged user accounts
     */
    public int purgeInactiveUsers(int days) {
        return 0;
    }

    /**
     * Removes a user, keeping a copy for recovery where the backend supports it (SQL backends copy
     * the row into {@code librepremium_data_archive}).
     *
     * @param user the user to archive and remove
     */
    public void archiveUser(xyz.kyngs.librelogin.api.database.User user) {
        deleteUser(user);
    }

    /**
     * Deletes rows that pre-login created for names which never registered, never logged in and are
     * not premium (for example bot joins), once they are older than the given age.
     *
     * @param days minimum age of the row in days
     * @return the number of deleted rows
     */
    public int purgeAbandonedUsers(int days) {
        return 0;
    }

    /**
     * Returns the estimated number of currently cached user entities in memory.
     *
     * @return count of cached users
     */
    public long getCachedUsersCount() {
        return 0;
    }
}
