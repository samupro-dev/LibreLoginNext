/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.discord;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * The Discord bot as seen by the rest of the plugin. Kept free of JDA types so that only {@link
 * JdaDiscordBot} loads them.
 */
public interface DiscordBot {

    /**
     * A message button.
     *
     * @param id the custom ID sent back when clicked
     * @param label the visible label
     * @param danger true for a red button, false for a green one
     */
    record Button(String id, String label, boolean danger) {}

    /**
     * Sends a direct message.
     *
     * @param discordId the recipient's Discord user ID
     * @param text the message text (Discord markdown)
     * @param buttons the buttons under the message, may be empty
     * @return completes with true if the message was delivered, false otherwise (for example when
     *     the user does not accept direct messages)
     */
    CompletableFuture<Boolean> sendDirectMessage(
            String discordId, String text, List<Button> buttons);

    /** Disconnects the bot. */
    void shutdown();
}
