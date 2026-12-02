/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.discord;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * A Discord request or reply exchanged between proxies over Redis, when only one proxy runs the
 * bot. Every field is Base64 encoded, so any text can be carried.
 *
 * @param kind the message kind, see the constants
 * @param requestId identifies the request a reply belongs to
 * @param origin the node that sent the message
 * @param args the kind-specific arguments
 */
public record DiscordBridgeMessage(
        String kind, String requestId, String origin, List<String> args) {

    /** A Discord user typed /link: args are the code and the Discord user ID. */
    public static final String LINK = "LINK";

    /** A button was clicked: args are the action, the nonce and the Discord user ID. */
    public static final String BUTTON = "BUTTON";

    /**
     * Send a direct message (only the bot node handles it): args are the Discord user ID, the text
     * and then id, label and "1"/"0" (danger) for each button.
     */
    public static final String DM = "DM";

    /** The answer to a request: the only arg is the result. */
    public static final String REPLY = "REPLY";

    /**
     * Encodes the message.
     *
     * @return the encoded message
     */
    public String encode() {
        var fields = new ArrayList<String>();
        fields.add(kind);
        fields.add(requestId);
        fields.add(origin);
        fields.addAll(args);
        var encoder = Base64.getUrlEncoder().withoutPadding();
        var out = new StringBuilder();
        for (var field : fields) {
            if (!out.isEmpty()) out.append(':');
            out.append(encoder.encodeToString(field.getBytes(StandardCharsets.UTF_8)));
        }
        return out.toString();
    }

    /**
     * Decodes a message.
     *
     * @param encoded the encoded message
     * @return the message, or null if it is malformed
     */
    public static @Nullable DiscordBridgeMessage decode(String encoded) {
        try {
            var parts = encoded.split(":", -1);
            if (parts.length < 3) return null;
            var decoder = Base64.getUrlDecoder();
            var fields = new ArrayList<String>(parts.length);
            for (var part : parts) {
                fields.add(new String(decoder.decode(part), StandardCharsets.UTF_8));
            }
            return new DiscordBridgeMessage(
                    fields.get(0),
                    fields.get(1),
                    fields.get(2),
                    List.copyOf(fields.subList(3, fields.size())));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
