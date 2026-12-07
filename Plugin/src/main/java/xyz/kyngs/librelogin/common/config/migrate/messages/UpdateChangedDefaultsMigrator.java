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
 * Replaces the texts whose default changed in a release, only where the file still has the previous
 * release's default. Customized texts are left alone.
 */
public class UpdateChangedDefaultsMigrator implements ConfigurationMigrator {

    /** Messages revision 0 to 1 (0.26.5): key (with the new default) -> its 0.26.4 default. */
    public static final UpdateChangedDefaultsMigrator FROM_0_26_4 =
            new UpdateChangedDefaultsMigrator(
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
                            """));

    /** Messages revision 1 to 2 (0.26.6): the action bar texts gained the %seconds% countdown. */
    public static final UpdateChangedDefaultsMigrator FROM_0_26_5 =
            new UpdateChangedDefaultsMigrator(
                    Map.of(
                            MessageKeys.ACTION_BAR_REGISTER,
                            "&e/register &b<password> <password>",
                            MessageKeys.ACTION_BAR_LOGIN,
                            "&e/login &b<password>",
                            MessageKeys.ACTION_BAR_EMAIL,
                            "&e/email set &b<address>",
                            MessageKeys.ACTION_BAR_DISCORD,
                            "&e/auth link"));

    private final Map<ConfigurationKey<String>, String> oldDefaults;

    private UpdateChangedDefaultsMigrator(Map<ConfigurationKey<String>, String> oldDefaults) {
        this.oldDefaults = oldDefaults;
    }

    @Override
    public void migrate(ConfigurateHelper helper, Logger logger) {
        for (var entry : oldDefaults.entrySet()) {
            var key = entry.getKey();
            if (entry.getValue().equals(helper.getString(key.key()))) {
                helper.set(key.key(), key.defaultValue());
                logger.info("Updated the default text of " + key.key() + " in messages.conf.");
            }
        }
    }
}
