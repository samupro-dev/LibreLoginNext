/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.authorization;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.Nullable;
import xyz.kyngs.librelogin.api.authorization.AuthorizationProvider;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.event.events.AuthenticatedEvent;
import xyz.kyngs.librelogin.api.totp.TOTPData;
import xyz.kyngs.librelogin.common.AuthenticHandler;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;
import xyz.kyngs.librelogin.common.config.ConfigurationKeys;
import xyz.kyngs.librelogin.common.event.events.AuthenticAuthenticatedEvent;
import xyz.kyngs.librelogin.common.redis.RedisPubSubHandler;
import xyz.kyngs.librelogin.lib.adventure.audience.Audience;
import xyz.kyngs.librelogin.lib.adventure.bossbar.BossBar;
import xyz.kyngs.librelogin.lib.adventure.text.Component;
import xyz.kyngs.librelogin.lib.adventure.title.Title;

/**
 * Default implementation of {@link AuthorizationProvider} responsible for tracking player
 * authorization state, pending two-factor authentication challenges, email verification tokens,
 * password reset tokens, and periodic authentication reminder broadcasts.
 *
 * @param <P> the platform-specific player type
 * @param <S> the platform-specific server type
 */
public class AuthenticAuthorizationProvider<P, S> extends AuthenticHandler<P, S>
        implements AuthorizationProvider<P> {

    // The first prompt waits up to 10 s (40 x 250 ms) for the player to reach a server.
    private static final int INITIAL_PROMPT_ATTEMPTS = 40;
    private static final long INITIAL_PROMPT_RETRY_MILLIS = 250;

    private final Map<UUID, Boolean> unAuthorized;
    private final Set<UUID> authorized;
    // Players whose authorize() is in progress: the atomic gate that replaces the JVM-wide
    // interned-string monitor (which other code could share and which was held across DB I/O).
    private final Set<UUID> authorizing;
    private final Map<UUID, String> awaiting2FA;
    // Password (or session) accepted, waiting for a verified email address: the reason to finish
    // the authorization with once the address is verified (mail.require-email).
    private final Map<UUID, AuthenticatedEvent.AuthenticationReason> awaitingEmail =
            new ConcurrentHashMap<>();
    // Waiting for the Discord link (discord.require-link), with the reason to finish with.
    private final Map<UUID, AuthenticatedEvent.AuthenticationReason> awaitingDiscord =
            new ConcurrentHashMap<>();
    // When each unauthorized player is kicked (seconds-to-authorize), for the boss bar countdown.
    private final Map<UUID, Long> deadlines = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> bossBars = new ConcurrentHashMap<>();
    // Serializes the session check of authorize() with startTracking() of a newer session.
    private final Object stateLock = new Object();
    private final Cache<UUID, EmailVerifyData> emailConfirmCache;
    private final Cache<UUID, String> passwordResetCache;

    /**
     * Constructs a new authorization provider and initializes recurring tasks for action bar and
     * title/message reminders.
     *
     * @param plugin the LibreLogin plugin instance
     */
    public AuthenticAuthorizationProvider(AuthenticLibreLogin<P, S> plugin) {
        super(plugin);
        unAuthorized = new ConcurrentHashMap<>();
        authorized = ConcurrentHashMap.newKeySet();
        authorizing = ConcurrentHashMap.newKeySet();
        awaiting2FA = new ConcurrentHashMap<>();

        var millis =
                plugin.getConfiguration()
                        .get(ConfigurationKeys.MILLISECONDS_TO_REFRESH_NOTIFICATION);

        if (millis > 0) {
            plugin.repeat(this::notifyUnauthorized, 0, millis);
        }

        plugin.repeat(this::broadcastActionbars, 0, 1000);

        emailConfirmCache =
                Caffeine.newBuilder()
                        .expireAfterWrite(10, TimeUnit.MINUTES)
                        .maximumSize(10_000)
                        .build();
        passwordResetCache =
                Caffeine.newBuilder()
                        .expireAfterWrite(10, TimeUnit.MINUTES)
                        .maximumSize(10_000)
                        .build();
    }

    /**
     * Returns the cache containing pending email verification tokens.
     *
     * @return the email confirmation cache
     */
    public Cache<UUID, EmailVerifyData> getEmailConfirmCache() {
        return emailConfirmCache;
    }

    /**
     * Returns the cache containing pending password reset tokens.
     *
     * @return the password reset cache
     */
    public Cache<UUID, String> getPasswordResetCache() {
        return passwordResetCache;
    }

    /**
     * Marks the player UUID as authorized (used for floodgate, premium auto-login, or session
     * resume).
     *
     * @param uuid the player unique identifier
     */
    public void markAuthorized(UUID uuid) {
        if (uuid != null) {
            unAuthorized.remove(uuid);
            authorized.add(uuid);
            awaiting2FA.remove(uuid);
            awaitingEmail.remove(uuid);
            awaitingDiscord.remove(uuid);
            deadlines.remove(uuid);
            var player = plugin.getPlayerForUUID(uuid);
            hideBossBar(uuid, player == null ? null : platformHandle.getAudienceForPlayer(player));
            plugin.cancelTasksForPlayer(uuid);
            kickOtherProxySessions(uuid);
        }
    }

    /**
     * Kicks sessions of the same account on other proxies. Called only after this connection has
     * proven its identity, so an unauthenticated connection can never kick an authenticated one.
     */
    private void kickOtherProxySessions(UUID uuid) {
        if (!plugin.multiProxyEnabled() || plugin.getRedisService() == null) {
            return;
        }
        var pubSub = plugin.getRedisService().getPubSubHandler();
        if (pubSub != null) {
            pubSub.publishRemoteKick(
                    uuid, RedisPubSubHandler.MESSAGE_KEY_PREFIX + "kick.logged-in-elsewhere");
        }
    }

    /**
     * Cleans up all pending authorization tracking and caches when a player disconnects.
     *
     * @param player the player who exited
     */
    public void onExit(P player) {
        if (player == null) return;
        var uuid = platformHandle.getUUIDForPlayer(player);
        if (uuid == null) return;
        P current = plugin.getPlayerForUUID(uuid);
        if (current != null && current != player) {
            // Player has already reconnected with a newer session! Abort stale disconnect cleanup.
            return;
        }
        synchronized (stateLock) {
            stopTracking(uuid);
            awaiting2FA.remove(uuid);
            awaitingEmail.remove(uuid);
            awaitingDiscord.remove(uuid);
            deadlines.remove(uuid);
            bossBars.remove(uuid);
            authorized.remove(uuid);
        }
        var dialogs = plugin.getAuthDialogs();
        if (dialogs != null) dialogs.forget(uuid);
        // Retain emailConfirmCache and passwordResetCache across disconnects until their natural
        // 10-minute TTL
    }

    @Override
    public boolean isAuthorized(P player) {
        if (player == null) return false;
        var uuid = platformHandle.getUUIDForPlayer(player);
        if (uuid == null) return false;
        if (plugin.fromFloodgate(uuid)) return true;
        return authorized.contains(uuid) && !unAuthorized.containsKey(uuid);
    }

    @Override
    public boolean isAwaiting2FA(P player) {
        if (player == null) return false;
        var uuid = platformHandle.getUUIDForPlayer(player);
        return uuid != null && awaiting2FA.containsKey(uuid);
    }

    @Override
    public void authorize(User user, P player, AuthenticatedEvent.AuthenticationReason reason) {
        authorize(user, player, reason, true);
    }

    /**
     * Authorizes a player.
     *
     * @param user the user
     * @param player the player
     * @param reason why the player is authorized
     * @param checkEmail false to skip the required email check (staff force login)
     */
    public void authorize(
            User user,
            P player,
            AuthenticatedEvent.AuthenticationReason reason,
            boolean checkEmail) {
        var uuid = platformHandle.getUUIDForPlayer(player);
        if (uuid == null) return;
        if (!authorizing.add(uuid)) {
            return; // another thread is already authorizing this player
        }
        try {
            if (isAuthorized(player)) {
                return;
            }

            if (checkEmail && requiresEmail(user, player, reason)) {
                awaitEmail(user, player, reason);
                return;
            }
            if (checkEmail && requiresDiscord(user, player, reason)) {
                awaitDiscord(user, player, reason);
                return;
            }

            // Persist first: if the write fails the player is not authorized, so a password
            // that was never stored cannot leave an authorized-but-unregistered account.
            user.setLastAuthentication(Timestamp.valueOf(LocalDateTime.now()));
            user.setIp(plugin.anonymizeIP(platformHandle.getIP(player)));
            plugin.getDatabaseProvider().updateUser(user);

            synchronized (stateLock) {
                // The player may have left, and a new session with the same UUID may have started
                // tracking, during the write: never hand this authorization to that session.
                if (plugin.getPlayerForUUID(uuid) != player) return;
                stopTracking(uuid);
                authorized.add(uuid);
                awaiting2FA.remove(uuid);
                awaitingEmail.remove(uuid);
                awaitingDiscord.remove(uuid);
                deadlines.remove(uuid);
                plugin.cancelTasksForPlayer(uuid);
            }
            kickOtherProxySessions(uuid);

            var audience = platformHandle.getAudienceForPlayer(player);

            if (audience != null) {
                audience.clearTitle();
                audience.sendActionBar(Component.empty());
            }
            hideBossBar(uuid, audience);
            var dialogs = plugin.getAuthDialogs();
            if (dialogs != null) dialogs.clear(player);
            plugin.getEventProvider()
                    .fire(
                            plugin.getEventTypes().authenticated,
                            new AuthenticAuthenticatedEvent<>(user, player, plugin, reason));
            plugin.authorize(player, user, audience);
            plugin.signalAuthContext(player);

            if (plugin.getPlayerForUUID(uuid) != player) {
                // Disconnected during /login: drop the authorized state added above.
                onExit(player);
                plugin.onExit(player);
            }
        } finally {
            authorizing.remove(uuid);
        }
    }

    @Override
    public boolean confirmTwoFactorAuth(P player, Integer code, User user) {
        var uuid = platformHandle.getUUIDForPlayer(player);
        var secret = uuid == null ? null : awaiting2FA.get(uuid);
        if (secret != null && plugin.getTOTPProvider().verify(code, secret)) {
            user.setSecret(secret);
            plugin.getDatabaseProvider().updateUser(user);
            awaiting2FA.remove(uuid);
            return true;
        }
        return false;
    }

    /**
     * Begins tracking an unauthorized player, scheduling authentication timeout enforcement and
     * displaying initial login/register prompts.
     *
     * @param user the database user entity
     * @param player the platform player instance
     */
    public void startTracking(User user, P player) {
        var uuid = platformHandle.getUUIDForPlayer(player);
        if (uuid == null) return;
        var audience = platformHandle.getAudienceForPlayer(player);

        synchronized (stateLock) {
            authorized.remove(uuid);
            // Left by a previous session with the same UUID.
            awaiting2FA.remove(uuid);
            awaitingEmail.remove(uuid);
            awaitingDiscord.remove(uuid);
            unAuthorized.put(uuid, user.isRegistered());
        }

        scheduleTimeLimit(uuid, player);
        sendInitialPrompt(uuid, user, player, audience, 0);
    }

    /** Kicks the player if still unauthorized after seconds-to-authorize. */
    private void scheduleTimeLimit(UUID uuid, P player) {
        var limit = plugin.getConfiguration().get(ConfigurationKeys.SECONDS_TO_AUTHORIZE);
        if (limit <= 0) {
            deadlines.remove(uuid);
            return;
        }
        deadlines.put(uuid, System.currentTimeMillis() + limit * 1000L);
        plugin.cancelOnExit(
                plugin.delay(
                        () -> {
                            if (!unAuthorized.containsKey(uuid)) return;
                            platformHandle.kick(
                                    player, plugin.getMessages().getMessage("kick.time-limit"));
                        },
                        limit * 1000L),
                player);
    }

    /**
     * Whether the player must verify an email address before being authorized (mail.require-email).
     * Premium and Bedrock players, and those with librelogin.bypass.email, never need one.
     *
     * @param user the user
     * @param player the player
     * @param reason why the player would be authorized
     * @return true if an email address is required first
     */
    public boolean requiresEmail(
            User user, P player, AuthenticatedEvent.AuthenticationReason reason) {
        if (reason == AuthenticatedEvent.AuthenticationReason.PREMIUM) return false;
        if (user.getEmail() != null || plugin.getEmailHandler() == null) return false;
        if (!plugin.getConfiguration().get(ConfigurationKeys.MAIL_REQUIRE_EMAIL)) return false;
        var uuid = platformHandle.getUUIDForPlayer(player);
        if (uuid == null || plugin.fromFloodgate(uuid)) return false;
        return !plugin.hasPermission(player, "librelogin.bypass.email");
    }

    /**
     * Whether the player has proven the account (password or session) and now has to verify an
     * email address.
     *
     * @param player the player
     * @return true if an email address is awaited
     */
    public boolean isAwaitingEmail(P player) {
        var uuid = player == null ? null : platformHandle.getUUIDForPlayer(player);
        return uuid != null && awaitingEmail.containsKey(uuid);
    }

    /**
     * Finishes the authorization held back by {@link #requiresEmail}, after the email address was
     * verified and saved.
     *
     * @param user the user, with the verified email set
     * @param player the player
     */
    public void completeEmail(User user, P player) {
        var uuid = platformHandle.getUUIDForPlayer(player);
        // Removed first: the next step (a required Discord link) may hold the login again.
        var reason = uuid == null ? null : awaitingEmail.remove(uuid);
        if (reason != null) authorize(user, player, reason);
    }

    /**
     * Whether the player must link a Discord account before being authorized
     * (discord.require-link). Premium and Bedrock players, and those with
     * librelogin.bypass.discord, never need one.
     *
     * @param user the user
     * @param player the player
     * @param reason why the player would be authorized
     * @return true if a Discord link is required first
     */
    public boolean requiresDiscord(
            User user, P player, AuthenticatedEvent.AuthenticationReason reason) {
        if (reason == AuthenticatedEvent.AuthenticationReason.PREMIUM) return false;
        if (user.getDiscordId() != null) return false;
        if (!plugin.getConfiguration().get(ConfigurationKeys.DISCORD_REQUIRE_LINK)) return false;
        var discord = plugin.getDiscordManager();
        if (discord == null || !discord.isAvailable()) return false;
        var uuid = platformHandle.getUUIDForPlayer(player);
        if (uuid == null || plugin.fromFloodgate(uuid)) return false;
        return !plugin.hasPermission(player, "librelogin.bypass.discord");
    }

    /**
     * Whether the player has proven the account and now has to link Discord.
     *
     * @param player the player
     * @return true if a Discord link is awaited
     */
    public boolean isAwaitingDiscord(P player) {
        var uuid = player == null ? null : platformHandle.getUUIDForPlayer(player);
        return uuid != null && awaitingDiscord.containsKey(uuid);
    }

    /**
     * Finishes the authorization held back by {@link #requiresDiscord}, after the link.
     *
     * @param user the user, with the Discord account set
     * @param player the player
     */
    public void completeDiscord(User user, P player) {
        var uuid = platformHandle.getUUIDForPlayer(player);
        var reason = uuid == null ? null : awaitingDiscord.remove(uuid);
        if (reason != null) authorize(user, player, reason);
    }

    private void awaitDiscord(User user, P player, AuthenticatedEvent.AuthenticationReason reason) {
        var uuid = platformHandle.getUUIDForPlayer(player);
        plugin.getDatabaseProvider().updateUser(user);
        boolean first;
        synchronized (stateLock) {
            if (plugin.getPlayerForUUID(uuid) != player || !unAuthorized.containsKey(uuid)) return;
            unAuthorized.put(uuid, true);
            first = awaitingDiscord.put(uuid, reason) == null;
        }
        if (first) {
            plugin.cancelTasksForPlayer(uuid);
            scheduleTimeLimit(uuid, player);
        }
        var code = plugin.getDiscordManager().createLinkCode(uuid);
        var dialogs = plugin.getAuthDialogs();
        if (dialogs != null) dialogs.showDiscordLink(player, code);
        var audience = platformHandle.getAudienceForPlayer(player);
        if (audience != null) {
            audience.sendMessage(
                    plugin.getMessages().getMessage("discord.link-code", "%code%", code));
        }
    }

    private void awaitEmail(User user, P player, AuthenticatedEvent.AuthenticationReason reason) {
        var uuid = platformHandle.getUUIDForPlayer(player);
        // Keeps what the step before changed: the password of a new account, an upgraded hash.
        plugin.getDatabaseProvider().updateUser(user);
        boolean first;
        synchronized (stateLock) {
            if (plugin.getPlayerForUUID(uuid) != player || !unAuthorized.containsKey(uuid)) return;
            unAuthorized.put(uuid, true);
            first = awaitingEmail.put(uuid, reason) == null;
        }
        if (first) {
            // A new time limit for the email step; logging in again does not extend it.
            plugin.cancelTasksForPlayer(uuid);
            scheduleTimeLimit(uuid, player);
        }
        var audience = platformHandle.getAudienceForPlayer(player);
        var dialogs = plugin.getAuthDialogs();
        boolean dialogShown = dialogs != null && dialogs.showEmail(player, null);
        if (audience != null) sendInfoMessage(state(uuid, true), audience, !dialogShown);
    }

    /** What the player is asked for: "login", "register" or "email". */
    private String state(UUID uuid, boolean registered) {
        if (awaitingEmail.containsKey(uuid)) return "email";
        if (awaitingDiscord.containsKey(uuid)) return "discord";
        return registered ? "login" : "register";
    }

    private void hideBossBar(UUID uuid, Audience audience) {
        var bar = bossBars.remove(uuid);
        if (bar != null && audience != null) audience.hideBossBar(bar);
    }

    /**
     * Milliseconds the player has left to authorize.
     *
     * @return null when there is no deadline or seconds-to-authorize is disabled
     */
    private @Nullable Long millisLeft(UUID uuid) {
        var deadline = deadlines.get(uuid);
        if (deadline == null
                || plugin.getConfiguration().get(ConfigurationKeys.SECONDS_TO_AUTHORIZE) <= 0) {
            return null;
        }
        return Math.max(0, deadline - System.currentTimeMillis());
    }

    private static String seconds(long millis) {
        return String.valueOf((millis + 999) / 1000);
    }

    private void updateBossBar(UUID uuid, P player, Audience audience, String state) {
        var left = millisLeft(uuid);
        if (left == null) {
            hideBossBar(uuid, audience);
            return;
        }
        var limit = plugin.getConfiguration().get(ConfigurationKeys.SECONDS_TO_AUTHORIZE);
        var name = plugin.getMessages().getMessage("boss-bar." + state, "%seconds%", seconds(left));
        float progress = Math.min(1f, left / (limit * 1000f));
        // Under the lock authorize() and onExit() use: a bar is never shown again after either.
        synchronized (stateLock) {
            if (!unAuthorized.containsKey(uuid) || plugin.getPlayerForUUID(uuid) != player) return;
            var bar =
                    bossBars.computeIfAbsent(
                            uuid,
                            u ->
                                    BossBar.bossBar(
                                            name,
                                            progress,
                                            BossBar.Color.YELLOW,
                                            BossBar.Overlay.PROGRESS));
            bar.name(name);
            bar.progress(progress);
            audience.showBossBar(bar);
        }
    }

    /**
     * Sends the first prompt once the player is connected to a server. On Velocity the post-login
     * event fires before the backend connection, and commands typed before that are dropped by the
     * proxy, so prompting earlier invites commands that are never executed.
     */
    private void sendInitialPrompt(UUID uuid, User user, P player, Audience audience, int attempt) {
        if (!unAuthorized.containsKey(uuid)) return;
        if (platformHandle.getPlayersServerName(player) == null
                && attempt < INITIAL_PROMPT_ATTEMPTS) {
            plugin.cancelOnExit(
                    plugin.delay(
                            () -> sendInitialPrompt(uuid, user, player, audience, attempt + 1),
                            INITIAL_PROMPT_RETRY_MILLIS),
                    player);
            return;
        }
        var dialogs = plugin.getAuthDialogs();
        boolean dialogShown = dialogs != null && dialogs.show(player, user.isRegistered(), null);
        // The first chat line is always sent: the server cannot tell whether the client really
        // displayed the dialog. The title would only sit behind the dialog.
        sendInfoMessage(state(uuid, user.isRegistered()), audience, !dialogShown);
    }

    /**
     * Whether a player currently sees a login or registration dialog instead of the chat.
     *
     * @param uuid the player's UUID
     * @return true if a dialog is open
     */
    private boolean dialogOpen(UUID uuid) {
        var dialogs = plugin.getAuthDialogs();
        return dialogs != null && dialogs.isOpen(uuid);
    }

    /** Periodically broadcasts action bar prompts to all currently unauthorized players. */
    private void broadcastActionbars() {
        boolean actionBar = plugin.getConfiguration().get(ConfigurationKeys.USE_ACTION_BAR);
        boolean bossBar = plugin.getConfiguration().get(ConfigurationKeys.USE_BOSS_BAR);
        if (!actionBar && !bossBar && bossBars.isEmpty()) return;
        unAuthorized.forEach((uuid, registered) -> {
            var player = plugin.getPlayerForUUID(uuid);
            if (player == null) return;
            var audience = platformHandle.getAudienceForPlayer(player);
            if (audience == null) return;
            boolean dialog = dialogOpen(uuid);
            // Like the other reminders, nothing is shown behind a dialog.
            if (bossBar && !dialog) {
                updateBossBar(uuid, player, audience, state(uuid, registered));
            } else {
                hideBossBar(uuid, audience);
            }
            if (actionBar && !dialog) sendActionBar(uuid, state(uuid, registered), audience);
        });
    }

    /**
     * Sends the action bar reminder for the player's current step, with %seconds% set to the time
     * left ("∞" when seconds-to-authorize is disabled).
     */
    private void sendActionBar(UUID uuid, String state, Audience audience) {
        var left = millisLeft(uuid);
        audience.sendActionBar(
                plugin.getMessages()
                        .getMessage(
                                "action-bar." + state,
                                "%seconds%",
                                left == null ? "∞" : seconds(left)));
    }

    /**
     * Sends the chat prompt and title again after the player swapped a login dialog for chat
     * commands; the action bar and boss bar resume on their own once no dialog is open.
     *
     * @param player the player who closed the dialog
     */
    public void onDialogDismissed(P player) {
        var uuid = platformHandle.getUUIDForPlayer(player);
        if (uuid == null) return;
        var registered = unAuthorized.get(uuid);
        if (registered == null || plugin.getPlayerForUUID(uuid) != player) return;
        sendInfoMessage(state(uuid, registered), platformHandle.getAudienceForPlayer(player), true);
    }

    /**
     * Sends the prompt message and title/subtitle to the unauthorized player.
     *
     * @param state what the player is asked for, see {@link #state}
     * @param audience the player's audience
     * @param title whether the title and subtitle are shown too
     */
    private void sendInfoMessage(String state, Audience audience, boolean title) {
        if (audience == null) return;
        boolean extra = state.equals("email") || state.equals("discord");
        audience.sendMessage(
                plugin.getMessages()
                        .getMessage(extra ? "prompt." + state + "-required" : "prompt." + state));
        // There is no title for the email and Discord steps.
        if (extra || !title || !plugin.getConfiguration().get(ConfigurationKeys.USE_TITLES)) {
            return;
        }
        boolean registered = state.equals("login");
        var toRefresh =
                plugin.getConfiguration()
                        .get(ConfigurationKeys.MILLISECONDS_TO_REFRESH_NOTIFICATION);
        audience.showTitle(
                Title.title(
                        plugin.getMessages()
                                .getMessage(registered ? "title.login" : "title.register"),
                        plugin.getMessages()
                                .getMessage(registered ? "subtitle.login" : "subtitle.register"),
                        Title.Times.times(
                                Duration.ofMillis(0),
                                Duration.ofMillis(toRefresh > 0 ? (long) (toRefresh * 1.1) : 10000),
                                Duration.ofMillis(0))));
    }

    /**
     * Removes the player from the unauthorized tracking map.
     *
     * @param player the player instance
     */
    public void stopTracking(P player) {
        if (player != null) {
            stopTracking(platformHandle.getUUIDForPlayer(player));
        }
    }

    /**
     * Removes the given UUID from the unauthorized tracking map.
     *
     * @param uuid the player's unique identifier
     */
    public void stopTracking(UUID uuid) {
        if (uuid != null) {
            unAuthorized.remove(uuid);
        }
    }

    /** Notifies all unauthorized players with periodic reminder messages and titles. */
    public void notifyUnauthorized() {
        unAuthorized.forEach((uuid, registered) -> {
            if (dialogOpen(uuid)) return;
            var player = plugin.getPlayerForUUID(uuid);
            if (player == null) return;
            var audience = platformHandle.getAudienceForPlayer(player);
            if (audience == null) return;
            sendInfoMessage(state(uuid, registered), audience, true);
        });
    }

    /**
     * Represents email verification metadata including associated token and player UUID.
     *
     * @param email the target email address
     * @param token the generated verification token
     * @param uuid the player unique identifier
     */
    public record EmailVerifyData(String email, String token, UUID uuid) {}

    /**
     * Initiates the two-factor authentication setup or verification process for a player,
     * registering the secret and teleporting them to a limbo server.
     *
     * @param user the user database profile
     * @param player the platform player instance
     * @param data the TOTP secret and QR/URI payload
     * @return completes with {@code true} once the player is on the limbo server, or {@code false}
     *     if the player was kicked because no limbo server was reachable
     */
    public CompletableFuture<Boolean> beginTwoFactorAuth(User user, P player, TOTPData data) {
        var uuid = platformHandle.getUUIDForPlayer(player);
        awaiting2FA.put(uuid, data.secret());
        plugin.signalAuthContext(player);

        var limbo = plugin.getServerHandler().chooseLimboServer(user, player);

        if (limbo == null) {
            awaiting2FA.remove(uuid);
            platformHandle.kick(player, plugin.getMessages().getMessage("kick.no-limbo"));
            return CompletableFuture.completedFuture(false);
        }

        return platformHandle
                .movePlayer(player, limbo)
                .handle((t, e) -> {
                    if (t != null || e != null) {
                        awaiting2FA.remove(uuid);
                        platformHandle.kick(
                                player, plugin.getMessages().getMessage("kick.no-limbo"));
                        return false;
                    }
                    return true;
                });
    }
}
