/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.command;

import co.aikar.commands.BaseCommand;
import co.aikar.commands.MessageKeys;
import java.util.concurrent.CompletionStage;
import xyz.kyngs.librelogin.api.Logger;
import xyz.kyngs.librelogin.api.account.AccountException;
import xyz.kyngs.librelogin.api.configuration.Messages;
import xyz.kyngs.librelogin.api.crypto.CryptoProvider;
import xyz.kyngs.librelogin.api.crypto.HashedPassword;
import xyz.kyngs.librelogin.api.database.ReadWriteDatabaseProvider;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.event.events.WrongPasswordEvent.AuthenticationSource;
import xyz.kyngs.librelogin.api.premium.PremiumException;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;
import xyz.kyngs.librelogin.common.authorization.AuthenticAuthorizationProvider;
import xyz.kyngs.librelogin.common.event.events.AuthenticWrongPasswordEvent;
import xyz.kyngs.librelogin.common.util.GeneralUtil;
import xyz.kyngs.librelogin.common.util.PlatformAudience;
import xyz.kyngs.librelogin.lib.adventure.audience.Audience;
import xyz.kyngs.librelogin.lib.adventure.text.TextComponent;

/**
 * Abstract base command for all LibreLogin commands, providing common utilities, database access,
 * message resolution, and authorization verification.
 *
 * @param <P> the platform-specific player type
 */
public class Command<P> extends BaseCommand {

    protected final AuthenticLibreLogin<P, ?> plugin;

    /**
     * Constructs a new command instance associated with the given plugin instance.
     *
     * @param plugin the plugin instance
     */
    public Command(AuthenticLibreLogin<P, ?> plugin) {
        this.plugin = plugin;
    }

    /**
     * Obtains the primary read-write database provider.
     *
     * @return the database provider
     */
    protected ReadWriteDatabaseProvider getDatabaseProvider() {
        return plugin.getDatabaseProvider();
    }

    /**
     * Obtains the plugin logger.
     *
     * @return the logger
     */
    protected Logger getLogger() {
        return plugin.getLogger();
    }

    /**
     * Obtains the localized messages handler.
     *
     * @return the messages instance
     */
    protected Messages getMessages() {
        return plugin.getMessages();
    }

    /**
     * Retrieves a localized message by key, applying variable replacements.
     *
     * @param key the message key
     * @param replacements placeholder pairs (key, value)
     * @return the formatted text component
     */
    protected TextComponent getMessage(String key, String... replacements) {
        return getMessages().getMessage(key, replacements);
    }

    /**
     * Obtains the authorization provider.
     *
     * @return the authorization provider
     */
    protected AuthenticAuthorizationProvider<P, ?> getAuthorizationProvider() {
        return plugin.getAuthorizationProvider();
    }

    /**
     * Asserts that the given player is currently authorized.
     *
     * @param player the player to check
     * @throws InvalidCommandArgument if the player is not authorized
     */
    protected void checkAuthorized(P player) {
        if (!getAuthorizationProvider().isAuthorized(player)) {
            throw new InvalidCommandArgument(getMessage("error.not-authorized"));
        }
    }

    /**
     * Resolves the {@link Audience} associated with the given player.
     *
     * @param player the player instance
     * @return the audience representing the player
     */
    protected Audience getAudience(P player) {
        return plugin.getPlatformHandle().getAudienceForPlayer(player);
    }

    /**
     * Resolves the platform player instance from the issuing {@link Audience}, asserting
     * non-console origin.
     *
     * @param sender the command issuing audience
     * @return the platform-specific player instance
     * @throws co.aikar.commands.InvalidCommandArgument if sender is console
     */
    protected P getPlayer(Audience sender) {
        var playerClass = plugin.getPlatformHandle().getPlayerClass();
        Object target = sender instanceof PlatformAudience platform ? platform.target() : sender;
        if (playerClass != null && playerClass.isInstance(target)) {
            return playerClass.cast(target);
        }
        var issuer = co.aikar.commands.CommandManager.getCurrentCommandIssuer();
        if (issuer != null) {
            var player = plugin.getPlayerFromIssuer(issuer);
            if (player != null) {
                return player;
            }
        }
        throw new co.aikar.commands.InvalidCommandArgument(
                MessageKeys.NOT_ALLOWED_ON_CONSOLE, false);
    }

    /**
     * Resolves the crypto provider for the given password's algorithm.
     *
     * @param password the hashed password
     * @return the crypto provider
     */
    protected CryptoProvider getCrypto(HashedPassword password) {
        if (password == null) {
            throw new InvalidCommandArgument(getMessage("error.no-password"));
        }
        var crypto = plugin.getCryptoProvider(password.algo());
        if (crypto == null) {
            throw new InvalidCommandArgument(getMessage("error.password-corrupted"));
        }
        return crypto;
    }

