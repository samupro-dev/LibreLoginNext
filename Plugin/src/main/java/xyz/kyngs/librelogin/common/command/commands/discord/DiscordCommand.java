/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.command.commands.discord;

import co.aikar.commands.annotation.CommandAlias;
import co.aikar.commands.annotation.CommandCompletion;
import co.aikar.commands.annotation.CommandPermission;
import co.aikar.commands.annotation.Default;
import co.aikar.commands.annotation.Optional;
import co.aikar.commands.annotation.Single;
import co.aikar.commands.annotation.Subcommand;
import co.aikar.commands.annotation.Syntax;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import xyz.kyngs.librelogin.api.event.events.WrongPasswordEvent.AuthenticationSource;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;
import xyz.kyngs.librelogin.common.command.Command;
import xyz.kyngs.librelogin.common.command.InvalidCommandArgument;
import xyz.kyngs.librelogin.common.config.ConfigurationKeys;
import xyz.kyngs.librelogin.common.discord.DiscordManager;
import xyz.kyngs.librelogin.common.util.RateLimiter;
import xyz.kyngs.librelogin.lib.adventure.audience.Audience;
import xyz.kyngs.librelogin.lib.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * /auth: link status, linking, unlinking, Discord login approval, login alerts and password reset
 * codes sent on Discord.
 *
 * @param <P> the platform player type
 */
@CommandAlias("auth")
@CommandPermission("librelogin.command.auth")
public class DiscordCommand<P> extends Command<P> {

    // Reset codes: one per account per minute, like /email reset.
    private final RateLimiter<UUID> resetLimiter = new RateLimiter<>(1, TimeUnit.MINUTES);

    /**
     * Creates the command.
     *
     * @param plugin the plugin instance
     */
    public DiscordCommand(AuthenticLibreLogin<P, ?> plugin) {
        super(plugin);
    }

    private DiscordManager<?, ?> discord() {
        var discord = plugin.getDiscordManager();
        if (discord == null || !discord.isAvailable()) {
            throw new InvalidCommandArgument(getMessage("discord.unavailable"));
        }
        return discord;
    }

    // Placeholder values are inserted as plain text, so the MiniMessage tags are dropped here.
    private String text(String key) {
        return PlainTextComponentSerializer.plainText().serialize(getMessage(key));
    }

    private String enabled(boolean value) {
        return text(value ? "info.value-enabled" : "info.value-disabled");
    }

    /**
     * Shows whether a Discord account is linked and which features are on.
     *
     * @param sender the player
     * @return a completion stage representing execution
     */
    @Default
    public CompletionStage<Void> onStatus(Audience sender) {
        return runAsync(() -> {
            var player = getPlayer(sender);
            checkAuthorized(player);
            var user = getUser(player);
            sender.sendMessage(
                    getMessage(
                            "discord.status",
                            "%status%",
                            text(
                                    user.getDiscordId() != null
                                            ? "discord.status-linked"
                                            : "discord.status-not-linked"),
                            "%2fa%",
                            enabled(user.isDiscordTwoFactorEnabled()),
                            "%alerts%",
                            enabled(user.isDiscordLoginAlertsEnabled())));
        });
    }

    /**
     * Shows the code to type with /link on Discord. Also works while a link is required to play.
     *
     * @param sender the player
     * @param password the account password: a linked Discord account can reset it. Not asked while
     *     a required link is awaited (the account was just proven) and to accounts without one
     * @return a completion stage representing execution
     */
    @Subcommand("link")
    @Syntax("{@@syntax.discord-link}")
    @CommandCompletion("%autocomplete.discord-link")
    public CompletionStage<Void> onLink(Audience sender, @Single @Optional String password) {
        return runAsync(() -> {
            var player = getPlayer(sender);
            boolean awaiting = getAuthorizationProvider().isAwaitingDiscord(player);
            if (!awaiting) checkAuthorized(player);
            var user = getUser(player);
            if (user.getDiscordId() != null) {
                throw new InvalidCommandArgument(getMessage("discord.already-linked"));
            }
            var discord = discord();
            if (!awaiting && user.isRegistered()) {
                if (password == null) {
                    throw new co.aikar.commands.InvalidCommandArgument(true);
                }
                checkPassword(user, player, password, AuthenticationSource.TFA_DISABLE);
            }
            var code = discord.createLinkCode(user.getUuid());
            sender.sendMessage(getMessage("discord.link-code", "%code%", code));
        });
    }

