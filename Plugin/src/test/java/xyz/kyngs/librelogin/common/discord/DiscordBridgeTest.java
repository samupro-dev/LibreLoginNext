/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

class DiscordBridgeTest {

    @Test
    void bridgeMessagesSurviveAnyText() {
        var text = "🔐 **Steve** logging in: a:b|c\nnew line `code` \"quoted\"";
        var message =
                new DiscordBridgeMessage(
                        DiscordBridgeMessage.DM,
                        "req1",
                        "node-a",
                        List.of("1234", text, "ll:approve:x", "Ok", "0"));
        var decoded = DiscordBridgeMessage.decode(message.encode());
        assertEquals(message, decoded);
        assertEquals(text, decoded.args().get(1));

        var empty = new DiscordBridgeMessage(DiscordBridgeMessage.REPLY, "r", "n", List.of(""));
        assertEquals(empty, DiscordBridgeMessage.decode(empty.encode()));

        assertNull(DiscordBridgeMessage.decode("not-base64!:x:y"));
        assertNull(DiscordBridgeMessage.decode("onlyone"));
    }

    @Test
    void webhookTextIsEscapedAsJson() {
        assertEquals("\"a\\\"b\\\\c\\nd\\u0001\"", StaffWebhook.json("a\"b\\c\nd\u0001"));
        assertEquals("\"🔒 **Steve**\"", StaffWebhook.json("🔒 **Steve**"));
    }
}
