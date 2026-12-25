/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.discord;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.Nullable;
import xyz.kyngs.librelogin.api.crypto.HashedPassword;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.event.events.AuthenticatedEvent;
import xyz.kyngs.librelogin.api.event.events.WrongPasswordEvent.AuthenticationSource;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;
import xyz.kyngs.librelogin.common.config.ConfigurationKeys;
import xyz.kyngs.librelogin.common.event.events.AuthenticDiscordLinkEvent;
import xyz.kyngs.librelogin.common.event.events.AuthenticWrongPasswordEvent;
import xyz.kyngs.librelogin.common.redis.RedisPubSubHandler;
import xyz.kyngs.librelogin.common.util.GeneralUtil;
import xyz.kyngs.librelogin.common.util.RateLimiter;

/**
 * Discord integration: account linking, login approval, login alerts, password reset codes and
 * staff notices.
 *
 * <p>Only the node with {@code discord.run-bot} connects the bot. On a Redis network the other
 * proxies send their direct messages through it, and it forwards /link commands and button clicks
 * to every proxy: the one holding the code or the pending request answers.
 *
 * @param <P> the platform player type
 * @param <S> the platform server type
 */
public class DiscordManager<P, S> {

    private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final int CODE_LENGTH = 6;
    private static final long REQUEST_TIMEOUT_MILLIS = 2500;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /**
     * A login waiting for the Discord answer.
     *
     * @param uuid the account
     * @param discordId the Discord user who must answer
     * @param password the password the login was verified with
     * @param ip the address the login came from
     * @param player the session that typed the password
     */
    private record Approval(
            UUID uuid, String discordId, HashedPassword password, String ip, Object player) {}

    private final AuthenticLibreLogin<P, S> plugin;
    private final StaffWebhook webhook;
    private volatile @Nullable DiscordBot bot;
    private volatile boolean stopping;
    private volatile @Nullable Thread connectThread;
    // Link code -> account, valid for 10 minutes, and the reverse to reuse a pending code.
    private final xyz.kyngs.librelogin.common.util.RateLimiter<String> linkAttempts =
            new xyz.kyngs.librelogin.common.util.RateLimiter<>(
                    5, java.util.concurrent.TimeUnit.SECONDS);
    private final Cache<String, UUID> linkCodes =
            Caffeine.newBuilder().expireAfterWrite(10, TimeUnit.MINUTES).build();
    private final Cache<UUID, String> linkCodesByAccount =
            Caffeine.newBuilder().expireAfterWrite(10, TimeUnit.MINUTES).build();
    private final RateLimiter<UUID> approvalLimiter = new RateLimiter<>(30, TimeUnit.SECONDS);
    private final Cache<String, Approval> approvals =
            Caffeine.newBuilder().expireAfterWrite(10, TimeUnit.MINUTES).build();
    // "Not me" buttons of login alerts stay valid for a day.
    private final Cache<String, UUID> alerts =
            Caffeine.newBuilder().expireAfterWrite(1, TimeUnit.DAYS).build();
    // Requests sent to the other proxies, by request ID.
    private final Map<String, CompletableFuture<String>> requests = new ConcurrentHashMap<>();

    /**
     * Creates the manager; {@link #start()} connects the bot.
     *
     * @param plugin the plugin instance
     */
    public DiscordManager(AuthenticLibreLogin<P, S> plugin) {
        this.plugin = plugin;
        this.webhook =
                new StaffWebhook(
                        plugin.getConfiguration().get(ConfigurationKeys.DISCORD_STAFF_WEBHOOK_URL),
                        plugin.getLogger());
    }

    /** Connects the bot (when this node runs it) and listens for logins. */
    public void start() {
        var config = plugin.getConfiguration();
        plugin.getEventProvider()
                .subscribe(plugin.getEventTypes().authenticated, this::onAuthenticated);
        if (config.get(ConfigurationKeys.DISCORD_RUN_BOT)) {
            var token = config.get(ConfigurationKeys.DISCORD_TOKEN);
            if (token == null || token.isBlank()) {
                plugin.getLogger()
                        .warn("discord.enabled is on but discord.token is empty: no bot.");
            } else {
                // The login talks to Discord (it verifies the token): never on the startup thread.
                var guildId = config.get(ConfigurationKeys.DISCORD_GUILD_ID);
                var thread = new Thread(() -> connect(token.trim(), guildId), "LibreLogin-Discord");
                thread.setDaemon(true);
                connectThread = thread;
                thread.start();
                return;
            }
        } else if (plugin.getRedisService() == null) {
            plugin.getLogger()
                    .warn(
                            "discord.run-bot is off and Redis is not connected: Discord is"
                                    + " unavailable.");
        }
        warnIfRequiredButUnavailable();
    }

