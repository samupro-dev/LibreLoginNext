/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.api.account;

import java.util.concurrent.CompletableFuture;
import xyz.kyngs.librelogin.api.database.User;

/**
 * Account actions with the same checks, events and cross-proxy cache updates as the staff commands.
 * Prefer these over editing a {@link User} and calling {@code updateUser} yourself.
 *
 * <p>Every method runs on LibreLogin Next's worker threads. A refused action completes the future
 * exceptionally with an {@link AccountException}.
 */
public interface AccountManager {

    /**
     * Registers a new account, like {@code /librelogin user register}. Fires the register event.
     *
     * @param name the username
     * @param password the plaintext password
     * @return the new account
     */
    CompletableFuture<User> register(String name, String password);

    /**
     * Checks a password against the account's stored hash.
     *
     * @param user the account
     * @param password the plaintext password
     * @return true if it matches, false if it does not or the account has no password
     */
    CompletableFuture<Boolean> checkPassword(User user, String password);

    /**
     * Sets a new password, like {@code /librelogin user setpassword}: remembered IP sessions and
     * pending reset codes are dropped. Fires the password change event.
     *
     * @param user the account
     * @param password the new plaintext password
     * @return completes when the account is saved
     */
    CompletableFuture<Void> setPassword(User user, String password);

    /**
     * Unregisters an account, like {@code /librelogin user unregister}: password, 2FA, email,
     * premium and Discord link are removed and the name can be registered again. A player online on
     * this server is disconnected. Fires the unregister event.
     *
     * @param user the account
     * @return completes when the account is saved
     */
    CompletableFuture<Void> unregister(User user);
}
