/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.event.events;

import org.jetbrains.annotations.Nullable;
import xyz.kyngs.librelogin.api.LibreLoginPlugin;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.event.events.RegisterEvent;
import xyz.kyngs.librelogin.common.event.AuthenticPlayerBasedEvent;

/** Implementation of {@link RegisterEvent}. */
public class AuthenticRegisterEvent<P, S> extends AuthenticPlayerBasedEvent<P, S>
        implements RegisterEvent<P, S> {

    /**
     * Creates the event.
     *
     * @param user the new account
     * @param player the player who registered, or null for staff and plugins
     * @param plugin the plugin instance
     */
    public AuthenticRegisterEvent(User user, @Nullable P player, LibreLoginPlugin<P, S> plugin) {
        super(user, player, plugin);
    }
}
