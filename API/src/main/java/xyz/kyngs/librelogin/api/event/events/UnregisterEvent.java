/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.api.event.events;

import xyz.kyngs.librelogin.api.event.PlayerBasedEvent;

/**
 * Fired after an account loses its registration: {@code /unregister}, the staff commands {@code
 * user unregister}, {@code user delete} and {@code user forget}, or the {@link
 * xyz.kyngs.librelogin.api.account.AccountManager}. Plugins that keep data per account can clean it
 * up here.
 *
 * @param <P> the platform-specific player type
 * @param <S> the platform-specific server type
 */
public interface UnregisterEvent<P, S> extends PlayerBasedEvent<P, S> {

    /** Who removed the registration. */
    enum Reason {
        /** The player, with {@code /unregister}. */
        PLAYER,
        /** Staff, with a {@code /librelogin user} command. */
        STAFF,
        /** A plugin, through the account manager. */
        PLUGIN
    }

    /**
     * Gets who removed the registration.
     *
     * @return the reason
     */
    Reason getReason();

    /**
     * Whether the whole account was deleted from the database ({@code user delete} and {@code user
     * forget}) rather than only unregistered.
     *
     * @return true if the account no longer exists
     */
    boolean isDeleted();
}
