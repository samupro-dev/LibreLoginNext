/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.discord;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import xyz.kyngs.librelogin.api.Logger;

/**
 * Posts staff notices to a Discord webhook. Needs no bot: the webhook URL alone is enough. Mentions
 * are disabled, so player names cannot ping anyone.
 */
public final class StaffWebhook {

    private final String url;
    private final Logger logger;
    private final HttpClient client;

    /**
     * Creates the webhook sender.
     *
     * @param url the webhook URL, blank to disable
     * @param logger the plugin logger
     */
    public StaffWebhook(String url, Logger logger) {
        this.url = url == null ? "" : url.trim();
        this.logger = logger;
        this.client =
                validUrl(this.url, logger)
                        ? HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
                        : null;
    }

    // An invalid URL is reported once at startup instead of failing at every notice.
    private static boolean validUrl(String url, Logger logger) {
        if (url.isEmpty()) return false;
        try {
            var uri = URI.create(url);
            var scheme = uri.getScheme();
            if (uri.getHost() != null
                    && ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))) {
                return true;
            }
        } catch (IllegalArgumentException ignored) {
            // reported below
        }
        logger.warn("discord.staff-webhook-url is not a valid http(s) URL: staff notices are off.");
        return false;
    }

    /**
     * Whether a webhook URL is configured.
     *
     * @return true if notices are sent
     */
    public boolean isEnabled() {
        return client != null;
    }

    /**
     * Sends a notice in the background.
     *
     * @param text the notice (Discord markdown)
     */
    public void send(String text) {
        if (client == null || text == null || text.isBlank()) return;
        var body = "{\"content\":" + json(text) + ",\"allowed_mentions\":{\"parse\":[]}}";
        var request =
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();
        client.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .whenComplete((response, error) -> {
                    if (error != null) {
                        logger.warn(
                                "Could not send the Discord staff notice: " + error.getMessage());
                    } else if (response.statusCode() >= 300) {
                        logger.warn("The Discord staff webhook answered " + response.statusCode());
                    }
                });
    }

    /**
     * Quotes a string as a JSON string literal.
     *
     * @param text the text
     * @return the JSON literal
     */
    static String json(String text) {
        var out = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }
}