    private void warnIfRequiredButUnavailable() {
        if (plugin.getConfiguration().get(ConfigurationKeys.DISCORD_REQUIRE_LINK)
                && !isAvailable()) {
            plugin.getLogger()
                    .warn("discord.require-link is on but Discord is unavailable: it is skipped.");
        }
    }

    // Retries with growing waits (15 s up to 5 min) while Discord is unreachable; an invalid
    // token is final.
    private void connect(String token, String guildId) {
        long wait = 15;
        while (!stopping) {
            try {
                var started = JdaDiscordBot.start(this, token, guildId, plugin.getLogger());
                // Published before checking stop(): either this thread sees stopping or stop()
                // sees the bot, so a bot started during shutdown is always closed.
                bot = started;
                if (stopping) {
                    bot = null;
                    started.shutdown();
                }
                return;
            } catch (LinkageError | RuntimeException e) {
                if (e.getClass().getSimpleName().equals("InvalidTokenException")) {
                    plugin.getLogger()
                            .error("discord.token is not a valid bot token: no Discord bot.");
                    warnIfRequiredButUnavailable();
                    return;
                }
                if (e instanceof LinkageError) {
                    plugin.getLogger().error("Could not start the Discord bot: " + e, e);
                    return;
                }
                plugin.getLogger()
                        .warn(
                                "Could not connect the Discord bot ("
                                        + e.getMessage()
                                        + "); retrying in "
                                        + wait
                                        + " s.");
            }
            try {
                Thread.sleep(wait * 1000);
            } catch (InterruptedException interrupted) {
                return;
            }
            wait = Math.min(wait * 2, 300);
        }
    }

    /** Disconnects the bot. */
    public void stop() {
        stopping = true;
        var thread = connectThread;
        if (thread != null) thread.interrupt();
        var current = bot;
        bot = null;
        if (current != null) current.shutdown();
        requests.values().forEach(future -> future.complete(text("discord.reply-error")));
        requests.clear();
    }

    /**
     * Whether Discord messages can be sent from this node (directly or through the bot node).
     *
     * @return true if Discord is usable
     */
    public boolean isAvailable() {
        return bot != null || plugin.getRedisService() != null;
    }

    // ---------------------------------------------------------------- texts

