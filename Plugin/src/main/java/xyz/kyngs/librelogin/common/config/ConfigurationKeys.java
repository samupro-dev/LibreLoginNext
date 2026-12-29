/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.config;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;
import java.util.List;
import java.util.Locale;
import xyz.kyngs.librelogin.common.authorization.ProfileConflictResolutionStrategy;
import xyz.kyngs.librelogin.common.config.key.ConfigurationKey;

/**
 * Declares all static configuration key definitions and default values used throughout LibreLogin
 * Next.
 */
public final class ConfigurationKeys {

    private ConfigurationKeys() {}

    public static final ConfigurationKey<List<String>> ALLOWED_COMMANDS_WHILE_UNAUTHORIZED =
            new ConfigurationKey<>(
                    "allowed-commands-while-unauthorized",
                    List.of("login", "register", "l", "reg", "email", "2fa"),
                    """
                    List of command roots allowed for unauthorized players awaiting authentication.
                    """,
                    ConfigurateHelper::getStringList);

    public static final ConfigurationKey<List<String>> LIMBO =
            new ConfigurationKey<>(
                    "limbo",
                    List.of("limbo0", "limbo1"),
                    """
                    Authentication / Limbo servers (or Paper spawn worlds) where unauthorized players are sent.
                    On Velocity, these server names MUST exist in your proxy server configuration.
                    On Paper standalone, players will be isolated at the world spawn.
                    """,
                    ConfigurateHelper::getStringList);

    public static final Multimap<String, String> LOBBY_DEFAULT = HashMultimap.create();

    static {
        LOBBY_DEFAULT.put("root", "lobby0");
        LOBBY_DEFAULT.put("root", "lobby1");
    }

    public static final ConfigurationKey<Multimap<String, String>> LOBBY =
            new ConfigurationKey<>(
                    "lobby",
                    LOBBY_DEFAULT,
                    """
                    Target backend lobby servers (or Paper worlds) where players are sent upon successful authentication.
                    On Velocity, these server names MUST exist in your proxy server configuration.
                    Supports forced-hosts routing (use § instead of dots in hostnames, e.g. "play§example§com").
                    Servers under "root" are used as the default fallback for standard connections.
                    """,
                    ConfigurateHelper::getServerMap);

