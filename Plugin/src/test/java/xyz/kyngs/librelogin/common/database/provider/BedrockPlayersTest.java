/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.database.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.kyngs.librelogin.common.TestPlugin;
import xyz.kyngs.librelogin.common.command.commands.staff.LibreLoginCommand;
import xyz.kyngs.librelogin.common.config.ConfigurationKeys;
import xyz.kyngs.librelogin.common.database.AuthenticDatabaseProvider.BedrockPlayer;
import xyz.kyngs.librelogin.common.database.AuthenticDatabaseProvider.LoginRecord;
import xyz.kyngs.librelogin.common.listener.AuthenticListeners;
import xyz.kyngs.librelogin.lib.adventure.audience.Audience;
import xyz.kyngs.librelogin.lib.adventure.text.Component;
import xyz.kyngs.librelogin.lib.adventure.text.serializer.plain.PlainTextComponentSerializer;

/** Floodgate players are recorded on request, without ever touching the accounts. */
class BedrockPlayersTest {

    private static final UUID STEVE = new UUID(0, 1);
    private static final long DAY = 86_400_000L;

    @TempDir Path folder;
    private TestPlugin plugin;
    private final List<String> output = new ArrayList<>();
    private final Audience staff =
            new Audience() {
                @Override
                public void sendMessage(Component message) {
                    output.add(PlainTextComponentSerializer.plainText().serialize(message));
                }
            };

    @BeforeEach
    void start() throws Exception {
        plugin = new TestPlugin(folder);
        plugin.database.validateSchema();
    }

    @AfterEach
    void stop() throws Exception {
        plugin.close();
    }

    private void join(UUID uuid, String name) throws Exception {
        plugin.bedrock.add(uuid);
        var player = new TestPlugin.Player(uuid, name, null);
        plugin.online.add(player);
        new AuthenticListeners<TestPlugin, TestPlugin.Player, String>(plugin) {
            @Override
            protected boolean isSessionVerified(TestPlugin.Player ignored) {
                return false;
            }

            void postLogin() {
                onPostLogin(player, null);
            }
        }.postLogin();
        plugin.awaitSaves();
    }

    @Test
    void joinsAreRecordedOnlyWhenEnabled() throws Exception {
        join(STEVE, "PE_Steve");
        assertEquals(List.of(), plugin.database.getBedrockPlayers("PE_Steve"));
    }

    @Test
    void anEnabledJoinIsRecordedApartFromTheAccounts() throws Exception {
        plugin.set(ConfigurationKeys.BEDROCK_SAVE_PLAYERS, true);
        join(STEVE, "PE_Steve");

        var saved = plugin.database.getBedrockPlayers("pe_steve");
        assertEquals(1, saved.size());
        assertEquals(STEVE, saved.get(0).uuid());
        assertEquals("PE_Steve", saved.get(0).name());
        assertEquals("10.0.0.1", saved.get(0).ip());
        assertNull(plugin.database.getByName("PE_Steve"));
        assertNull(plugin.database.getByUUID(STEVE));
        assertEquals(List.of(), plugin.kicks);
    }

    @Test
    void theAddressFollowsTheStorageMode() throws Exception {
        plugin.set(ConfigurationKeys.BEDROCK_SAVE_PLAYERS, true);
        plugin.set(ConfigurationKeys.IP_STORAGE_MODE, "HASHED");
        join(STEVE, "PE_Steve");
        assertEquals(
                plugin.anonymizeIP("10.0.0.1"),
                plugin.database.getBedrockPlayers("PE_Steve").get(0).ip());
        assertTrue(!"10.0.0.1".equals(plugin.anonymizeIP("10.0.0.1")));
    }

