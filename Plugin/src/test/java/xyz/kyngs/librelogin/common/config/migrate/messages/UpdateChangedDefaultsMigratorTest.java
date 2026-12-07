/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.config.migrate.messages;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;
import xyz.kyngs.librelogin.common.JULLogger;
import xyz.kyngs.librelogin.common.config.ConfigurateHelper;
import xyz.kyngs.librelogin.common.config.MessageKeys;

class UpdateChangedDefaultsMigratorTest {

    @Test
    void replacesOnlyUncustomizedActionBarTexts() {
        var root = CommentedConfigurationNode.root();
        root.node("action-bar", "login").raw("&e/login &b<password>");
        root.node("action-bar", "register").raw("&aMy own text");

        UpdateChangedDefaultsMigrator.FROM_0_26_5.migrate(
                new ConfigurateHelper(root),
                new JULLogger(java.util.logging.Logger.getAnonymousLogger(), () -> false));

        assertEquals(
                MessageKeys.ACTION_BAR_LOGIN.defaultValue(),
                root.node("action-bar", "login").getString());
        assertEquals("&aMy own text", root.node("action-bar", "register").getString());
    }
}
