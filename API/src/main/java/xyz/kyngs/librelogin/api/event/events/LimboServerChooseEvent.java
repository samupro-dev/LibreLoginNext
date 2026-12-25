/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.api.event.events;

import xyz.kyngs.librelogin.api.event.ServerChooseEvent;

/**
 * Fired when determining the limbo destination server to route an unauthenticated player to. The
 * chosen server must be a limbo, configured or registered with {@link
 * xyz.kyngs.librelogin.api.server.ServerHandler#registerLimboServer}: players who are not logged in
 * cannot connect to any other server.
 *
 * @param <P> the platform-specific player type
 * @param <S> the platform-specific server type
 * @see ServerChooseEvent#setServer
 */
public interface LimboServerChooseEvent<P, S> extends ServerChooseEvent<P, S> {}
