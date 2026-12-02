/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.redis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

class RedisPubSubHandlerTest {

    @Test
    void logDescriptionNeverContainsThePayload() {
        var secret = "DISCORD:cmVzZXQgY29kZTogQUJDREVGR0g=";
        var described = RedisPubSubHandler.describe(secret);
        assertEquals("DISCORD, " + secret.length() + " chars", described);
        assertFalse(described.contains("cmVzZXQ"));
        assertEquals("unknown, 5 chars", RedisPubSubHandler.describe("hello"));
        assertEquals("null", RedisPubSubHandler.describe(null));
    }
}
