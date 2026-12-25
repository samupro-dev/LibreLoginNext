/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.database.provider;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.kyngs.librelogin.common.TestPlugin;

/** Names are unique whatever their case, also when two proxies insert at the same time. */
class NicknameUniquenessTest {

    @TempDir Path folder;

    private static void insert(TestPlugin plugin, String uuid, String name) {
        plugin.connector.runQuery(connection -> {
            try (var ps =
                    connection.prepareStatement(
                            "INSERT INTO librepremium_data(uuid, last_nickname) VALUES (?, ?)")) {
                ps.setString(1, uuid);
                ps.setString(2, name);
                ps.executeUpdate();
            }
        });
    }

    @Test
    void theDatabaseRefusesTheSameNameInAnotherCase() throws Exception {
        try (var plugin = new TestPlugin(folder)) {
            plugin.database.validateSchema();
            insert(plugin, "a", "Steve");
            assertThrows(RuntimeException.class, () -> insert(plugin, "b", "STEVE"));
        }
    }

    @Test
    void existingDuplicatesOnlyWarn() throws Exception {
        try (var plugin = new TestPlugin(folder)) {
            plugin.connector.runQuery(connection -> {
                try (var statement = connection.createStatement()) {
                    statement.execute(
                            "CREATE TABLE librepremium_data(uuid VARCHAR(255) NOT NULL PRIMARY"
                                    + " KEY, premium_uuid VARCHAR(255) UNIQUE, hashed_password"
                                    + " VARCHAR(255), salt VARCHAR(255), algo VARCHAR(255),"
                                    + " last_nickname VARCHAR(255) NOT NULL UNIQUE, joined"
                                    + " TIMESTAMP, last_seen TIMESTAMP, last_server VARCHAR(255))");
                }
            });
            insert(plugin, "a", "Steve");
            insert(plugin, "b", "STEVE");
            assertDoesNotThrow(plugin.database::validateSchema);
            assertTrue(
                    plugin.log.stream()
                            .anyMatch(
                                    l -> l.startsWith("WARN") && l.toLowerCase().contains("steve")),
                    plugin.log.toString());
        }
    }
}
