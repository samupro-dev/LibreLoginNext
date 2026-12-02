/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ConfigurateConfigurationTest {

    @Test
    void substitutionsInCommentsAreIgnored() {
        assertFalse(
                ConfigurateConfiguration.containsSubstitution(
                        "discord {\n"
                                + "    # read it with ${?DISCORD_TOKEN}\n"
                                + "    // or ${X}\n"
                                + "    token=\"\"\n"
                                + "}"));
        assertTrue(
                ConfigurateConfiguration.containsSubstitution(
                        "discord {\n    token=${?DISCORD_TOKEN}\n}"));
        assertTrue(ConfigurateConfiguration.containsSubstitution("a=1\r\nb=${A}"));
    }
}
