/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.config.migrate.messages;

import java.util.Map;
import xyz.kyngs.librelogin.api.Logger;
import xyz.kyngs.librelogin.common.config.ConfigurateHelper;
import xyz.kyngs.librelogin.common.config.MessageKeys;
import xyz.kyngs.librelogin.common.config.key.ConfigurationKey;
import xyz.kyngs.librelogin.common.config.migrate.ConfigurationMigrator;

/**
 * Messages revision 0 to 1 (0.26.5): replaces the texts whose default changed, only where the file
 * still has the 0.26.4 default. Customized texts are left alone.
 */
public class UpdateChangedDefaultsMigrator implements ConfigurationMigrator {

    // Key (with the new default) -> its 0.26.4 default.
    private static final Map<ConfigurationKey<String>, String> OLD_DEFAULTS =
            Map.of(
                    MessageKeys.DIALOG_CODE_CODE,
                    "2FA code",
                    MessageKeys.SYNTAX_EMAIL_SET,
                    "<address> <password>",
                    MessageKeys.INFO_USER,
                    """
                    Name: %name%
                    UUID: %uuid%
                    Premium UUID: %premium_uuid%
                    Last Seen: %last_seen%
                    Joined: %joined%
                    2FA: %2fa%
                    EMail: %email%
                    IP: %ip%
                    Last Authenticated: %last_authenticated%\
                    """);

    @Override
    public void migrate(ConfigurateHelper helper, Logger logger) {
        for (var entry : OLD_DEFAULTS.entrySet()) {
            var key = entry.getKey();
            if (entry.getValue().equals(helper.getString(key.key()))) {
                helper.set(key.key(), key.defaultValue());
                logger.info("Updated the default text of " + key.key() + " in messages.conf.");
            }
        }
    }
}
