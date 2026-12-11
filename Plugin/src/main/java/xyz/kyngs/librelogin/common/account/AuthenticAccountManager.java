/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.account;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.jetbrains.annotations.Nullable;
import xyz.kyngs.librelogin.api.account.AccountException;
import xyz.kyngs.librelogin.api.account.AccountException.Reason;
import xyz.kyngs.librelogin.api.account.AccountManager;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.event.events.UnregisterEvent;
import xyz.kyngs.librelogin.api.premium.PremiumException;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;
import xyz.kyngs.librelogin.common.database.AuthenticUser;
import xyz.kyngs.librelogin.common.event.events.AuthenticDiscordLinkEvent;
import xyz.kyngs.librelogin.common.event.events.AuthenticPasswordChangeEvent;
import xyz.kyngs.librelogin.common.event.events.AuthenticRegisterEvent;
import xyz.kyngs.librelogin.common.event.events.AuthenticUnregisterEvent;
import xyz.kyngs.librelogin.common.listener.AuthenticListeners;

/**
 * Account actions shared by the commands and the public {@link AccountManager}. The {@code *Now}
 * methods run on the calling thread and throw {@link AccountException}; commands turn it into a
 * chat message.
 */
public class AuthenticAccountManager<P, S> implements AccountManager {

    private final AuthenticLibreLogin<P, S> plugin;

    public AuthenticAccountManager(AuthenticLibreLogin<P, S> plugin) {
        this.plugin = plugin;
    }

    @Override
    public CompletableFuture<User> register(String name, String password) {
        return async(() -> registerNow(name, password));
    }

    @Override
    public CompletableFuture<Boolean> checkPassword(User user, String password) {
        return async(() -> {
            var hashed = user.getHashedPassword();
            if (hashed == null) return false;
            var crypto = plugin.getCryptoProvider(hashed.algo());
            return crypto != null && crypto.matches(password, hashed);
        });
    }

    @Override
    public CompletableFuture<Void> setPassword(User user, String password) {
        return async(() -> {
            setPasswordNow(user, password, null);
            return null;
        });
    }

    @Override
    public CompletableFuture<Void> unregister(User user) {
        return async(() -> {
            unregisterNow(user, UnregisterEvent.Reason.PLUGIN);
            return null;
        });
    }

    private <T> CompletableFuture<T> async(Supplier<T> task) {
        return CompletableFuture.supplyAsync(task, AuthenticLibreLogin.getExecutor());
    }

    /**
     * Creates and saves a new account, then fires the register event.
     *
     * @param name the username
     * @param password the plaintext password
     * @return the new account
     */
    public User registerNow(String name, String password) {
        // The pre-login check rejects any other name, so the account would be unreachable.
        if (!AuthenticListeners.isValidMinecraftUsername(name)) {
            throw new AccountException(Reason.INVALID_USERNAME);
        }
        requireNoSpaces(password);
        if (!plugin.validPassword(password)) throw new AccountException(Reason.FORBIDDEN_PASSWORD);
        if (plugin.getDatabaseProvider().getByName(name) != null) {
            throw new AccountException(Reason.USERNAME_TAKEN);
        }
        var hash = hash(password);
        UUID premium;
        try {
            var premiumUser = plugin.getPremiumProvider().getUserForName(name);
            premium = premiumUser == null ? null : premiumUser.uuid();
        } catch (PremiumException e) {
            throw new AccountException(Reason.PREMIUM_LOOKUP_FAILED, e);
        }
        var now = Timestamp.valueOf(LocalDateTime.now());
        User user =
                new AuthenticUser(
                        plugin.generateNewUUID(name, premium),
                        null,
                        hash,
                        name,
                        now,
                        now,
                        null,
                        null,
                        now,
                        null,
                        null);
        plugin.getDatabaseProvider().insertUser(user);
        fireRegistered(user, null);
        return user;
    }

    /**
     * Sets and saves a new password, then fires the password change event.
     *
     * @param user the account
     * @param password the new plaintext password
     * @param player the online player who changed it, or null
     */
    public void setPasswordNow(User user, String password, @Nullable P player) {
        requireNoSpaces(password);
        var old = user.getHashedPassword();
        applyPassword(user, password);
        plugin.getDatabaseProvider().updateUser(user);
        plugin.getEventProvider()
                .unsafeFire(
                        plugin.getEventTypes().passwordChange,
                        new AuthenticPasswordChangeEvent<>(user, player, plugin, old));
    }

    /**
     * Hashes and sets a password and ends remembered sessions, without saving the account.
     *
     * @param user the account
     * @param password the plaintext password
     */
    public void applyPassword(User user, String password) {
        if (!plugin.validPassword(password)) throw new AccountException(Reason.FORBIDDEN_PASSWORD);
        user.setHashedPassword(hash(password));
        revokeSessions(user);
    }