    /**
     * Refuses a password check while the account is locked or its address used up its attempts.
     *
     * @param player the player typing the password
     * @param user the account
     * @throws InvalidCommandArgument if no attempt is allowed for now
     */
    protected void checkAttemptsAllowed(P player, User user) {
        if (plugin.getLoginTryListener().isIpRateLimited(player)) {
            var message = getMessage("kick.error-ip-rate-limited");
            // A player who is already in the game may only share the address with the guesser.
            if (!getAuthorizationProvider().isAuthorized(player)) {
                plugin.getPlatformHandle().kick(player, message);
            }
            throw new InvalidCommandArgument(message);
        }

        var locked = plugin.getLoginTryListener().remainingLockoutSeconds(user.getUuid());
        if (locked > 0) {
            throw new InvalidCommandArgument(
                    getMessage("error.login-locked", "%seconds%", String.valueOf(locked)));
        }
    }

    /**
     * Verifies the account password. Every command that asks for it must use this method, so that
     * none of them can be used to guess passwords without limits.
     *
     * @param user the account
     * @param player the player typing the password
     * @param password the typed password
     * @param source what the password is asked for
     * @throws InvalidCommandArgument if it is wrong, missing, or no attempt is allowed for now
     */
    protected void checkPassword(
            User user, P player, String password, AuthenticationSource source) {
        checkAttemptsAllowed(player, user);
        var hashed = user.getHashedPassword();
        if (!getCrypto(hashed).matches(password, hashed)) {
            plugin.getEventProvider()
                    .unsafeFire(
                            plugin.getEventTypes().wrongPassword,
                            new AuthenticWrongPasswordEvent<>(user, player, plugin, source));
            throw new InvalidCommandArgument(getMessage("error.password-wrong"));
        }
    }

    /**
     * Executes a task asynchronously on the common worker pool.
     *
     * @param runnable the task to execute
     * @return a completion stage representing completion
     */
    public CompletionStage<Void> runAsync(Runnable runnable) {
        return GeneralUtil.runAsync(runnable);
    }

    /**
     * Like {@link #runAsync}, for commands that end with an asynchronous step (a Discord message):
     * the task returns that step, or null when there is none, and no worker thread waits for it.
     *
     * @param task the command body
     * @return a completion stage that completes after the returned step
     */
    public CompletionStage<Void> runAsyncThen(
            java.util.function.Supplier<CompletionStage<Void>> task) {
        var next = new java.util.concurrent.atomic.AtomicReference<CompletionStage<Void>>();
        return runAsync(() -> next.set(task.get()))
                .thenCompose(ignored -> {
                    var stage = next.get();
                    return stage != null
                            ? stage
                            : java.util.concurrent.CompletableFuture.completedFuture(null);
                });
    }

    /**
     * Resolves the {@link User} database entity for a given player, validating console and
     * Floodgate status.
     *
     * @param player the player
     * @return the database user
     * @throws co.aikar.commands.InvalidCommandArgument if sender is console
     * @throws InvalidCommandArgument if sender is a Floodgate player
     */
    protected User getUser(P player) {
        if (player == null) {
            throw new co.aikar.commands.InvalidCommandArgument(
                    MessageKeys.NOT_ALLOWED_ON_CONSOLE, false);
        }

        var uuid = plugin.getPlatformHandle().getUUIDForPlayer(player);

        if (plugin.fromFloodgate(uuid)) {
            throw new InvalidCommandArgument(getMessage("error.from-floodgate"));
        }

        return plugin.getDatabaseProvider().getByUUID(uuid);
    }

    /**
     * Validates and updates a user's password using the default cryptographic provider.
     *
     * @param sender the audience to receive notifications
     * @param user the database user
     * @param password the new plaintext password
     * @param messageKey the message key to send to sender prior to hashing
     * @throws InvalidCommandArgument if the password is forbidden or cannot be hashed
     */
    protected void setPassword(Audience sender, User user, String password, String messageKey) {
        if (!plugin.validPassword(password)) {
            throw new InvalidCommandArgument(getMessage("error.forbidden-password"));
        }

        if (!getMessages().isEmpty(messageKey)) {
            sender.sendMessage(getMessage(messageKey));
        }

        try {
            plugin.getAccountManager().applyPassword(user, password);
        } catch (AccountException e) {
            throw accountError(e);
        }
    }