    /**
     * Gets a Discord text from messages.conf (plain Discord markdown, not MiniMessage).
     *
     * @param key the message key
     * @param replacements placeholder and value pairs
     * @return the text
     */
    public String text(String key, String... replacements) {
        var text = plugin.getMessages().getRawMessage(key);
        if (text == null) text = key;
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            text = text.replace(replacements[i], replacements[i + 1]);
        }
        return text;
    }

    private static String nonce() {
        return GeneralUtil.generateAlphanumericText(16);
    }

    // ---------------------------------------------------------------- linking (game side)

    /**
     * Gets the code a player types with /link on Discord, reusing a pending one.
     *
     * @param uuid the account
     * @return the code
     */
    public String createLinkCode(UUID uuid) {
        var existing = linkCodesByAccount.getIfPresent(uuid);
        if (existing != null && linkCodes.getIfPresent(existing) != null) return existing;
        var code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        var value = code.toString();
        linkCodes.put(value, uuid);
        linkCodesByAccount.put(uuid, value);
        return value;
    }

    /**
     * Drops the pending /link code of an account: it must not outlive the registration it was
     * created for (the next registrant of the name gets the same offline UUID).
     *
     * @param uuid the account
     */
    // shortcut: clears only this proxy's code; on other proxies a code expires after 10 min. Send
    // it over Redis if codes ever become shared between proxies.
    public void forgetLinkCode(UUID uuid) {
        var code = linkCodesByAccount.asMap().remove(uuid);
        if (code != null) linkCodes.asMap().remove(code, uuid);
    }

    /**
     * Unlinks an account and fires the event. The caller has already checked permissions.
     *
     * @param user the account
     * @param player the player, or null if offline
     */
    public void unlink(User user, @Nullable P player) {
        var discordId = user.getDiscordId();
        if (discordId == null) return;
        user.setDiscordId(null);
        user.setDiscordTwoFactorEnabled(false);
        user.setDiscordLoginAlertsEnabled(false);
        plugin.getDatabaseProvider().updateUser(user);
        plugin.getEventProvider()
                .unsafeFire(
                        plugin.getEventTypes().discordLink,
                        new AuthenticDiscordLinkEvent<>(user, player, plugin, discordId, false));
    }

    // ---------------------------------------------------------------- bot callbacks

    /**
     * Handles /link from Discord.
     *
     * @param code the typed code
     * @param discordId the Discord user
     * @return the private answer
     */
    public CompletableFuture<String> handleLink(String code, String discordId) {
        // One attempt every few seconds per Discord account: codes cannot be guessed by brute
        // force.
        if (linkAttempts.tryAndLimit(discordId)) {
            return CompletableFuture.completedFuture(text("discord.reply-rate-limited"));
        }
        var normalized = code.trim().toUpperCase(Locale.ROOT);
        return supplyAsync(() -> linkLocal(normalized, discordId))
                .thenCompose(answer ->
                        answer != null
                                ? CompletableFuture.completedFuture(answer)
                                : request(
                                        DiscordBridgeMessage.LINK,
                                        text("discord.reply-invalid-code"),
                                        normalized,
                                        discordId));
    }

    /**
     * Handles /unlink from Discord. The database is shared, so no other proxy is involved.
     *
     * @param discordId the Discord user
     * @return the private answer
     */
    public CompletableFuture<String> handleUnlink(String discordId) {
        return supplyAsync(() -> {
            var user = findByDiscordId(discordId);
            if (user == null) return text("discord.reply-not-linked");
            unlink(user, plugin.getPlayerForUUID(user.getUuid()));
            return text("discord.reply-unlinked", "%name%", user.getLastNickname());
        });
    }

    /**
     * Handles a button click.
     *
     * @param action approve, deny or notme
     * @param nonce the request the button belongs to
     * @param discordId the Discord user who clicked
     * @return the text that replaces the message
     */
    public CompletableFuture<String> handleButton(String action, String nonce, String discordId) {
        return supplyAsync(() -> buttonLocal(action, nonce, discordId))
                .thenCompose(answer ->
                        answer != null
                                ? CompletableFuture.completedFuture(answer)
                                : request(
                                        DiscordBridgeMessage.BUTTON,
                                        text("discord.reply-expired"),
                                        action,
                                        nonce,
                                        discordId));
    }

    private static <T> CompletableFuture<T> supplyAsync(java.util.function.Supplier<T> task) {
        try {
            return CompletableFuture.supplyAsync(task, AuthenticLibreLogin.getExecutor());
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // Overloaded or shutting down: the interaction gets the error reply instead of none.
            return CompletableFuture.failedFuture(e);
        }
    }

    private @Nullable User findByDiscordId(String discordId) {
        return plugin.getDatabaseProvider().getByDiscordId(discordId);
    }

    /** Links if this node holds the code; null when the code is not known here. */
    private @Nullable String linkLocal(String code, String discordId) {
        // remove() consumes the code atomically: two /link with the same code cannot both use it.
        var uuid = linkCodes.asMap().remove(code);
        if (uuid == null) return null;
        linkCodesByAccount.asMap().remove(uuid, code);
        var other = findByDiscordId(discordId);
        if (other != null && !other.getUuid().equals(uuid)) {
            return text("discord.reply-already-linked", "%name%", other.getLastNickname());
        }
        var user = plugin.getDatabaseProvider().getByUUID(uuid);
        if (user == null) return text("discord.reply-invalid-code");
        user.setDiscordId(discordId);
        user.setDiscordLoginAlertsEnabled(
                plugin.getConfiguration().get(ConfigurationKeys.DISCORD_LOGIN_ALERTS));
        try {
            plugin.getDatabaseProvider().updateUser(user);
        } catch (RuntimeException e) {
            // Lost a race with another link of the same Discord account (unique index).
            user.setDiscordId(null);
            user.setDiscordLoginAlertsEnabled(false);
            var winner = findByDiscordId(discordId);
            if (winner != null) {
                return text("discord.reply-already-linked", "%name%", winner.getLastNickname());
            }
            throw e;
        }
        var player = plugin.getPlayerForUUID(uuid);
        plugin.getEventProvider()
                .unsafeFire(
                        plugin.getEventTypes().discordLink,
                        new AuthenticDiscordLinkEvent<>(user, player, plugin, discordId, true));
        if (player != null) {
            var audience = plugin.getPlatformHandle().getAudienceForPlayer(player);
            if (audience != null) {
                audience.sendMessage(plugin.getMessages().getMessage("discord.linked"));
            }
            // Finishes a login that was waiting for the link (discord.require-link).
            plugin.getAuthorizationProvider().completeDiscord(user, player);
        }
        return text("discord.reply-linked", "%name%", user.getLastNickname());
    }

    /** Handles the click if this node holds the request; null when it is not known here. */
    private @Nullable String buttonLocal(String action, String nonce, String discordId) {
        switch (action) {
            case "approve", "deny" -> {
                var approval = approvals.getIfPresent(nonce);
                if (approval == null) return null;
                if (!approval.discordId().equals(discordId)) return text("discord.reply-expired");
                // Consumed once: a double click or Approve + Deny cannot both act.
                if (!approvals.asMap().remove(nonce, approval))
                    return text("discord.reply-expired");
                var player = plugin.getPlayerForUUID(approval.uuid());
                // Only the session that typed the password, not a later one with the same UUID.
                if (player == null
                        || player != approval.player()
                        || !Objects.equals(plugin.getPlatformHandle().getIP(player), approval.ip())
                        || plugin.getAuthorizationProvider().isAuthorized(player)) {
                    return text("discord.reply-expired");
                }
                var user = plugin.getDatabaseProvider().getByUUID(approval.uuid());
                if (user == null) return text("discord.reply-expired");
                if (action.equals("approve")) {
                    // Changed since the login: the owner may have locked out whoever knew the old
                    // password.
                    if (!discordId.equals(user.getDiscordId())
                            || !approval.password().equals(user.getHashedPassword())) {
                        return text("discord.reply-expired");
                    }
                    var audience = plugin.getPlatformHandle().getAudienceForPlayer(player);
                    if (audience != null) {
                        audience.sendMessage(plugin.getMessages().getMessage("discord.approved"));
                    }
                    plugin.getAuthorizationProvider()
                            .authorize(user, player, AuthenticatedEvent.AuthenticationReason.LOGIN);
                    return text("discord.reply-approved");
                }
                // A denied login counts as a wrong 2FA code (lockout after too many).
                plugin.getEventProvider()
                        .unsafeFire(
                                plugin.getEventTypes().wrongPassword,
                                new AuthenticWrongPasswordEvent<>(
                                        user, player, plugin, AuthenticationSource.TOTP));
                plugin.getPlatformHandle()
                        .kick(player, plugin.getMessages().getMessage("discord.denied-kick"));
                webhook.send(text("discord.webhook-denied", "%name%", user.getLastNickname()));
                return text("discord.reply-denied");
            }
            case "notme" -> {
                var uuid = alerts.asMap().remove(nonce);
                if (uuid == null) return null;
                var user = plugin.getDatabaseProvider().getByUUID(uuid);
                if (user == null || !discordId.equals(user.getDiscordId())) {
                    return text("discord.reply-expired");
                }
                // Ends the session everywhere and forgets the remembered address.
                user.setLastAuthentication(null);
                user.setIp(null);
                plugin.getDatabaseProvider().updateUser(user);
                var player = plugin.getPlayerForUUID(uuid);
                if (player != null) {
                    plugin.getPlatformHandle()
                            .kick(player, plugin.getMessages().getMessage("discord.not-me-kick"));
                }
                var redis = plugin.getRedisService();
                var pubSub = redis == null ? null : redis.getPubSubHandler();
                if (pubSub != null) {
                    pubSub.publishRemoteKick(
                            uuid, RedisPubSubHandler.MESSAGE_KEY_PREFIX + "discord.not-me-kick");
                }
                webhook.send(text("discord.webhook-not-me", "%name%", user.getLastNickname()));
                return text("discord.reply-not-me");
            }
            default -> {
                return null;
            }
        }
    }

    // ---------------------------------------------------------------- game-side requests

    /**
     * Whether a request was sent to this account in the last 30 seconds. When false, the caller
     * must send one: the wait starts now.
     *
     * @param uuid the account
     * @return true if no new request may be sent yet
     */
    public boolean isApprovalLimited(UUID uuid) {
        return approvalLimiter.tryAndLimit(uuid);
    }

    /**
     * Whether a request of this session is still waiting for its answer.
     *
     * @param uuid the account
     * @param player the session
     * @return true if it can still be approved
     */
    public boolean hasPendingApproval(UUID uuid, P player) {
        return approvals.asMap().values().stream()
                .anyMatch(approval -> approval.uuid().equals(uuid) && approval.player() == player);
    }

    /**
     * Sends a login approval request to the linked Discord account.
     *
     * @param user the account (with the password already verified)
     * @param player the player
     * @return completes with true if the message was delivered
     */
    public CompletableFuture<Boolean> requestApproval(User user, P player) {
        var uuid = user.getUuid();
        // A new login replaces a pending one.
        approvals.asMap().values().removeIf(approval -> approval.uuid().equals(uuid));
        var nonce = nonce();
        var ip = plugin.getPlatformHandle().getIP(player);
        approvals.put(
                nonce,
                new Approval(uuid, user.getDiscordId(), user.getHashedPassword(), ip, player));
        var message =
                text(
                        "discord.approval-request",
                        "%name%",
                        user.getLastNickname(),
                        "%ip%",
                        shownIp(ip),
                        "%date%",
                        DATE.format(LocalDateTime.now()));
        var buttons =
                List.of(
                        new DiscordBot.Button(
                                JdaDiscordBot.BUTTON_PREFIX + "approve:" + nonce,
                                text("discord.button-approve"),
                                false),
                        new DiscordBot.Button(
                                JdaDiscordBot.BUTTON_PREFIX + "deny:" + nonce,
                                text("discord.button-deny"),
                                true));
        return sendDirectMessage(user.getDiscordId(), message, buttons)
                .thenApply(sent -> {
                    if (!sent) {
                        approvals.invalidate(nonce);
                        return false;
                    }
                    var timeout =
                            plugin.getConfiguration()
                                    .get(ConfigurationKeys.DISCORD_APPROVAL_TIMEOUT_SECONDS);
                    plugin.delay(
                            () -> {
                                var expired = approvals.asMap().remove(nonce);
                                if (expired == null) return;
                                var current = plugin.getPlayerForUUID(uuid);
                                // Only the session that asked for approval is kicked.
                                if (current != null
                                        && current == expired.player()
                                        && !plugin.getAuthorizationProvider()
                                                .isAuthorized(current)) {
                                    plugin.getPlatformHandle()
                                            .kick(
                                                    current,
                                                    plugin.getMessages()
                                                            .getMessage(
                                                                    "discord.approval-timeout"));
                                }
                            },
                            timeout * 1000L);
                    return true;
                });
    }

    /**
     * Withdraws the pending approval request of a session (the message was not delivered in time).
     *
     * @param uuid the account
     * @param player the session that asked for it
     */
    public void cancelApproval(UUID uuid, P player) {
        approvals
                .asMap()
                .values()
                .removeIf(approval -> approval.uuid().equals(uuid) && approval.player() == player);
    }

    /**
     * Sends a password reset code to the linked Discord account.
     *
     * @param user the account
     * @param token the reset code
     * @return completes with true if the message was delivered
     */
    public CompletableFuture<Boolean> sendResetCode(User user, String token) {
        if (user.getDiscordId() == null) return CompletableFuture.completedFuture(false);
        return sendDirectMessage(
                user.getDiscordId(),
                text("discord.reset-code", "%name%", user.getLastNickname(), "%code%", token),
                List.of());
    }

    /**
     * Sends a notice to the staff webhook.
     *
     * @param key the message key
     * @param replacements placeholder and value pairs
     */
    public void notifyStaff(String key, String... replacements) {
        webhook.send(text(key, replacements));
    }

    private void onAuthenticated(AuthenticatedEvent<P, S> event) {
        var user = event.getUser();
        if (user == null) return;
        if (event.getReason() == AuthenticatedEvent.AuthenticationReason.REGISTER) {
            if (plugin.getConfiguration()
                    .get(ConfigurationKeys.DISCORD_STAFF_WEBHOOK_REGISTRATIONS)) {
                webhook.send(text("discord.webhook-registered", "%name%", user.getLastNickname()));
            }
            return;
        }
        if (user.getDiscordId() == null || !user.isDiscordLoginAlertsEnabled()) return;
        var nonce = nonce();
        alerts.put(nonce, user.getUuid());
        var player = event.getPlayer();
        var ip = player == null ? null : plugin.getPlatformHandle().getIP(player);
        var message =
                text(
                        "discord.login-alert",
                        "%name%",
                        user.getLastNickname(),
                        "%ip%",
                        shownIp(ip),
                        "%date%",
                        DATE.format(LocalDateTime.now()));
        sendDirectMessage(
                user.getDiscordId(),
                message,
                List.of(
                        new DiscordBot.Button(
                                JdaDiscordBot.BUTTON_PREFIX + "notme:" + nonce,
                                text("discord.button-not-me"),
                                true)));
    }

    /** The address is shown only when addresses are stored in clear. */
    private String shownIp(@Nullable String ip) {
        boolean plain =
                !"HASHED"
                        .equalsIgnoreCase(
                                plugin.getConfiguration().get(ConfigurationKeys.IP_STORAGE_MODE));
        return plain && ip != null ? ip : text("discord.ip-hidden");
    }

    private CompletableFuture<Boolean> sendDirectMessage(
            String discordId, String text, List<DiscordBot.Button> buttons) {
        var current = bot;
        if (current != null) return current.sendDirectMessage(discordId, text, buttons);
        var args = new ArrayList<String>();
        args.add(discordId);
        args.add(text);
        for (var button : buttons) {
            args.add(button.id());
            args.add(button.label());
            args.add(button.danger() ? "1" : "0");
        }
        return request(DiscordBridgeMessage.DM, "0", args.toArray(String[]::new))
                .thenApply("1"::equals);
    }

    // ---------------------------------------------------------------- Redis bridge

    private CompletableFuture<String> request(String kind, String fallback, String... args) {
        var redis = plugin.getRedisService();
        var pubSub = redis == null ? null : redis.getPubSubHandler();
        if (pubSub == null) return CompletableFuture.completedFuture(fallback);
        var id = nonce();
        var future = new CompletableFuture<String>();
        requests.put(id, future);
        pubSub.publishDiscord(
                new DiscordBridgeMessage(kind, id, redis.getServerId(), List.of(args)).encode());
        return future.completeOnTimeout(fallback, REQUEST_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
                .whenComplete((result, error) -> requests.remove(id));
    }

    /**
     * Handles a Discord message from another proxy.
     *
     * @param encoded the encoded {@link DiscordBridgeMessage}
     */
    public void onBridgeMessage(String encoded) {
        var message = DiscordBridgeMessage.decode(encoded);
        var redis = plugin.getRedisService();
        if (message == null || redis == null || redis.getServerId().equals(message.origin())) {
            return;
        }
        var args = message.args();
        switch (message.kind()) {
            case DiscordBridgeMessage.REPLY -> {
                var future = requests.get(message.requestId());
                if (future != null && !args.isEmpty()) future.complete(args.get(0));
            }
            case DiscordBridgeMessage.LINK -> {
                if (args.size() == 2) {
                    supplyAsync(() -> linkLocal(args.get(0), args.get(1)))
                            .thenAccept(result -> reply(message, result));
                }
            }
            case DiscordBridgeMessage.BUTTON -> {
                if (args.size() == 3) {
                    supplyAsync(() -> buttonLocal(args.get(0), args.get(1), args.get(2)))
                            .thenAccept(result -> reply(message, result));
                }
            }
            case DiscordBridgeMessage.DM -> {
                var current = bot;
                if (current == null || args.size() < 2) return;
                var buttons = new ArrayList<DiscordBot.Button>();
                for (int i = 2; i + 2 < args.size(); i += 3) {
                    buttons.add(
                            new DiscordBot.Button(
                                    args.get(i), args.get(i + 1), "1".equals(args.get(i + 2))));
                }
                current.sendDirectMessage(args.get(0), args.get(1), buttons)
                        .thenAccept(sent -> reply(message, sent ? "1" : "0"));
            }
            default -> {}
        }
    }

    private void reply(DiscordBridgeMessage request, @Nullable String result) {
        var redis = plugin.getRedisService();
        var pubSub = redis == null ? null : redis.getPubSubHandler();
        if (result == null || pubSub == null) return;
        pubSub.publishDiscord(
                new DiscordBridgeMessage(
                                DiscordBridgeMessage.REPLY,
                                request.requestId(),
                                redis.getServerId(),
                                List.of(result))
                        .encode());
    }
}
