/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.discord;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.requests.GatewayIntent;
import xyz.kyngs.librelogin.api.Logger;

/**
 * The Discord bot, built on JDA. The only class that uses JDA types: it is loaded only when this
 * node runs the bot.
 *
 * <p>Slash commands: {@code /link <code>} and {@code /unlink}. Buttons carry the custom ID {@code
 * ll:<action>:<nonce>}; the answer replaces the message text and removes the buttons.
 */
final class JdaDiscordBot extends ListenerAdapter implements DiscordBot {

    static final String BUTTON_PREFIX = "ll:";

    private final DiscordManager<?, ?> manager;
    private final String guildId;
    private final Logger logger;
    private final JDA jda;

    private JdaDiscordBot(
            DiscordManager<?, ?> manager, String token, String guildId, Logger logger) {
        this.manager = manager;
        this.guildId = guildId == null ? "" : guildId.trim();
        this.logger = logger;
        // No intents: commands and buttons work without privileged intents or message content.
        this.jda =
                JDABuilder.createLight(token, EnumSet.noneOf(GatewayIntent.class))
                        .addEventListeners(this)
                        .setEnableShutdownHook(false)
                        .build();
    }

    /**
     * Logs the bot in. The login completes in the background.
     *
     * @param manager the plugin side
     * @param token the bot token
     * @param guildId the server to register the commands in, blank for global commands
     * @param logger the plugin logger
     * @return the bot
     */
    static JdaDiscordBot start(
            DiscordManager<?, ?> manager, String token, String guildId, Logger logger) {
        return new JdaDiscordBot(manager, token, guildId, logger);
    }

    @Override
    public void onReady(ReadyEvent event) {
        // Discord limits: 100 characters for descriptions, 80 for button labels.
        var link =
                Commands.slash("link", fit(manager.text("discord.command-link"), 100))
                        .addOption(
                                OptionType.STRING,
                                "code",
                                fit(manager.text("discord.command-link-code"), 100),
                                true);
        var unlink = Commands.slash("unlink", fit(manager.text("discord.command-unlink"), 100));
        boolean numeric = !guildId.isEmpty() && guildId.chars().allMatch(Character::isDigit);
        if (!guildId.isEmpty() && !numeric) {
            logger.warn(
                    "discord.guild-id must be a numeric server ID; registering global commands.");
        }
        var guild = numeric ? jda.getGuildById(guildId) : null;
        if (numeric && guild == null) {
            logger.warn(
                    "discord.guild-id "
                            + guildId
                            + " is not a server the bot is in; registering global commands.");
        }
        var update = guild != null ? guild.updateCommands() : jda.updateCommands();
        update.addCommands(link, unlink)
                .queue(
                        ok -> logger.info("Discord bot ready as " + jda.getSelfUser().getName()),
                        error ->
                                logger.warn(
                                        "Could not register the Discord commands: "
                                                + error.getMessage()));
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        var discordId = event.getUser().getId();
        CompletableFuture<String> answer;
        switch (event.getName()) {
            case "link" -> {
                var option = event.getOption("code");
                answer = manager.handleLink(option == null ? "" : option.getAsString(), discordId);
            }
            case "unlink" -> answer = manager.handleUnlink(discordId);
            default -> {
                return;
            }
        }
        // Answers are private and may need the database or another proxy: defer first.
        event.deferReply(true).queue();
        answer.whenComplete((text, error) ->
                event.getHook()
                        .sendMessage(error == null ? text : manager.text("discord.reply-error"))
                        .queue());
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        var id = event.getComponentId();
        if (!id.startsWith(BUTTON_PREFIX)) return;
        var parts = id.substring(BUTTON_PREFIX.length()).split(":", 2);
        if (parts.length != 2) return;
        event.deferEdit().queue();
        manager.handleButton(parts[0], parts[1], event.getUser().getId())
                .whenComplete((text, error) ->
                        event.getHook()
                                .editOriginal(
                                        error == null ? text : manager.text("discord.reply-error"))
                                .setComponents()
                                .queue());
    }

    @Override
    public CompletableFuture<Boolean> sendDirectMessage(
            String discordId, String text, List<Button> buttons) {
        var result = new CompletableFuture<Boolean>();
        try {
            var components = new ArrayList<net.dv8tion.jda.api.components.buttons.Button>();
            for (var button : buttons) {
                components.add(
                        button.danger()
                                ? net.dv8tion.jda.api.components.buttons.Button.danger(
                                        button.id(), fit(button.label(), 80))
                                : net.dv8tion.jda.api.components.buttons.Button.success(
                                        button.id(), fit(button.label(), 80)));
            }
            jda.openPrivateChannelById(discordId)
                    .flatMap(channel -> {
                        var message = channel.sendMessage(text);
                        return components.isEmpty()
                                ? message
                                : message.setComponents(ActionRow.of(components));
                    })
                    .queue(
                            ok -> result.complete(true),
                            error -> {
                                logger.debug(
                                        "Could not send a Discord message to "
                                                + discordId
                                                + ": "
                                                + error.getMessage());
                                result.complete(false);
                            });
        } catch (RuntimeException e) {
            // Invalid ID, or the bot is not connected.
            result.complete(false);
        }
        return result;
    }

    // Shortens a configured text to a Discord limit instead of letting JDA reject it.
    private String fit(String text, int max) {
        if (text == null || text.isEmpty()) return "-";
        if (text.length() <= max) return text;
        logger.warn(
                "A Discord text is longer than " + max + " characters and was shortened: " + text);
        return text.substring(0, max - 1) + "\u2026";
    }

    @Override
    public void shutdown() {
        jda.shutdown();
        try {
            if (!jda.awaitShutdown(Duration.ofSeconds(5))) jda.shutdownNow();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            jda.shutdownNow();
        }
    }
}
