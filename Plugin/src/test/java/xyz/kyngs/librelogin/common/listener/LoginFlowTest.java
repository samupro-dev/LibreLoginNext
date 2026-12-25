/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.event.events.AuthenticatedEvent.AuthenticationReason;
import xyz.kyngs.librelogin.api.event.events.WrongPasswordEvent.AuthenticationSource;
import xyz.kyngs.librelogin.api.premium.PremiumUser;
import xyz.kyngs.librelogin.common.TestPlugin;
import xyz.kyngs.librelogin.common.command.InvalidCommandArgument;
import xyz.kyngs.librelogin.common.command.commands.authorization.ChangePasswordCommand;
import xyz.kyngs.librelogin.common.config.ConfigurationKeys;
import xyz.kyngs.librelogin.common.event.events.AuthenticAuthenticatedEvent;
import xyz.kyngs.librelogin.common.event.events.AuthenticWrongPasswordEvent;
import xyz.kyngs.librelogin.common.server.AuthenticServerHandler;
import xyz.kyngs.librelogin.common.util.PlatformAudience;

/** Who may enter which account, on the real listeners and a real SQLite database. */
class LoginFlowTest {

    private static final UUID OLD_OWNER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID NEW_OWNER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final InetAddress LOCAL = InetAddress.getLoopbackAddress();

    @TempDir Path folder;
    private TestPlugin plugin;
    private boolean sessionVerified;
    private AuthenticListeners<TestPlugin, TestPlugin.Player, String> listeners;

    @BeforeEach
    void start() throws Exception {
        plugin = new TestPlugin(folder);
        plugin.database.validateSchema();
        listeners =
                new AuthenticListeners<>(plugin) {
                    @Override
                    protected boolean isSessionVerified(TestPlugin.Player player) {
                        return sessionVerified;
                    }
                };
    }

    @AfterEach
    void stop() throws Exception {
        plugin.close();
    }

    @Test
    void newOwnerOfAPremiumNameDoesNotEnterTheOldAccount() {
        plugin.account("Steve", OLD_OWNER, null);
        plugin.mojang.put("Steve", new PremiumUser(NEW_OWNER, "Steve", true));

        assertEquals(PreLoginState.DENIED, listeners.onPreLogin("Steve", LOCAL).state());

        // The owner itself still logs in automatically.
        plugin.mojang.put("Steve", new PremiumUser(OLD_OWNER, "Steve", true));
        assertEquals(PreLoginState.FORCE_ONLINE, listeners.onPreLogin("Steve", LOCAL).state());
    }

    @Test
    void useOfflineNeverOpensAPremiumAccountToOfflineClients() {
        plugin.set(ConfigurationKeys.PROFILE_CONFLICT_RESOLUTION_STRATEGY, "USE_OFFLINE");
        plugin.account("Renamed", NEW_OWNER, null);
        plugin.account("Steve", OLD_OWNER, null);
        plugin.account("Alex", null, "password1");
        plugin.mojang.put("Steve", new PremiumUser(NEW_OWNER, "Steve", true));
        plugin.mojang.put("Alex", new PremiumUser(NEW_OWNER, "Alex", true));

        assertEquals(PreLoginState.DENIED, listeners.onPreLogin("Steve", LOCAL).state());
        assertEquals(PreLoginState.FORCE_OFFLINE, listeners.onPreLogin("Alex", LOCAL).state());
    }

    @Test
    void aPremiumAccountNeedsAConnectionVerifiedByMojang() {
        var user = plugin.account("Steve", OLD_OWNER, null);
        var player = plugin.join(user);

        listeners.onPostLogin(player, user);
        assertFalse(plugin.getAuthorizationProvider().isAuthorized(player));
        assertEquals(1, plugin.kicks.size());

        sessionVerified = true;
        listeners.onPostLogin(player, user);
        assertTrue(plugin.getAuthorizationProvider().isAuthorized(player));
        assertEquals(1, plugin.kicks.size());
    }

    @Test
    void serverChoiceEventsCarryThePlayer() {
        plugin.servers.addAll(List.of("limbo", "lobby"));
        plugin.set(ConfigurationKeys.LIMBO, List.of("limbo"));
        plugin.getConfiguration().getHelper().set("lobby.root", List.of("lobby"));
        var handler = new AuthenticServerHandler<>(plugin);
        plugin.setServerHandler(handler);
        try {
            var seen = new ArrayList<TestPlugin.Player>();
            plugin.getEventProvider()
                    .subscribe(
                            plugin.getEventTypes().limboServerChoose,
                            event -> seen.add(event.getPlayer()));
            var user = plugin.account("Steve", null, "password1");
            var player = plugin.join(user);
            assertEquals("limbo", listeners.chooseServer(player, "127.0.0.1", user).value());
            assertEquals(List.of(player), seen);
        } finally {
            handler.shutdown();
        }
    }

