/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.event.events;

import org.jetbrains.annotations.Nullable;
import xyz.kyngs.librelogin.api.LibreLoginPlugin;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.event.events.UnregisterEvent;
import xyz.kyngs.librelogin.common.event.AuthenticPlayerBasedEvent;

/** Implementation of {@link UnregisterEvent}. */
public class AuthenticUnregisterEvent<P, S> extends AuthenticPlayerBasedEvent<P, S>
        implements UnregisterEvent<P, S> {

    private final Reason reason;
    private final boolean deleted;

    /**
     * Creates the event.
     *
     * @param user the account
     * @param player the online player, or null
     * @param plugin the plugin instance
     * @param reason who removed the registration
     * @param deleted whether the account was deleted from the database
     */
    public AuthenticUnregisterEvent(
            User user,
            @Nullable P player,
            LibreLoginPlugin<P, S> plugin,
            Reason reason,
            boolean deleted) {
        super(user, player, plugin);
        this.reason = reason;
        this.deleted = deleted;
    }

    @Override
    public Reason getReason() {
        return reason;
    }

    @Override
    public boolean isDeleted() {
        return deleted;
    }
}