    /**
     * Turns a refused account action into the matching chat error.
     *
     * @param e the refusal
     * @param replacements placeholder replacements for the message, such as {@code %name%}
     * @return the command error to throw
     */
    protected InvalidCommandArgument accountError(AccountException e, String... replacements) {
        var key =
                switch (e.getReason()) {
                    case INVALID_USERNAME -> "error.invalid-username";
                    case USERNAME_TAKEN -> "error.occupied-user";
                    case FORBIDDEN_PASSWORD -> "error.forbidden-password";
                    case PASSWORD_CONTAINS_SPACES -> "error.password-contains-spaces";
                    case PASSWORD_TOO_LONG -> "error.password-too-long";
                    case PLAYER_ONLINE -> "error.player-online";
                    case PREMIUM_LOOKUP_FAILED ->
                            e.getCause() instanceof PremiumException premium
                                            && premium.getIssue()
                                                    == PremiumException.Issue.THROTTLED
                                    ? "error.premium-throttled"
                                    : "error.premium-unknown";
                };
        return new InvalidCommandArgument(getMessage(key, replacements));
    }

    /**
     * Checks a password reset code (sent by email or Discord) and sets the new password.
     *
     * @param audience the player's audience
     * @param player the player
     * @param user the account
     * @param token the typed code
     * @param password the new password
     * @param passwordRepeat the repeated new password
     */
    protected void confirmPasswordReset(
            Audience audience,
            P player,
            User user,
            String token,
            String password,
            String passwordRepeat) {
        var cache = plugin.getAuthorizationProvider().getPasswordResetCache();
        var cached = cache.getIfPresent(user.getUuid());
        if (cached == null) {
            throw new InvalidCommandArgument(getMessage("error.no-password-reset"));
        }
        if (!java.security.MessageDigest.isEqual(
                cached.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                token.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            throw new InvalidCommandArgument(getMessage("error.wrong-password-reset"));
        }
        if (!password.equals(passwordRepeat)) {
            throw new InvalidCommandArgument(getMessage("error.password-not-match"));
        }

        var old = user.getHashedPassword();
        setPassword(audience, user, password, "info.resetting-password");

        cache.invalidate(user.getUuid());
        getDatabaseProvider().updateUser(user);
        audience.sendMessage(getMessage("info.password-reset"));

        plugin.getEventProvider()
                .unsafeFire(
                        plugin.getEventTypes().passwordChange,
                        new xyz.kyngs.librelogin.common.event.events.AuthenticPasswordChangeEvent<>(
                                user, player, plugin, old));
    }

    /**
     * Sends a password reset code to the account's linked Discord account, reusing a pending one.
     *
     * @param audience the player's audience
     * @param user the account
     */
    protected CompletionStage<Void> sendResetCodeOnDiscord(Audience audience, User user) {
        var discord = plugin.getDiscordManager();
        if (discord == null || !discord.isAvailable()) {
            throw new InvalidCommandArgument(getMessage("discord.unavailable"));
        }
        if (user.getDiscordId() == null) {
            throw new InvalidCommandArgument(getMessage("discord.not-linked"));
        }
        var cache = plugin.getAuthorizationProvider().getPasswordResetCache();
        var pending = cache.getIfPresent(user.getUuid());
        var token = pending != null ? pending : GeneralUtil.generateAlphanumericText(16);
        // No worker thread waits for Discord: the answer is sent when the message is delivered.
        return discord.sendResetCode(user, token)
                .completeOnTimeout(false, 10, java.util.concurrent.TimeUnit.SECONDS)
                .exceptionally(error -> false)
                .thenAccept(sent -> {
                    if (!sent) throw new InvalidCommandArgument(getMessage("discord.dm-failed"));
                    cache.put(user.getUuid(), token);
                    audience.sendMessage(getMessage("discord.reset-sent"));
                });
    }

    /** Ends remembered sessions and drops a pending reset code; see the account manager. */
    protected void revokeSessions(User user) {
        plugin.getAccountManager().revokeSessions(user);
    }

    /** Drops a pending password reset code; see the account manager. */
    protected void forgetPendingReset(User user) {
        plugin.getAccountManager().forgetPendingReset(user);
    }

    /** Clears the Discord link in memory; see the account manager. */
    protected @org.jetbrains.annotations.Nullable String clearDiscordLink(User user) {
        return plugin.getAccountManager().clearDiscordLink(user);
    }

    /** Fires the unlink event for a link cleared with {@link #clearDiscordLink}. */
    protected void fireDiscordUnlinked(
            User user,
            @org.jetbrains.annotations.Nullable P player,
            @org.jetbrains.annotations.Nullable String oldDiscordId) {
        plugin.getAccountManager().fireDiscordUnlinked(user, player, oldDiscordId);
    }
}
