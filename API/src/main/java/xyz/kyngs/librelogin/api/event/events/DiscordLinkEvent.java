/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.api.event.events;

import xyz.kyngs.librelogin.api.event.PlayerBasedEvent;

/**
 * Fired after a Discord account was linked to or unlinked from an account. The player is null when
 * the change was made from Discord or by staff while the player was offline.
 *
 * @param <P> the platform player type
 * @param <S> the platform server type
 */
public interface DiscordLinkEvent<P, S> extends PlayerBasedEvent<P, S> {

    /**
     * Gets the Discord user ID that was linked or unlinked.
     *
     * @return the Discord user ID
     */
    String getDiscordId();

    /**
     * Whether the account was linked (true) or unlinked (false).
     *
     * @return true if linked
     */
    boolean isLinked();
}
