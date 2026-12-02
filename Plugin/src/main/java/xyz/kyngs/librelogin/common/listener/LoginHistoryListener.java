/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.listener;

import java.util.concurrent.CompletableFuture;
import xyz.kyngs.librelogin.api.event.events.AuthenticatedEvent;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;
import xyz.kyngs.librelogin.common.config.ConfigurationKeys;
import xyz.kyngs.librelogin.common.database.AuthenticDatabaseProvider;

/**
 * Records every successful login for /librelogin user history (login-history-size).
 *
 * @param <P> the platform player type
 * @param <S> the platform server type
 */
public class LoginHistoryListener<P, S> {

    private final AuthenticLibreLogin<P, S> plugin;

    /**
     * Subscribes to the authenticated event.
     *
     * @param plugin the plugin
     */
    public LoginHistoryListener(AuthenticLibreLogin<P, S> plugin) {
        this.plugin = plugin;
        plugin.getEventProvider().subscribe(plugin.getEventTypes().authenticated, this::onLogin);
    }

    private void onLogin(AuthenticatedEvent<P, S> event) {
        int keep = plugin.getConfiguration().get(ConfigurationKeys.LOGIN_HISTORY_SIZE);
        var user = event.getUser();
        if (keep <= 0 || user == null) return;
        if (!(plugin.getDatabaseProvider() instanceof AuthenticDatabaseProvider<?> provider)) {
            return;
        }
        // Read on the event thread: the player may be gone once the task runs.
        var ip = plugin.anonymizeIP(plugin.getPlatformHandle().getIP(event.getPlayer()));
        var record =
                new AuthenticDatabaseProvider.LoginRecord(
                        System.currentTimeMillis(), ip, event.getReason().name());
        var uuid = user.getUuid();
        try {
            CompletableFuture.runAsync(
                    () -> {
                        try {
                            provider.addLoginRecord(uuid, record, keep);
                        } catch (RuntimeException e) {
                            plugin.getLogger()
                                    .warn("Could not record a login of " + uuid + ": " + e);
                        }
                    },
                    AuthenticLibreLogin.getExecutor());
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // Overloaded or shutting down: skipping one history entry is harmless.
            plugin.getLogger().debug("Login history entry skipped: the worker pool is full.");
        }
    }
}
