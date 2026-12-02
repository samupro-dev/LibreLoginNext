/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.event.events;

import org.jetbrains.annotations.Nullable;
import xyz.kyngs.librelogin.api.LibreLoginPlugin;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.event.events.DiscordLinkEvent;
import xyz.kyngs.librelogin.common.event.AuthenticPlayerBasedEvent;

/**
 * Default implementation of {@link DiscordLinkEvent}.
 *
 * @param <P> the platform player type
 * @param <S> the platform server type
 */
public class AuthenticDiscordLinkEvent<P, S> extends AuthenticPlayerBasedEvent<P, S>
        implements DiscordLinkEvent<P, S> {

    private final String discordId;
    private final boolean linked;

    /**
     * Creates the event.
     *
     * @param user the account
     * @param player the player, or null if offline
     * @param plugin the plugin instance
     * @param discordId the Discord user ID
     * @param linked true if linked, false if unlinked
     */
    public AuthenticDiscordLinkEvent(
            @Nullable User user,
            @Nullable P player,
            LibreLoginPlugin<P, S> plugin,
            String discordId,
            boolean linked) {
        super(user, player, plugin);
        this.discordId = discordId;
        this.linked = linked;
    }

    @Override
    public String getDiscordId() {
        return discordId;
    }

    @Override
    public boolean isLinked() {
        return linked;
    }
}