    @Test
    void aResumedSessionKeepsTheLockout() {
        plugin.set(ConfigurationKeys.MAX_LOGIN_ATTEMPTS, 1);
        var user = plugin.account("Steve", null, "password1");
        var player = plugin.join(user);
        wrongPassword(user, player);
        var tries = plugin.getLoginTryListener();
        assertTrue(tries.remainingLockoutSeconds(user.getUuid()) > 0);

        authenticated(user, player, AuthenticationReason.SESSION);
        assertTrue(tries.remainingLockoutSeconds(user.getUuid()) > 0);
        authenticated(user, player, AuthenticationReason.LOGIN);
        assertEquals(0, tries.remainingLockoutSeconds(user.getUuid()));
    }

    @Test
    void aLockedAccountCannotTestPasswordsWithOtherCommands() {
        plugin.set(ConfigurationKeys.MAX_LOGIN_ATTEMPTS, 1);
        var user = plugin.account("Steve", null, "password1");
        var player = plugin.join(user);
        plugin.getAuthorizationProvider().markAuthorized(user.getUuid());
        wrongPassword(user, player);

        var refused =
                assertThrows(
                        CompletionException.class,
                        () ->
                                new ChangePasswordCommand<>(plugin)
                                        .onPasswordChange(
                                                audience(player), "password1", "password2")
                                        .toCompletableFuture()
                                        .join());
        assertTrue(refused.getCause() instanceof InvalidCommandArgument);
        assertTrue(
                plugin.getDefaultCryptoProvider()
                        .matches(
                                "password1",
                                plugin.database.getByUUID(user.getUuid()).getHashedPassword()));
    }

    @Test
    void joiningWithAnOldCopyDoesNotUndoAPasswordChange() throws Exception {
        plugin.setServerHandler(null);
        var stale = plugin.account("Steve", null, "password1");
        var player = plugin.join(stale);
        // Another proxy changes the row while this one still holds its copy.
        plugin.connector.runQuery(connection -> {
            try (var statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE librepremium_data SET email='new@example.com'");
            }
        });

        listeners.onPostLogin(player, stale);

        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        User saved;
        do {
            Thread.sleep(20);
            plugin.database.invalidateAllUsers();
            saved = plugin.database.getByUUID(stale.getUuid());
        } while (saved.getLastSeen().getTime() == 1000 && System.nanoTime() < deadline);
        assertTrue(saved.getLastSeen().getTime() > 1000);
        assertEquals("new@example.com", saved.getEmail());
    }

    @Test
    void aNewSessionForgetsThePendingTwoFactorSetup() {
        plugin.set(ConfigurationKeys.SECONDS_TO_AUTHORIZE, 0);
        var user = plugin.account("Steve", null, "password1");
        var player = plugin.join(user);
        plugin.setServerHandler(null);
        plugin.getAuthorizationProvider().markAuthorized(user.getUuid());
        assertThrows(
                NullPointerException.class,
                () ->
                        plugin.getAuthorizationProvider()
                                .beginTwoFactorAuth(
                                        user,
                                        player,
                                        new xyz.kyngs.librelogin.api.totp.TOTPData(null, "S")));
        assertTrue(plugin.getAuthorizationProvider().isAwaiting2FA(player));

        plugin.getAuthorizationProvider().startTracking(user, player);
        assertFalse(plugin.getAuthorizationProvider().isAwaiting2FA(player));
    }

    private void wrongPassword(User user, TestPlugin.Player player) {
        plugin.getEventProvider()
                .unsafeFire(
                        plugin.getEventTypes().wrongPassword,
                        new AuthenticWrongPasswordEvent<>(
                                user, player, plugin, AuthenticationSource.LOGIN));
    }

    private void authenticated(User user, TestPlugin.Player player, AuthenticationReason reason) {
        plugin.getEventProvider()
                .fire(
                        plugin.getEventTypes().authenticated,
                        new AuthenticAuthenticatedEvent<>(user, player, plugin, reason));
    }

    private static PlatformAudience audience(TestPlugin.Player player) {
        return () -> player;
    }
}
