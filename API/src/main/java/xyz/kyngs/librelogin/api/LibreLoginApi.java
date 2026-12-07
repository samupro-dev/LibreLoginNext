/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.api;

import java.util.Optional;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Static access to the running LibreLogin Next instance, on every platform.
 *
 * <p>The instance is available after LibreLogin Next has started and until it stops, so call it
 * from your own plugin's enable phase or later, with LibreLogin Next declared as a dependency. On
 * Paper the instance is also registered in Bukkit's {@code ServicesManager} as {@link
 * LibreLoginPlugin}.
 */
public final class LibreLoginApi {

    private static volatile @Nullable LibreLoginPlugin<?, ?> instance;

    private LibreLoginApi() {}

    /**
     * Gets the running instance.
     *
     * @return the plugin instance
     * @throws IllegalStateException if LibreLogin Next is not running
     */
    public static LibreLoginPlugin<?, ?> get() {
        var plugin = instance;
        if (plugin == null) {
            throw new IllegalStateException("LibreLogin Next is not running");
        }
        return plugin;
    }

    /**
     * Gets the running instance, if any.
     *
     * @return the plugin instance, or empty if LibreLogin Next is not running
     */
    public static Optional<LibreLoginPlugin<?, ?>> find() {
        return Optional.ofNullable(instance);
    }

    /**
     * Sets the running instance. Called by LibreLogin Next itself on start and stop.
     *
     * @param plugin the instance, or null when stopping
     */
    @ApiStatus.Internal
    public static void set(@Nullable LibreLoginPlugin<?, ?> plugin) {
        instance = plugin;
    }
}
