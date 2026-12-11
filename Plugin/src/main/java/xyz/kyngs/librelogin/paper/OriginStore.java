/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.paper;

import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

/**
 * Keeps the real location of a player who quits before logging in in the player's own data, so it
 * survives restarts and the 10-minute spawn cache. Uses the PersistentDataContainer (1.14+): only
 * loaded where it exists.
 */
final class OriginStore {

    private final NamespacedKey key;

    OriginStore(Plugin plugin) {
        key = new NamespacedKey(plugin, "origin");
    }

    /** Whether this server has the PersistentDataContainer API. */
    static boolean supported() {
        try {
            Class.forName("org.bukkit.persistence.PersistentDataContainer");
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    void save(Player player, Location origin) {
        var world = origin.getWorld();
        if (world == null) return;
        player.getPersistentDataContainer()
                .set(
                        key,
                        PersistentDataType.STRING,
                        world.getUID()
                                + ";"
                                + origin.getX()
                                + ";"
                                + origin.getY()
                                + ";"
                                + origin.getZ()
                                + ";"
                                + origin.getYaw()
                                + ";"
                                + origin.getPitch());
    }

    /** Reads and removes the saved location; {@code null} if none or its world is gone. */
    @Nullable
    Location take(Player player) {
        var container = player.getPersistentDataContainer();
        var saved = container.get(key, PersistentDataType.STRING);
        if (saved == null) return null;
        container.remove(key);
        try {
            var parts = saved.split(";");
            var world = Bukkit.getWorld(UUID.fromString(parts[0]));
            if (world == null) return null;
            return new Location(
                    world,
                    Double.parseDouble(parts[1]),
                    Double.parseDouble(parts[2]),
                    Double.parseDouble(parts[3]),
                    Float.parseFloat(parts[4]),
                    Float.parseFloat(parts[5]));
        } catch (RuntimeException e) {
            return null; // malformed value written by someone else
        }
    }
}
