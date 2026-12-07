/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.api.event.events;

import xyz.kyngs.librelogin.api.event.PlayerBasedEvent;

/**
 * Fired after a new account is registered and saved: by a player with {@code /register} or the
 * registration dialog, by staff with {@code /librelogin user register}, or through the {@link
 * xyz.kyngs.librelogin.api.account.AccountManager}.
 *
 * <p>For a player, it fires as soon as the password is saved. When no email or Discord step
 * follows, the authenticated event has already fired. When the server requires an email or a
 * Discord link, it fires <b>before</b> that step is done: the player is not logged in yet and may
 * still leave without finishing. To act on a logged-in player, listen to the authenticated event
 * with reason {@code REGISTER} instead.
 *
 * <p>{@link #getPlayer()} is null for accounts created by staff or by a plugin.
 *
 * @param <P> the platform-specific player type
 * @param <S> the platform-specific server type
 */
public interface RegisterEvent<P, S> extends PlayerBasedEvent<P, S> {}
