/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.common.TestPlugin;
import xyz.kyngs.librelogin.common.command.commands.authorization.LoginCommand;
import xyz.kyngs.librelogin.common.command.commands.discord.DiscordCommand;
import xyz.kyngs.librelogin.common.util.PlatformAudience;

/** Login approval and linking, with a bot that only records what it is asked to send. */
class DiscordApprovalTest {

    private static final String DISCORD_ID = "1234";

    @TempDir Path folder;
    private TestPlugin plugin;
    private DiscordManager<TestPlugin.Player, String> discord;
    private final List<List<DiscordBot.Button>> sent = new ArrayList<>();

    @BeforeEach
    void start() throws Exception {
        plugin = new TestPlugin(folder);
        plugin.database.validateSchema();
        discord = new DiscordManager<>(plugin);
        var bot = DiscordManager.class.getDeclaredField("bot");
        bot.setAccessible(true);
        bot.set(
                discord,
                new DiscordBot() {
                    @Override
                    public CompletableFuture<Boolean> sendDirectMessage(
                            String discordId, String text, List<Button> buttons) {
                        sent.add(buttons);
                        return CompletableFuture.completedFuture(true);
                    }

                    @Override
                    public void shutdown() {}
                });
        plugin.setDiscordManager(discord);
    }

    @AfterEach
    void stop() throws Exception {
        plugin.close();
    }

    private User linkedAccount() {
        var user = plugin.account("Steve", null, "password1");
        user.setDiscordId(DISCORD_ID);
        user.setDiscordTwoFactorEnabled(true);
        plugin.database.updateUser(user);
        return user;
    }

    private void login(TestPlugin.Player player) {
        PlatformAudience audience = () -> player;
        // The command always ends with a message: approval sent, or the reason of the refusal.
        assertThrows(
                CompletionException.class,
                () ->
                        new LoginCommand<>(plugin)
                                .onLogin(audience, "password1", null)
                                .toCompletableFuture()
                                .join());
    }

    private String approve(int request) {
        var nonce = sent.get(request).get(0).id();
        return discord.handleButton(
                        "approve", nonce.substring(nonce.lastIndexOf(':') + 1), DISCORD_ID)
                .join();
    }

    @Test
    void repeatedLoginsSendOneRequestThatStaysValid() {
        var player = plugin.join(linkedAccount());
        plugin.getAuthorizationProvider()
                .startTracking(plugin.database.getByUUID(player.uuid()), player);
        login(player);
        login(player);
        assertEquals(1, sent.size());

        assertEquals(discord.text("discord.reply-approved"), approve(0));
        assertTrue(plugin.getAuthorizationProvider().isAuthorized(player));
    }

    @Test
    void approvalAfterAPasswordChangeIsRefused() {
        var user = linkedAccount();
        var player = plugin.join(user);
        plugin.getAuthorizationProvider().startTracking(user, player);
        login(player);

        var changed = plugin.getDefaultCryptoProvider().createHash("password2");
        user = plugin.database.getByUUID(user.getUuid());
        user.setHashedPassword(changed);
        plugin.database.updateUser(user);

        assertEquals(discord.text("discord.reply-expired"), approve(0));
        assertFalse(plugin.getAuthorizationProvider().isAuthorized(player));
        plugin.database.invalidateAllUsers();
        assertEquals(changed, plugin.database.getByUUID(user.getUuid()).getHashedPassword());
    }

    @Test
    void linkingFromAnOpenSessionNeedsThePassword() {
        var player = plugin.join(plugin.account("Steve", null, "password1"));
        plugin.getAuthorizationProvider().markAuthorized(player.uuid());
        assertThrows(CompletionException.class, () -> link(player, null));
        assertThrows(CompletionException.class, () -> link(player, "wrong"));
        link(player, "password1");

        // Premium accounts without a password have nothing to type.
        var premium = plugin.join(plugin.account("Alex", UUID.randomUUID(), null));
        plugin.getAuthorizationProvider().markAuthorized(premium.uuid());
        link(premium, null);
    }

    private void link(TestPlugin.Player player, String password) {
        PlatformAudience audience = () -> player;
        new DiscordCommand<>(plugin).onLink(audience, password).toCompletableFuture().join();
    }
}