    public static final ConfigurationKey<Boolean> IGNORE_MAX_PLAYERS_FROM_BACKEND_PING =
            new ConfigurationKey<>(
                    "ignore-max-players-from-backend-ping",
                    false,
                    """
                    When selecting available lobbies/limbos, servers reporting full player counts are ruled out.
                    Enable this option to ignore the backend server ping max player threshold.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> PING_SERVERS =
            new ConfigurationKey<>(
                    "ping-servers",
                    false,
                    """
                    (Proxy Only) Whether to actively ping backend servers to verify online status and player counts.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> FALLBACK =
            new ConfigurationKey<>(
                    "fallback",
                    false,
                    """
                    (Proxy Only) Should the proxy automatically redirect players to a lobby if their current backend server shuts down?
                    If set to false, players will be disconnected with a kick message.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> HANDLE_BACKEND_KICKS =
            new ConfigurationKey<>(
                    "handle-backend-kicks",
                    true,
                    """
                    (Proxy Only) Should LibreLogin decide what happens to logged-in players kicked from a backend server?
                    Set to false to leave it to Velocity (the "try" list) or to fallback/balancer plugins; "fallback" is then ignored.
                    Logged-in players are never sent to a limbo server. Players who are not logged in are always disconnected.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> REMEMBER_LAST_SERVER =
            new ConfigurationKey<>(
                    "remember-last-server",
                    false,
                    """
                    (Proxy Only) Should the proxy remember and reconnect players to the last server/world they were on?
                    Not recommended for large or multi-lobby networks.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> ALLOW_PROXY_CONNECTIONS =
            new ConfigurationKey<>(
                    "allow-proxy-connections",
                    true,
                    """
                    (Paper Standalone Only) Verifies whether the client IP matches the Mojang session handshake IP.
                    Keep set to true unless the backend server is running behind a custom reverse proxy or VPN.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<String> DEFAULT_CRYPTO_PROVIDER =
            new ConfigurationKey<>(
                    "default-crypto-provider",
                    "Argon-2ID",
                    """
                    Default cryptographic algorithm used for hashing new passwords.
                    Available algorithms:
                      Argon-2ID - Default, modern hybrid memory-hard algorithm (Argon2id v1.3). Highly secure against GPU/ASIC attacks.
                      BCrypt-2A - Industry standard blowfish-based adaptive hashing scheme ($2a$).
                      SCrypt    - Memory-hard cryptographic key derivation function.
                      PBKDF2    - NIST/OWASP approved password-based key derivation function (HMAC-SHA256).
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<String> PROFILE_CONFLICT_RESOLUTION_STRATEGY =
            new ConfigurationKey<>(
                    "profile-conflict-resolution-strategy",
                    "BLOCK",
                    """
                    Policy for resolving profile collisions between offline (cracked) and online (Mojang premium) accounts:
                    BLOCK, USE_OFFLINE, OVERWRITE.
                    """,
                    (helper, key) -> {
                        var value = helper.getString(key);
                        // null falls back to the default; unknown values fail validation
                        return value == null
                                ? null
                                : ProfileConflictResolutionStrategy.valueOf(
                                                value.trim().toUpperCase(Locale.ROOT))
                                        .name();
                    });

    public static final ConfigurationKey<String> NEW_UUID_CREATOR =
            new ConfigurationKey<>(
                    "new-uuid-creator",
                    "CRACKED",
                    """
                    Method used to generate player UUIDs for newly registered accounts:
                    CRACKED, MOJANG, RANDOM.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<Boolean> AUTO_REGISTER =
            new ConfigurationKey<>(
                    "auto-register",
                    false,
                    """
                    Automatically register players joining with verified premium nicknames without prompting for password setup.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Integer> SECONDS_TO_AUTHORIZE =
            new ConfigurationKey<>(
                    "seconds-to-authorize",
                    60,
                    """
                    Maximum duration in seconds allowed for a player to complete /login or /register before being disconnected.
                    Set to 0 or -1 to disable.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Integer> MAX_LOGIN_ATTEMPTS =
            new ConfigurationKey<>(
                    "max-login-attempts",
                    3,
                    """
                    Maximum number of incorrect password attempts before the player is disconnected.
                    Set to -1 to disable.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Integer> MILLISECONDS_TO_EXPIRE_LOGIN_ATTEMPTS =
            new ConfigurationKey<>(
                    "milliseconds-to-refresh-login-attempts",
                    30000,
                    """
                    Cooldown window in milliseconds before failed password attempt counters reset.
                    Changing it requires a restart; /librelogin reload does not apply it.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Integer> MINIMUM_PASSWORD_LENGTH =
            new ConfigurationKey<>(
                    "minimum-password-length",
                    6,
                    """
                    Minimum allowed character length for passwords. Set to -1 to disable.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Boolean> FORBIDDEN_PASSWORDS_DOWNLOAD =
            new ConfigurationKey<>(
                    "forbidden-passwords-download",
                    true,
                    """
                    Download the community list of forbidden passwords into forbidden-passwords-remote.txt on start and reload.
                    Your own forbidden-passwords.txt is never modified; both lists are combined.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<String> PASSWORD_REGEX =
            new ConfigurationKey<>(
                    "password-regex",
                    "",
                    """
                    Optional regular expression pattern that passwords must match (leave empty to disable).
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<Boolean> REQUIRE_PASSWORD_CONFIRMATION =
            new ConfigurationKey<>(
                    "require-password-confirmation",
                    true,
                    """
                    Whether player registration requires typing the password twice for confirmation.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> ALLOW_PLAYER_UNREGISTER =
            new ConfigurationKey<>(
                    "allow-player-unregister",
                    false,
                    """
                    Whether players are allowed to unregister their own account using /unregister <password>.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Integer> MINIMUM_USERNAME_LENGTH =
            new ConfigurationKey<>(
                    "minimum-username-length",
                    3,
                    """
                    Minimum character length required for usernames. Set to 0 or lower to disable.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Integer> IP_LIMIT =
            new ConfigurationKey<>(
                    "ip-limit",
                    -1,
                    """
                    Maximum number of registered accounts allowed per public IP address. Set to -1 to disable.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Boolean> USE_TITLES =
            new ConfigurationKey<>(
                    "use-titles",
                    true,
                    """
                    Display on-screen Title and Subtitle reminders to players awaiting authentication.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> USE_ACTION_BAR =
            new ConfigurationKey<>(
                    "use-action-bar",
                    false,
                    """
                    Display Action Bar reminders (above hotbar) to players awaiting authentication.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> USE_BOSS_BAR =
            new ConfigurationKey<>(
                    "use-boss-bar",
                    false,
                    """
                    Display a boss bar to players awaiting authentication, counting down the time left (seconds-to-authorize).
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Integer> MILLISECONDS_TO_REFRESH_NOTIFICATION =
            new ConfigurationKey<>(
                    "milliseconds-to-refresh-notification",
                    10000,
                    """
                    Interval in milliseconds between repetitive chat and title authentication reminders. Changing it requires a restart; /librelogin reload does not apply it.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Integer> LOGIN_HISTORY_SIZE =
            new ConfigurationKey<>(
                    "login-history-size",
                    10,
                    """
                    How many recent logins are kept per account, shown by /librelogin user history: date, how the player logged in and the IP address, stored as set by privacy.ip-storage-mode. 0 stops recording. Erased with the account by /librelogin user forget and user delete.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Long> SESSION_TIMEOUT =
            new ConfigurationKey<>(
                    "session-timeout",
                    43200L,
                    """
                    Duration in seconds before an authenticated session expires (0 = disabled, requires password on every join).
                    """,
                    ConfigurateHelper::getLong);

    public static final ConfigurationKey<?> LOGIN_SECURITY =
            ConfigurationKey.getComment(
                    "login-security",
                    """
                    Global rate limiting per IP address to defend against distributed credential stuffing.
                    """);

    public static final ConfigurationKey<Integer> MAX_IP_LOGIN_ATTEMPTS =
            new ConfigurationKey<>(
                    "login-security.max-ip-login-attempts",
                    10,
                    """
                    Maximum failed authentication attempts allowed from a single IP across all accounts within the time window.
                    Set to -1 to disable IP-level rate limiting.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Long> IP_ATTEMPTS_EXPIRE_MILLIS =
            new ConfigurationKey<>(
                    "login-security.ip-attempts-expire-millis",
                    60000L,
                    """
                    Expiration window in milliseconds for tracked failed IP attempts.
                    Changing it requires a restart; /librelogin reload does not apply it.
                    """,
                    ConfigurateHelper::getLong);

    public static final ConfigurationKey<?> PRIVACY =
            ConfigurationKey.getComment(
                    "privacy",
                    """
                    Player IP address storage, GDPR anonymization, and automated data retention policies.
                    """);

    public static final ConfigurationKey<String> IP_STORAGE_MODE =
            new ConfigurationKey<>(
                    "privacy.ip-storage-mode",
                    "PLAIN",
                    """
                    IP address storage mode in database records: PLAIN or HASHED.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<String> IP_HASH_SALT =
            new ConfigurationKey<>(
                    "privacy.ip-hash-salt",
                    "change-this-to-a-secure-random-secret",
                    """
                    Secret salt key used for calculating HMAC-SHA256 IP hashes.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<Integer> AUTO_PURGE_INACTIVE_DAYS =
            new ConfigurationKey<>(
                    "privacy.auto-purge-inactive-days",
                    0,
                    """
                    Automatic retention purge threshold in days.
                    Stale accounts inactive for longer than this period are automatically removed on server startup.
                    Set to 0 to disable automatic retention purging.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<?> DATABASE =
            ConfigurationKey.getComment(
                    "database",
                    """
                    Primary persistence storage configuration for user credentials and profiles. Changes to this section require a restart; /librelogin reload does not apply them.
                    """);

    public static final ConfigurationKey<String> DATABASE_TYPE =
            new ConfigurationKey<>(
                    "database.type",
                    "librelogin-sqlite",
                    """
                    Selected database storage driver: librelogin-sqlite, librelogin-mysql, librelogin-postgresql.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<?> MIGRATION =
            ConfigurationKey.getComment(
                    "migration",
                    """
                    One-time migration system to import legacy user credentials from other authentication plugins.
                    """);

    public static final ConfigurationKey<Boolean> MIGRATION_ON_NEXT_STARTUP =
            new ConfigurationKey<>(
                    "migration.on-next-startup",
                    false,
                    """
                    Execute database migration on the next startup.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<String> MIGRATION_TYPE =
            new ConfigurationKey<>(
                    "migration.type",
                    "authme-sqlite",
                    """
                    Source migration format:
                    authme-mysql, authme-sqlite, authme-postgresql,
                    fastlogin-mysql, fastlogin-sqlite,
                    loginto-mysql, loginto-sqlite,
                    navauth-mysql, navauth-sqlite, navauth-postgresql,
                    librelogin-migration-mysql, librelogin-migration-sqlite, librelogin-migration-postgresql.
                    NavAuth H2 databases must first be converted with NavAuth's own database type migration.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<String> MIGRATION_MYSQL_OLD_DATABASE_TABLE =
            new ConfigurationKey<>(
                    "migration.old-database.mysql.table",
                    "user-data",
                    """
                    The table name of the old MySQL database to migrate from.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<String> MIGRATION_POSTGRESQL_OLD_DATABASE_TABLE =
            new ConfigurationKey<>(
                    "migration.old-database.postgresql.table",
                    "user-data",
                    """
                    The table name of the old PostgreSQL database to migrate from.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<?> TOTP =
            ConfigurationKey.getComment(
                    "totp",
                    """
                    RFC 6238 Time-Based One-Time Password (TOTP) two-factor authentication subsystem.
                    """);

    public static final ConfigurationKey<Boolean> TOTP_ENABLED =
            new ConfigurationKey<>(
                    "totp.enabled",
                    true,
                    """
                    Enable TOTP 2FA (/2fa, /2fa confirm). Changing it requires a restart; /librelogin reload does not apply it.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<String> TOTP_LABEL =
            new ConfigurationKey<>(
                    "totp.label",
                    "LibreLogin Next Network",
                    """
                    Display issuer label shown in authenticator apps (e.g. Google Authenticator, 2FAS, Aegis, Microsoft Authenticator). Standard RFC 6238 compatible with all TOTP apps.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<Integer> TOTP_DELAY =
            new ConfigurationKey<>(
                    "totp.delay",
                    1000,
                    """
                    Delay in milliseconds before projecting the in-game QR code map to the player's inventory.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Integer> TOTP_RECOVERY_CODES =
            new ConfigurationKey<>(
                    "totp.recovery-codes",
                    10,
                    """
                    How many single-use recovery codes a player gets when enabling 2FA (shown on the disconnect screen, regenerated with /2fa codes). Each one can replace the 2FA code once, for example after losing the phone. 0 disables recovery codes.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<?> DIALOGS =
            ConfigurationKey.getComment(
                    "dialogs",
                    """
                    Login and registration dialogs (Minecraft 1.21.6+). Bedrock players joining through Geyser without Floodgate get them as forms.
                    Requires PacketEvents (always installed on Paper, optional on Velocity) and, on Paper, a 1.21.6+ server. Other players keep using /login and /register in chat.
                    """);

    public static final ConfigurationKey<Boolean> DIALOGS_ENABLED =
            new ConfigurationKey<>(
                    "dialogs.enabled",
                    false,
                    """
                    Show a login or registration dialog to players who can display it (with a \"Forgot password?\" button when email is enabled), and open a dialog for /changepassword and /unregister typed without arguments. The chat prompt and all commands still work.
                    Changing it requires a restart; /librelogin reload does not apply it.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<?> BEDROCK =
            ConfigurationKey.getComment(
                    "bedrock",
                    """
                    Bedrock players joining through Floodgate. They are authorized automatically and have no account.
                    """);

    public static final ConfigurationKey<Boolean> BEDROCK_SAVE_PLAYERS =
            new ConfigurationKey<>(
                    "bedrock.save-players",
                    false,
                    """
                    Save the name, UUID, first and last join and IP of Floodgate players in the librepremium_bedrock table, shown by /librelogin user info and user alts, and their joins in the login history (login-history-size). It does not change how they log in.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<?> MAIL =
            ConfigurationKey.getComment(
                    "mail",
                    """
                    Asynchronous SMTP mail service for self-service player password recovery (/email).
                    """);

    public static final ConfigurationKey<Boolean> MAIL_ENABLED =
            new ConfigurationKey<>(
                    "mail.enabled",
                    false,
                    """
                    Enable email recovery features. Changing it requires a restart; /librelogin reload does not apply it.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<String> MAIL_HOST =
            new ConfigurationKey<>(
                    "mail.host",
                    "smtp.gmail.com",
                    """
                    The host of the SMTP server.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<Integer> MAIL_PORT =
            new ConfigurationKey<>(
                    "mail.port",
                    587,
                    """
                    The port of the SMTP server. 465 uses TLS from the start and 587 requires STARTTLS, both with certificate verification.
                    Any other port uses STARTTLS when the server offers it, without certificate verification, and plain text otherwise.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<String> MAIL_USERNAME =
            new ConfigurationKey<>(
                    "mail.username",
                    "username",
                    """
                    The username used to log in to the SMTP server.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<String> MAIL_PASSWORD =
            new ConfigurationKey<>(
                    "mail.password",
                    "password",
                    """
                    The password used to log in to the SMTP server.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<String> MAIL_SENDER =
            new ConfigurationKey<>(
                    "mail.sender",
                    "LibreLogin Next Network",
                    """
                    Display sender name shown in email client inboxes.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<String> MAIL_EMAIL =
            new ConfigurationKey<>(
                    "mail.email",
                    "noreply@example.com",
                    """
                    The 'From' sender email address.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<Boolean> MAIL_REQUIRE_EMAIL =
            new ConfigurationKey<>(
                    "mail.require-email",
                    false,
                    """
                    Require a verified email address before a player can play. After the right password (login or registration), players without one must enter an address and the code sent to it. Applies to existing accounts too; premium and Bedrock players are not affected, and the librelogin.bypass.email permission skips it. Needs mail.enabled.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Integer> MAIL_MAX_ACCOUNTS_PER_EMAIL =
            new ConfigurationKey<>(
                    "mail.max-accounts-per-email",
                    1,
                    """
                    How many accounts can share the same email address. -1 disables the limit.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<List<String>> MAIL_BLOCKED_DOMAINS =
            new ConfigurationKey<>(
                    "mail.blocked-domains",
                    List.of(),
                    """
                    Email domains players cannot use (for example disposable email services). A domain also blocks its subdomains; case does not matter.
                    Example: blocked-domains=["mailinator.com", "guerrillamail.com", "10minutemail.com", "yopmail.com", "tempmail.com"]
                    """,
                    ConfigurateHelper::getStringList);

    public static final ConfigurationKey<String> MAIL_BLOCKED_DOMAINS_URL =
            new ConfigurationKey<>(
                    "mail.blocked-domains-url",
                    "",
                    """
                    An https:// address of a list of blocked domains, one per line (lines starting with # are skipped). It is downloaded on start and on /librelogin reload into blocked-domains-remote.txt and combined with blocked-domains; if the download fails, the last downloaded copy is used. Only names with a dot are read, so the list cannot block a whole top-level domain. Whoever controls the list decides which addresses are refused: use a source you trust. Empty disables it.
                    Example: https://raw.githubusercontent.com/disposable-email-domains/disposable-email-domains/main/disposable_email_blocklist.conf
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<?> DISCORD =
            ConfigurationKey.getComment(
                    "discord",
                    """
                    Discord integration: account linking, login approval, login alerts, password reset codes and staff notices.
                    Create a bot at https://discord.com/developers/applications, copy its token and invite it to your Discord server.
                    Changing this section requires a restart; /librelogin reload does not apply it.
                    """);

    public static final ConfigurationKey<Boolean> DISCORD_ENABLED =
            new ConfigurationKey<>(
                    "discord.enabled",
                    false,
                    """
                    Enable the Discord integration.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<String> DISCORD_TOKEN =
            new ConfigurationKey<>(
                    "discord.token",
                    "",
                    """
                    The bot token. Keep it secret; you can read it from an environment variable with ${?DISCORD_TOKEN}.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<String> DISCORD_GUILD_ID =
            new ConfigurationKey<>(
                    "discord.guild-id",
                    "",
                    """
                    The ID of your Discord server, where /link and /unlink are registered. Empty registers them globally (they also work in direct messages with the bot).
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<Boolean> DISCORD_RUN_BOT =
            new ConfigurationKey<>(
                    "discord.run-bot",
                    true,
                    """
                    Whether this server runs the bot. With several proxies on Redis, enable it on exactly one: the others send their Discord messages through it.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> DISCORD_REQUIRE_LINK =
            new ConfigurationKey<>(
                    "discord.require-link",
                    false,
                    """
                    Require a linked Discord account before playing. After the password, players without one get a code to type with /link on Discord. Premium and Bedrock players and the librelogin.bypass.discord permission skip it.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> DISCORD_TWO_FACTOR =
            new ConfigurationKey<>(
                    "discord.two-factor",
                    true,
                    """
                    Let players require their approval on Discord for every login (/auth 2fa on). With 2FA enabled too, the 2FA code still works instead.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> DISCORD_LOGIN_ALERTS =
            new ConfigurationKey<>(
                    "discord.login-alerts",
                    true,
                    """
                    Whether newly linked accounts get a Discord message at every login, with a Not me button that ends the session. Players can change it with /auth alerts.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Integer> DISCORD_APPROVAL_TIMEOUT_SECONDS =
            new ConfigurationKey<>(
                    "discord.approval-timeout-seconds",
                    60,
                    """
                    How long a login waits for the approval on Discord before the player is disconnected.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<String> DISCORD_STAFF_WEBHOOK_URL =
            new ConfigurationKey<>(
                    "discord.staff-webhook-url",
                    "",
                    """
                    A Discord webhook URL for staff notices: lockouts after too many failed attempts, logins denied on Discord and Not me reports. Empty disables it. Works without the bot.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<Boolean> DISCORD_STAFF_WEBHOOK_REGISTRATIONS =
            new ConfigurationKey<>(
                    "discord.staff-webhook-registrations",
                    false,
                    """
                    Also post every new registration to the staff webhook.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> REDIS_ENABLED =
            new ConfigurationKey<>(
                    "redis.enabled",
                    false,
                    """
                    Enable Redis distributed synchronization. Changes to the redis section require a restart; /librelogin reload does not apply them.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<String> REDIS_HOST =
            new ConfigurationKey<>(
                    "redis.host",
                    "127.0.0.1",
                    """
                    Hostname or IP address of the Redis server.
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<Integer> REDIS_PORT =
            new ConfigurationKey<>(
                    "redis.port",
                    6379,
                    """
                    Port of the Redis server.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<String> REDIS_USERNAME =
            new ConfigurationKey<>(
                    "redis.username",
                    "",
                    """
                    Redis username (leave empty if your Redis uses standard password authentication without ACL users).
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<String> REDIS_PASSWORD =
            new ConfigurationKey<>(
                    "redis.password",
                    "",
                    """
                    Redis authentication password (leave empty for unauthenticated).
                    """,
                    ConfigurateHelper::getString);

    public static final ConfigurationKey<Integer> REDIS_DATABASE =
            new ConfigurationKey<>(
                    "redis.database",
                    0,
                    """
                    Redis logical database index (0-15).
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Boolean> REDIS_SSL =
            new ConfigurationKey<>(
                    "redis.ssl",
                    false,
                    """
                    Whether to enable SSL/TLS encryption for Redis connections.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Integer> REDIS_TIMEOUT_MS =
            new ConfigurationKey<>(
                    "redis.timeout-ms",
                    2000,
                    """
                    Redis command timeout in milliseconds.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Integer> REDIS_HEARTBEAT_INTERVAL_SECONDS =
            new ConfigurationKey<>(
                    "redis.heartbeat-interval-seconds",
                    15,
                    """
                    Interval in seconds between node presence heartbeats.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Integer> REDIS_KEY_TTL_SECONDS =
            new ConfigurationKey<>(
                    "redis.key-ttl-seconds",
                    45,
                    """
                    Key time-to-live in seconds for active player presence records in Redis.
                    """,
                    ConfigurateHelper::getInt);

    public static final ConfigurationKey<Boolean> CHECK_FOR_UPDATES =
            new ConfigurationKey<>(
                    "check-for-updates",
                    true,
                    """
                    Check GitHub for newer releases (pre-releases included) on startup.
                    """,
                    ConfigurateHelper::getBoolean);

    public static final ConfigurationKey<Boolean> DEBUG =
            new ConfigurationKey<>(
                    "debug",
                    false,
                    """
                    Enable verbose diagnostic logging in console for troubleshooting.
                    """,
                    ConfigurateHelper::getBoolean);
}