    @Test
    void aDatabaseErrorDoesNotStopTheJoin() throws Exception {
        plugin.set(ConfigurationKeys.BEDROCK_SAVE_PLAYERS, true);
        plugin.connector.runQuery(connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("DROP TABLE librepremium_bedrock");
            }
        });
        join(STEVE, "PE_Steve");
        assertEquals(List.of(), plugin.kicks);
        assertTrue(plugin.log.stream().anyMatch(line -> line.contains("PE_Steve")));
    }

    @Test
    void aLaterJoinUpdatesTheSameRecord() {
        plugin.database.saveBedrockPlayer(STEVE, "PE_Steve", "1.1.1.1", 1000);
        plugin.database.saveBedrockPlayer(STEVE, "PE_Alex", "2.2.2.2", 2000);
        assertEquals(List.of(), plugin.database.getBedrockPlayers("PE_Steve"));
        assertEquals(
                List.of(new BedrockPlayer(STEVE, "PE_Alex", 1000, 2000, "2.2.2.2")),
                plugin.database.getBedrockPlayers("PE_Alex"));
    }

    @Test
    void theRetentionPurgeAlsoCoversBedrockPlayers() {
        var now = System.currentTimeMillis();
        plugin.database.saveBedrockPlayer(STEVE, "PE_Old", null, now - 40 * DAY);
        plugin.database.saveBedrockPlayer(new UUID(0, 2), "PE_New", null, now - 10 * DAY);
        plugin.database.purgeInactiveUsers(30);
        assertEquals(List.of(), plugin.database.getBedrockPlayers("PE_Old"));
        assertEquals(1, plugin.database.getBedrockPlayers("PE_New").size());
    }

    @Test
    void userInfoShowsTheAccountAndTheBedrockPlayer() {
        var command = new LibreLoginCommand<>(plugin);
        plugin.database.saveBedrockPlayer(STEVE, "PE_Steve", "1.1.1.1", 1000);
        command.onUserInfo(staff, "PE_Steve").toCompletableFuture().join();
        assertEquals(1, output.size());
        assertTrue(output.get(0).contains(STEVE.toString()));
        assertTrue(output.get(0).contains("1.1.1.1"));

        output.clear();
        var account = plugin.account("PE_Steve", null, "password1");
        command.onUserInfo(staff, "PE_Steve").toCompletableFuture().join();
        assertEquals(2, output.size());
        assertTrue(output.get(0).contains(account.getUuid().toString()));
        assertTrue(output.get(1).contains(STEVE.toString()));

        assertThrows(
                CompletionException.class,
                () -> command.onUserInfo(staff, "Nobody").toCompletableFuture().join());
    }

    @Test
    void deletingRemovesTheAccountFirstThenTheBedrockPlayer() {
        for (var forget : new boolean[] {false, true}) {
            output.clear();
            plugin.account("PE_Steve", null, "password1");
            plugin.database.saveBedrockPlayer(STEVE, "PE_Steve", "1.1.1.1", 1000);

            delete(forget);
            assertNull(plugin.database.getByName("PE_Steve"));
            assertEquals(1, plugin.database.getBedrockPlayers("PE_Steve").size());
            assertTrue(output.get(output.size() - 1).contains("Bedrock"));

            delete(forget);
            assertEquals(List.of(), plugin.database.getBedrockPlayers("PE_Steve"));
            assertThrows(CompletionException.class, () -> delete(forget));
        }
    }

    @Test
    void anExistingDatabaseGetsTheTableAndKeepsItsAccounts() {
        plugin.account("Steve", null, "password1");
        plugin.connector.runQuery(connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("DROP TABLE librepremium_bedrock");
            }
        });
        plugin.database.validateSchema();
        plugin.database.saveBedrockPlayer(STEVE, "Steve", null, 1000);
        plugin.database.validateSchema();
        assertEquals(1, plugin.database.getBedrockPlayers("Steve").size());
        assertNotNull(plugin.database.getByName("Steve"));
    }

    private List<String> history(String name) {
        output.clear();
        new LibreLoginCommand<>(plugin).onUserHistory(staff, name).toCompletableFuture().join();
        return output;
    }

    private List<String> alts(String name) {
        output.clear();
        new LibreLoginCommand<>(plugin).onUserAlts(staff, name).toCompletableFuture().join();
        return output;
    }

    @Test
    void joinsAreListedInTheHistory() throws Exception {
        plugin.set(ConfigurationKeys.BEDROCK_SAVE_PLAYERS, true);
        plugin.set(ConfigurationKeys.LOGIN_HISTORY_SIZE, 2);
        for (int i = 0; i < 3; i++) {
            join(STEVE, "PE_Steve");
            Thread.sleep(5); // the trim compares millisecond times
        }
        assertEquals(3, history("pe_steve").size());
        assertTrue(output.get(0).contains("PE_Steve"));
        assertTrue(output.get(1).contains("bedrock"));
        assertTrue(output.get(1).contains("10.0.0.1"));
        assertThrows(CompletionException.class, () -> history("Nobody"));
    }

    @Test
    void aHistorySizeOfZeroRecordsNoJoins() throws Exception {
        plugin.set(ConfigurationKeys.BEDROCK_SAVE_PLAYERS, true);
        plugin.set(ConfigurationKeys.LOGIN_HISTORY_SIZE, 0);
        join(STEVE, "PE_Steve");
        assertEquals(List.of(), plugin.database.getLoginHistory(STEVE, 10));
        assertEquals(1, history("PE_Steve").size());
    }

    @Test
    void theHistoryOfAnAccountAndABedrockPlayerAreBothShown() throws Exception {
        plugin.set(ConfigurationKeys.BEDROCK_SAVE_PLAYERS, true);
        var account = plugin.account("PE_Steve", null, "password1");
        plugin.database.addLoginRecord(
                account.getUuid(), new LoginRecord(1000, "1.1.1.1", "LOGIN"), 10);
        join(STEVE, "PE_Steve");
        assertEquals(4, history("PE_Steve").size());
        assertTrue(output.get(1).contains("login"));
        assertTrue(output.get(3).contains("bedrock"));
    }

    @Test
    void theHistoryGoesWithTheBedrockPlayer() {
        var now = System.currentTimeMillis();
        var other = new UUID(0, 2);
        plugin.database.saveBedrockPlayer(STEVE, "PE_Steve", null, now);
        plugin.database.addLoginRecord(STEVE, new LoginRecord(now, null, "BEDROCK"), 10);
        plugin.database.saveBedrockPlayer(other, "PE_Old", null, now - 40 * DAY);
        plugin.database.addLoginRecord(other, new LoginRecord(now, null, "BEDROCK"), 10);

        plugin.database.purgeInactiveUsers(30);
        assertEquals(List.of(), plugin.database.getLoginHistory(other, 10));
        assertEquals(1, plugin.database.getLoginHistory(STEVE, 10).size());

        delete(false);
        assertEquals(List.of(), plugin.database.getLoginHistory(STEVE, 10));
    }

    /** Floodgate gives linked players their Java UUID, which can be the one of an account. */
    @Test
    void aLinkedAccountKeepsItsHistoryAndIsListedOnce() {
        var account = plugin.account("Steve", null, "password1");
        plugin.database.addLoginRecord(account.getUuid(), new LoginRecord(1000, null, "LOGIN"), 10);
        plugin.database.saveBedrockPlayer(account.getUuid(), "Steve", null, 1000);
        assertEquals(2, history("Steve").size());

        plugin.database.deleteBedrockPlayers("Steve");
        assertEquals(1, plugin.database.getLoginHistory(account.getUuid(), 10).size());
    }

    @Test
    void altsListAccountsAndBedrockPlayersOnTheSameAddress() {
        var account = plugin.account("Alex", null, "password1");
        account.setIp("1.1.1.1");
        plugin.database.updateUser(account);
        plugin.database.saveBedrockPlayer(STEVE, "PE_Steve", "1.1.1.1", 1000);
        plugin.database.saveBedrockPlayer(new UUID(0, 2), "PE_Far", "2.2.2.2", 1000);

        for (var name : List.of("Alex", "PE_Steve")) {
            assertEquals(3, alts(name).size());
            assertTrue(output.get(0).contains("2"));
            assertTrue(output.get(1).contains("Alex"));
            assertTrue(output.get(2).contains("PE_Steve (Bedrock)"));
        }
        assertThrows(CompletionException.class, () -> alts("Nobody"));
    }

    @Test
    void unknownAddressesMatchNobody() {
        plugin.database.saveBedrockPlayer(STEVE, "PE_Steve", null, 1000);
        plugin.database.saveBedrockPlayer(new UUID(0, 2), "PE_Alex", null, 1000);
        assertEquals(1, alts("PE_Steve").size());
        assertTrue(output.get(0).startsWith("No alternate"));
    }

    private void delete(boolean forget) {
        var command = new LibreLoginCommand<>(plugin);
        (forget ? command.onUserForget(staff, "PE_Steve") : command.onUserDelete(staff, "PE_Steve"))
                .toCompletableFuture()
                .join();
    }
}
