/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.api.account;

/** Thrown (wrapped in the returned future) when an {@link AccountManager} action is refused. */
public class AccountException extends RuntimeException {

    /** Why the action was refused. */
    public enum Reason {
        /** The name is not a valid Minecraft username. */
        INVALID_USERNAME,
        /** An account with this name already exists. */
        USERNAME_TAKEN,
        /** The password is too short, too long or on the forbidden-password list. */
        FORBIDDEN_PASSWORD,
        /** The password contains whitespace, which players cannot type in chat commands. */
        PASSWORD_CONTAINS_SPACES,
        /** The configured hashing algorithm cannot hash a password this long. */
        PASSWORD_TOO_LONG,
        /** The player is connected to another proxy, so the account cannot be changed here. */
        PLAYER_ONLINE,
        /** The Mojang lookup needed to create the account failed; it can be retried. */
        PREMIUM_LOOKUP_FAILED
    }

    /** Why the action was refused. */
    private final Reason reason;

    /**
     * Creates the exception.
     *
     * @param reason why the action was refused
     * @param cause the underlying error, or null
     */
    public AccountException(Reason reason, Throwable cause) {
        super(reason.name(), cause);
        this.reason = reason;
    }

    /**
     * Creates the exception.
     *
     * @param reason why the action was refused
     */
    public AccountException(Reason reason) {
        this(reason, null);
    }

    /**
     * Gets why the action was refused.
     *
     * @return the reason
     */
    public Reason getReason() {
        return reason;
    }
}
