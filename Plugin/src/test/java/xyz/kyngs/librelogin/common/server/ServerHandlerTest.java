/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.kyngs.librelogin.common.TestPlugin;
import xyz.kyngs.librelogin.common.config.ConfigurationKeys;

class ServerHandlerTest {

    @TempDir Path folder;
    private TestPlugin plugin;
    private AuthenticServerHandler<TestPlugin.Player, String> handler;

    @BeforeEach
    void start() throws Exception {
        plugin = new TestPlugin(folder);
        plugin.servers.addAll(List.of("limbo", "lobby", "survival", "api-limbo", "api-lobby"));
        plugin.set(ConfigurationKeys.LIMBO, List.of("limbo"));
        var config = plugin.getConfiguration().getHelper();
        config.set("lobby.root", List.of("lobby"));
        config.set("lobby.Play§Example§com", List.of("survival"));
        handler = new AuthenticServerHandler<>(plugin);
    }

    @AfterEach
    void stop() throws Exception {
        handler.shutdown();
        plugin.close();
    }

    private String lobbyFor(String host) {
        return handler.chooseLobbyServer(
                null, new TestPlugin.Player(UUID.randomUUID(), "Steve", host), false, false);
    }

    @Test
    void reloadKeepsServersRegisteredThroughTheApi() {
        handler.registerLimboServer("api-limbo");
        handler.registerLobbyServer("api-lobby", "api.example.com");
        handler.reload();
        assertTrue(handler.getLimboServers().containsAll(List.of("limbo", "api-limbo")));
        assertEquals("api-lobby", lobbyFor("api.example.com"));
    }

    @Test
    void forcedHostsIgnoreCase() {
        handler.registerLobbyServer("api-lobby", "API.example.com");
        assertEquals("api-lobby", lobbyFor("api.example.com"));
        assertEquals("lobby", lobbyFor("other.example.com"));
        assertEquals("survival", lobbyFor("play.example.com"));
    }
}