    /**
     * Removes the registration (password, 2FA, email, premium, Discord link) and saves the account.
     * A player online on this proxy is disconnected afterwards.
     *
     * @param user the account
     * @param reason who removed the registration
     */
    public void unregisterNow(User user, UnregisterEvent.Reason reason) {
        var player = plugin.getPlayerForUUID(user.getUuid());
        if (player == null && plugin.isPresent(user.getUuid())) {
            throw new AccountException(Reason.PLAYER_ONLINE);
        }
        user.setHashedPassword(null);
        user.setSecret(null);
        user.setRecoveryCodes(null);
        user.setIp(null);
        user.setLastAuthentication(null);
        user.setPremiumUUID(null);
        // The name can now be registered by someone else; the old recovery address must not keep
        // access to it through /email reset.
        user.setEmail(null);
        var oldDiscord = clearDiscordLink(user);
        forgetPendingReset(user);
        plugin.getDatabaseProvider().updateUser(user);
        fireDiscordUnlinked(user, player, oldDiscord);
        fireUnregistered(user, player, reason, false);
        if (player != null) {
            plugin.getPlatformHandle()
                    .kick(player, plugin.getMessages().getMessage("kick.unregistered"));
        }
    }

    // /login reads the password as a single word, so a password with spaces could never be used.
    private void requireNoSpaces(String password) {
        if (password.chars().anyMatch(Character::isWhitespace)) {
            throw new AccountException(Reason.PASSWORD_CONTAINS_SPACES);
        }
    }

    private xyz.kyngs.librelogin.api.crypto.HashedPassword hash(String password) {
        var hash = plugin.getDefaultCryptoProvider().createHash(password);
        if (hash == null) throw new AccountException(Reason.PASSWORD_TOO_LONG);
        return hash;
    }

    /**
     * Ends remembered IP sessions after a credential change and drops any pending password reset
     * code. The stored IP stays: it is needed by the per-IP account limit and by staff tools, and a
     * session without a last authentication is never resumed.
     *
     * @param user the account (persist with {@code updateUser})
     */
    public void revokeSessions(User user) {
        user.setLastAuthentication(null);
        forgetPendingReset(user);
    }

    /**
     * Drops a pending password reset code: it must not outlive a password, email or account change.
     *
     * @param user the account
     */
    public void forgetPendingReset(User user) {
        plugin.getAuthorizationProvider().getPasswordResetCache().invalidate(user.getUuid());
        var discord = plugin.getDiscordManager();
        if (discord != null) discord.forgetLinkCode(user.getUuid());
    }

    /**
     * Clears the Discord link in memory (the caller saves the user), returning the old Discord ID
     * so the caller can fire the event after saving with {@link #fireDiscordUnlinked}.
     *
     * @param user the account
     * @return the Discord ID that was linked, or null
     */
    public @Nullable String clearDiscordLink(User user) {
        var old = user.getDiscordId();
        user.setDiscordId(null);
        user.setDiscordTwoFactorEnabled(false);
        user.setDiscordLoginAlertsEnabled(false);
        return old;
    }

    /**
     * Fires the unlink event for a link cleared with {@link #clearDiscordLink}.
     *
     * @param user the account
     * @param player the online player, or null
     * @param oldDiscordId the Discord ID that was linked, or null (no event then)
     */
    public void fireDiscordUnlinked(User user, @Nullable P player, @Nullable String oldDiscordId) {
        if (oldDiscordId == null) return;
        plugin.getEventProvider()
                .unsafeFire(
                        plugin.getEventTypes().discordLink,
                        new AuthenticDiscordLinkEvent<>(user, player, plugin, oldDiscordId, false));
    }

    /**
     * Fires the register event for a saved account.
     *
     * @param user the account
     * @param player the player who registered, or null
     */
    public void fireRegistered(User user, @Nullable P player) {
        plugin.getEventProvider()
                .unsafeFire(
                        plugin.getEventTypes().register,
                        new AuthenticRegisterEvent<>(user, player, plugin));
    }

    /**
     * Fires the unregister event for a saved or deleted account.
     *
     * @param user the account
     * @param player the online player, or null
     * @param reason who removed the registration
     * @param deleted whether the account was deleted from the database
     */
    public void fireUnregistered(
            User user, @Nullable P player, UnregisterEvent.Reason reason, boolean deleted) {
        plugin.getEventProvider()
                .unsafeFire(
                        plugin.getEventTypes().unregister,
                        new AuthenticUnregisterEvent<>(user, player, plugin, reason, deleted));
    }
}