    /**
     * Unlinks the Discord account.
     *
     * @param sender the player
     * @param password the account password
     * @return a completion stage representing execution
     */
    @Subcommand("unlink")
    @Syntax("{@@syntax.discord-unlink}")
    @CommandCompletion("%autocomplete.discord-unlink")
    public CompletionStage<Void> onUnlink(Audience sender, @Single String password) {
        return runAsync(() -> {
            var player = getPlayer(sender);
            checkAuthorized(player);
            var user = getUser(player);
            if (user.getDiscordId() == null) {
                throw new InvalidCommandArgument(getMessage("discord.not-linked"));
            }
            checkPassword(user, player, password, AuthenticationSource.TFA_DISABLE);
            plugin.getDiscordManager().unlink(user, player);
            sender.sendMessage(getMessage("discord.unlinked"));
        });
    }

    /**
     * Turns Discord login approval on or off.
     *
     * @param sender the player
     * @param state on or off
     * @param password the account password
     * @return a completion stage representing execution
     */
    @Subcommand("2fa")
    @Syntax("{@@syntax.discord-2fa}")
    @CommandCompletion("%autocomplete.discord-2fa")
    public CompletionStage<Void> onTwoFactor(
            Audience sender, @Single String state, @Single String password) {
        return runAsync(() -> {
            var player = getPlayer(sender);
            checkAuthorized(player);
            if (!plugin.getConfiguration().get(ConfigurationKeys.DISCORD_TWO_FACTOR)) {
                throw new InvalidCommandArgument(getMessage("error.command-disabled"));
            }
            boolean enable = parseState(state);
            var user = getUser(player);
            if (user.getDiscordId() == null) {
                throw new InvalidCommandArgument(getMessage("discord.not-linked"));
            }
            checkPassword(user, player, password, AuthenticationSource.TFA_DISABLE);
            user.setDiscordTwoFactorEnabled(enable);
            getDatabaseProvider().updateUser(user);
            sender.sendMessage(getMessage(enable ? "discord.2fa-enabled" : "discord.2fa-disabled"));
        });
    }

    /**
     * Turns the Discord login alerts on or off.
     *
     * @param sender the player
     * @param state on or off
     * @return a completion stage representing execution
     */
    @Subcommand("alerts")
    @Syntax("{@@syntax.discord-alerts}")
    @CommandCompletion("%autocomplete.discord-alerts")
    public CompletionStage<Void> onAlerts(Audience sender, @Single String state) {
        return runAsync(() -> {
            var player = getPlayer(sender);
            checkAuthorized(player);
            boolean enable = parseState(state);
            var user = getUser(player);
            if (user.getDiscordId() == null) {
                throw new InvalidCommandArgument(getMessage("discord.not-linked"));
            }
            user.setDiscordLoginAlertsEnabled(enable);
            getDatabaseProvider().updateUser(user);
            sender.sendMessage(
                    getMessage(enable ? "discord.alerts-enabled" : "discord.alerts-disabled"));
        });
    }

    /**
     * Sends a password reset code to the linked Discord account. Works before login.
     *
     * @param sender the player
     * @return a completion stage representing execution
     */
    @Subcommand("reset")
    public CompletionStage<Void> onReset(Audience sender) {
        return runAsyncThen(() -> {
            var player = getPlayer(sender);
            var user = getUser(player);
            if (resetLimiter.tryAndLimit(user.getUuid())) {
                throw new InvalidCommandArgument(getMessage("error.mail-throttle"));
            }
            return sendResetCodeOnDiscord(sender, user);
        });
    }

    /**
     * Sets a new password with the code received on Discord (or by email).
     *
     * @param sender the player
     * @param token the code
     * @param password the new password
     * @param passwordRepeat the repeated new password
     * @return a completion stage representing execution
     */
    @Subcommand("reset confirm")
    @Syntax("{@@syntax.discord-reset-confirm}")
    @CommandCompletion("%autocomplete.discord-reset-confirm")
    public CompletionStage<Void> onConfirmReset(
            Audience sender,
            @Single String token,
            @Single String password,
            @Single String passwordRepeat) {
        return runAsync(() -> {
            var player = getPlayer(sender);
            var user = getUser(player);
            confirmPasswordReset(sender, player, user, token, password, passwordRepeat);
        });
    }

    private boolean parseState(String state) {
        return switch (state.toLowerCase(Locale.ROOT)) {
            case "on", "true", "enable" -> true;
            case "off", "false", "disable" -> false;
            default -> throw new co.aikar.commands.InvalidCommandArgument(true);
        };
    }
}
