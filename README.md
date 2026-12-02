<p align="center">
  <img src=".github/assets/banner.svg" alt="LibreLogin Next: login, premium autologin and 2FA for Paper and Velocity" width="100%">
</p>

<p align="center">
  <a href="https://github.com/samupro-dev/LibreLoginNext/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/samupro-dev/LibreLoginNext/build.yml?branch=master&label=build&style=for-the-badge" alt="Build status"></a>
  <a href="https://github.com/samupro-dev/LibreLoginNext/releases/latest"><img src="https://img.shields.io/github/v/release/samupro-dev/LibreLoginNext?label=release&style=for-the-badge" alt="Latest release"></a>
  <a href="https://jitpack.io/#samupro-dev/LibreLoginNext"><img src="https://img.shields.io/jitpack/version/com.github.samupro-dev/LibreLoginNext?label=JitPack&style=for-the-badge" alt="JitPack"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MPL--2.0-orange?style=for-the-badge" alt="MPL-2.0 license"></a>
  <a href="https://discord.gg/rD8TZzSYZB"><img src="https://img.shields.io/badge/Discord-join-5865F2?logo=discord&logoColor=white&style=for-the-badge" alt="Discord"></a>
</p>

<h3 align="center">High-Concurrency Security. Zero-Latency Authentication.</h3>

<p align="center">
  The modern authentication suite engineered for Velocity 3.x/4.x proxies and standalone Paper networks.<br>
  Supporting Minecraft clients 1.7 through 26.3 with instant Mojang AutoLogin, in-game 2FA map projection on Velocity,<br>
  Redis clustering and GDPR-grade IP salting.
</p>

---

## Table of contents

- [Highlights](#highlights)
- [Core pillars](#core-pillars)
- [Reliability & performance](#reliability--performance)
- [Compatibility](#compatibility)
- [Installation](#installation)
- [Configuration](#configuration)
- [Commands & permissions](#commands--permissions)
- [Migrating from another plugin](#migrating-from-another-plugin)
- [Why LibreLogin Next?](#why-librelogin-next)
- [Why is the jar ~41 MB?](#why-is-the-jar-41-mb)
- [Developer API](#developer-api)
- [Building from source](#building-from-source)
- [About the project](#about-the-project)
- [Acknowledgments](#acknowledgments)
- [License](#license)

## Highlights

| | |
|---|---|
| 🛡️ **Cryptographic core** | Memory-hard password hashing: **Argon2id** by default, plus BCrypt-2A, SCrypt and PBKDF2, with constant-time verification against timing attacks. |
| 🗄️ **Zero-leak storage** | Managed connection pool for MySQL, MariaDB, PostgreSQL and SQLite, backed by in-memory L1 Caffeine caches with secondary indexes. |
| 🌐 **Redis cluster mesh** | RESP3 state synchronisation: non-blocking player presence tracking and real-time Pub/Sub cache eviction across proxies. |
| ⚠️ **Fail-closed circuit breaker** | After 3 consecutive database failures new logins are refused; a health probe re-enables them automatically once the database recovers. |

## Core pillars

### 🔑 Instant Mojang AutoLogin
Official Minecraft accounts log in automatically without typing a password, while cracked players are guided through secure registration.

- **Zero-click access** — premium accounts skip the password prompt and join the lobby instantly.
- **Spoof protection** — nobody can steal a registered nickname or join with different casing.
- **Conflict handling** — configurable strategies `BLOCK`, `USE_OFFLINE` or `OVERWRITE` when offline and premium names collide.
- **Required email (optional)** — with `mail.require-email = true`, players without a verified email must add one (address, then the code sent to it) before playing, existing accounts included. `mail.max-accounts-per-email` limits accounts per address and `mail.blocked-domains` (plus an optional downloaded list, `mail.blocked-domains-url`) refuses domains such as disposable email services; premium and Bedrock players and `librelogin.bypass.email` skip it.
- **Boss bar countdown (optional)** — `use-boss-bar = true` shows the time left to log in (`seconds-to-authorize`).

```text
Premium (Alex): verified Mojang session  ➜  instant lobby access
Cracked (Steve): unregistered account    ➜  guided to /register
```

### 🪟 Login and registration dialogs
Players on **Minecraft 1.21.6+** get a login or registration window instead of having to type commands: a password field (accounts with 2FA get a second window for the code), a confirm button and a disconnect button. Wrong passwords and other errors are shown in the same window, and while it is open the repeated chat reminders, titles and action bars are not sent.

- Bedrock players joining through **Geyser without Floodgate** get the same windows as Bedrock forms. Floodgate players are authorized automatically and never need to log in.
- Requires PacketEvents (always installed on Paper, optional on Velocity) and, on Paper, a 1.21.6+ server. Older clients keep using `/login` and `/register` in chat, which stay available for everyone.
- With email enabled, the login window has a **Forgot password?** button that sends the reset code and asks for the code and the new password.
- `/changepassword` and `/unregister` typed without arguments open a window too.
- With `mail.require-email`, windows also ask for the email address and the code sent to it.
- Off by default: enable with `dialogs.enabled = true` in `config.conf`; all texts are in the `dialog` section of `messages.conf`.
- The password is visible while it is typed in the window, as it is in chat.

### 📱 In-game 2FA map projection
On **Paper** and on **Velocity with [PacketEvents](https://modrinth.com/plugin/packetevents)**, players hold a generated Minecraft map that displays their 2FA QR code directly in-game — no need to switch windows or open a browser. On Velocity without PacketEvents (and for 1.7–1.13 clients) the secret key is shown in chat for manual entry.

- Works with Google Authenticator, Microsoft Authenticator, Authy and every TOTP app.
- Setup flow: **`/2fa`** ➜ hold the map / copy the key ➜ scan with your app ➜ **`/2fa confirm <code>`**.
- **Recovery codes** — enabling 2FA gives 10 single-use codes, shown on the disconnect screen, that replace the 2FA code once (for example after losing the phone). `/2fa codes <password>` makes new ones; they are stored hashed and `totp.recovery-codes` sets how many (`0` disables).

### 🔁 Multi-proxy synchronisation (Redis)
Connect multiple Velocity proxies into one unified network with instant cache updates and global player tracking.

- **Real-time sync** — password changes and 2FA activations propagate to every proxy simultaneously.
- **Global presence** — automatic heartbeats prevent duplicate sessions across proxies.
- **Global session control** — logging in on one proxy kicks the older session on any other proxy; staff commands act on the shared database.

### 💬 Discord integration
Off by default (`discord.enabled`, restart required). Create a bot in the [Discord developer portal](https://discord.com/developers/applications), put its token in `discord.token` (or `${?DISCORD_TOKEN}`) and invite it to your server; no privileged intents are needed.

- **Linking** — `/auth link` shows a code; the player types `/link <code>` on Discord (in your server or in a direct message to the bot). `/auth unlink <password>` or `/unlink` on Discord removes it.
- **Login approval** — with `/auth 2fa on <password>`, every login waits for **Approve** / **Deny** in a direct message. Accounts with 2FA can still use the 2FA code instead.
- **Login alerts** — on by default for new links (`/auth alerts on|off`): a message at every login with a **Not me** button that ends the session.
- **Password reset** — `/auth reset`, or **Forgot password?** in the login window, sends the reset code by direct message; `/email reset` sends it there too.
- **Required link** — `discord.require-link` (off by default) asks players without a link to link Discord before playing. Premium and Bedrock players and `librelogin.bypass.discord` skip it.
- **Staff webhook** — `discord.staff-webhook-url` posts lockouts, denied logins and "Not me" reports (and new accounts with `discord.staff-webhook-registrations`); it works without the bot.
- **Multi-proxy** — with Redis, enable `discord.run-bot` on exactly one proxy; the others send their Discord messages through it.

If the bot is offline, accounts with Discord login approval cannot log in unless they also have 2FA; staff can remove the link with `/librelogin user discord <name> unlink`.

### 🕶️ Privacy & GDPR compliance
- **Salted IP hashing** — IP addresses are hashed with HMAC-SHA256, so raw IPs never reach the database.
- **Right to be forgotten** — `/librelogin user forget <name>` permanently erases all records of a player, login history included.
- **Login history** — the last `login-history-size` logins per account (default 10, `0` stops recording), with IPs stored as `privacy.ip-storage-mode` says.
- **Automated account prune** — inactive profiles past your retention limit are cleaned up automatically.

## Reliability & performance

| Component | What it does |
|---|---|
| ⚡ **L1 in-memory cache** | Indexes users by UUID, case-insensitive nickname and Mojang premium UUID, with automatic synchronisation. |
| 🗃️ **HikariCP connection pool** | Strict leak-detection thresholds, server-side prepared-statement caches and safe query encapsulation on every supported database. |
| 🔒 **Fail-closed circuit breaker** | Continuously monitors database health. After 3 consecutive failures logins are refused instead of letting unauthenticated players through; a probe every 5 seconds re-enables them as soon as the database recovers. |

## Compatibility

| Platform | Versions | Status | Notes |
|---|---|:---:|---|
| **Velocity** | `3.x` & `4.x` | ✅ Primary target | Async non-blocking pipeline, in-game 2FA maps (with PacketEvents), Redis clustering. |
| **Paper** | `1.13.2` – `26.3` | ✅ Fully supported | Proxy detection, spawn-location handling, packet listeners, in-game 2FA maps (1.14+ clients). Requires **PacketEvents**. Paper 1.13.2 and 1.16.5 refuse Java 17 unless started with `-DPaper.IgnoreJavaVersion=true`; on 1.13.2 the server then logs a class conversion error for each plugin class, which does not affect the plugin. |
| **Client protocols** | `1.7` – `26.3` | ✅ Universal | Full authentication and session support. |
| **Bedrock Edition** | Floodgate `2.2.5+` | ✅ Compatible | Automatic Floodgate UUID detection and cracked/premium resolution bypass. Geyser players without Floodgate get the login dialogs as Bedrock forms. |
| **BungeeCord** | — | ❌ Not supported | Use Velocity instead. |
| **Java runtime** | 17 – 25 | ✅ Verified | Compiled to Java 17 bytecode; tested on JDK 17, 21 and 25. |

## Installation

### Velocity (network)
1. Download the latest LibreLogin Next jar from [SpigotMC](https://www.spigotmc.org/resources/139932/) or [build it yourself](#building-from-source).
2. Put the jar in the proxy's `plugins/` folder — **do not** install it on the backend servers. Add [PacketEvents](https://modrinth.com/plugin/packetevents) (Velocity build) to enable in-game 2FA QR maps and login dialogs.
3. Start the proxy once to generate the configuration.
4. Set the `limbo` server(s) where players authenticate and the `lobby` servers they are sent to afterwards.
5. Configure a shared database (MySQL/MariaDB or PostgreSQL) and, for multiple proxies, enable Redis.
6. Restart the proxy or run `/librelogin reload`.

### Paper (standalone server)
1. Install [PacketEvents](https://modrinth.com/plugin/packetevents) in `plugins/`.
2. Download LibreLogin Next from [SpigotMC](https://www.spigotmc.org/resources/139932/).
3. Drop the LibreLogin Next jar in `plugins/` and start the server once.
4. Edit `plugins/LibreLogin/config.conf`, then run `/librelogin reload`.

> [!TIP]
> Keep limbo servers in offline mode behind the proxy and make sure players cannot reach them directly.

## Configuration

Two HOCON files are generated on first start: **`config.conf`** (settings) and **`messages.conf`** (all player-facing text, with [MiniMessage](https://docs.advntr.dev/minimessage/format.html) formatting). Every option is documented inline.

```hocon
# LibreLogin Next - example configuration
default-crypto-provider = "Argon-2ID"
require-password-confirmation = true
allow-player-unregister = false
profile-conflict-resolution-strategy = "BLOCK"

redis {
  enabled = true
  host = "127.0.0.1"
  port = 6379
  password = "change-me"
}

privacy {
  ip-storage-mode = "HASHED"          # HMAC-SHA256
  ip-hash-salt = "<long-random-secret>"
  auto-purge-inactive-days = 90
}

session-timeout = 43200               # 12-hour session (0 = disabled)
```

| Key | Default | Description |
|---|---|---|
| `database.type` | `librelogin-sqlite` | `librelogin-sqlite`, `librelogin-mysql` or `librelogin-postgresql`. |
| `default-crypto-provider` | `Argon-2ID` | `Argon-2ID`, `BCrypt-2A`, `SCrypt` or `PBKDF2` for new passwords. |
| `auto-register` | `false` | Register premium players automatically without a password. |
| `session-timeout` | `43200` | Session length in seconds (`0` = always ask for the password). |
| `seconds-to-authorize` | `60` | Time a player has to log in before being kicked. |
| `max-login-attempts` | `3` | Wrong passwords allowed before kick. |
| `login-security.max-ip-login-attempts` | `10` | Failed attempts per IP across all accounts (`-1` = disabled). |
| `ip-limit` | `-1` | Max registered accounts per IP (`-1` = unlimited). |
| `minimum-password-length` | `6` | Minimum password length. |
| `privacy.ip-storage-mode` | `PLAIN` | `PLAIN` or `HASHED` (HMAC-SHA256 with `privacy.ip-hash-salt`). |
| `privacy.auto-purge-inactive-days` | `0` | Remove accounts inactive for N days (`0` = disabled). |
| `totp.enabled` | `true` | Enable `/2fa`. |
| `mail.enabled` | `false` | Enable e-mail password recovery (configure the `mail.*` SMTP settings). |
| `redis.enabled` | `false` | Sync sessions and presence across proxies. |

> [!WARNING]
> When using `ip-storage-mode = "HASHED"`, always replace the default `ip-hash-salt` with a long random secret.

## Commands & permissions

All permissions live under `librelogin.*`. **No permission is granted by default.**

### Player commands

| Command | Aliases | Syntax | Permission | Description |
|---|---|---|---|---|
| `/login` | `/l` | `<password> [2fa_code]` | `librelogin.command.login` | Log in to a registered account. |
| `/register` | `/reg` | `<password> [repeatPassword]` | `librelogin.command.register` | Register; the repeat is optional when confirmation is disabled. |
| `/unregister` | — | `<password>` | `librelogin.command.unregister` | Self-unregister and wipe credentials. |
| `/changepassword` | `/changepass` | `<oldPassword> <newPassword>` | `librelogin.command.changepassword` | Change your password. |
| `/premium` | — | `<password>` · `confirm` | `librelogin.command.premium` | Enable Mojang AutoLogin. |
| `/cracked` | — | `[password] [repeatPassword]` | `librelogin.command.cracked` | Disable AutoLogin; accounts without a password set one in the same step. |
| `/2fa` | `/totp` | — · `confirm <code>` · `disable <password>` | `librelogin.command.2fa` | Start TOTP setup, confirm it, or disable it after a password check. |
| `/email` | — | `set <address> <password>` · `verify <code>` · `reset` · `reset confirm <code> <newPass> <repeat>` | `librelogin.command.email` | Manage your recovery e-mail and reset your password. |
| `/auth` | — | — · `link` · `unlink <password>` · `2fa <on\|off> <password>` · `alerts <on\|off>` · `reset` · `reset confirm <code> <newPass> <repeat>` | `librelogin.command.auth` | Link Discord, turn login approval and alerts on or off, reset the password on Discord. |

### Staff commands — `/librelogin`

| Subcommand | Arguments | Permission | Description |
|---|---|---|---|
| `about` | — | — | Version, author and repository information. |
| `health` | — | `librelogin.admin.health` | Real-time platform diagnostics. |
| `dump` | — | `librelogin.admin.dump` | Generate a diagnostic JSON dump. |
| `reload` | `[config\|configuration\|messages]` | `librelogin.admin.reload` | Hot-reload `config.conf` and/or `messages.conf`. |
| `email test` | `<email>` | `librelogin.admin.email.test` | Send an SMTP test e-mail. |
| `user info` | `<name>` | `librelogin.admin.user.info` | Inspect a full user profile. |
| `user migrate` | `<name> <newName>` | `librelogin.admin.user.migrate` | Move credentials and records to a new nickname. |
| `user forget` | `<name>` | `librelogin.admin.user.forget` | Disconnect the player and permanently erase all data. |
| `user delete` | `<name>` | `librelogin.admin.user.delete` | Permanently delete the user record. |
| `user unregister` | `<name>` | `librelogin.admin.user.unregister` | Remove password, 2FA, premium link, stored IP and last login while keeping the record. |
| `user premium` | `<name>` | `librelogin.admin.user.premium` | Switch an account to Mojang AutoLogin. |
| `user cracked` | `<name>` | `librelogin.admin.user.cracked` | Switch an account back to password login. |
| `user register` | `<name> <password>` | `librelogin.admin.user.register` | Create and register an account. |
| `user login` | `<name>` | `librelogin.admin.user.login` | Force-authorise an online player. |
| `user remove2fa` | `<name>` | `librelogin.admin.user.remove2fa` | Remove the TOTP secret. |
| `user removeemail` | `<name>` | `librelogin.admin.user.removeemail` | Clear the recovery e-mail. |
| `user setemail` | `<name> <email>` | `librelogin.admin.user.setemail` | Set a recovery e-mail. |
| `user setpassword` | `<name> <password>` | `librelogin.admin.user.setpassword` | Change a user's password. |
| `user alts` | `<name>` | `librelogin.admin.user.alts` | List accounts sharing the same IP (or IP hash). |
| `user history` | `<name>` | `librelogin.admin.user.history` | Show the last logins (date, how, IP); `login-history-size` sets how many are kept. |
| `user discord` | `<name> [unlink]` | `librelogin.admin.user.discord` | Show the linked Discord account, or remove it. |

| Other permission | Description |
|---|---|
| `librelogin.limbo.access` | Lets an authenticated player teleport into a limbo world (Paper only). |
| `librelogin.bypass.discord` | Skips `discord.require-link`. |

## Migrating from another plugin

Import existing credentials and player history without downtime.

| Source | Tested version | What is imported |
|---|---|---|
| **AuthMeReloaded** | v6.0.1+ | BCrypt and Argon2 passwords converted to the standard format; SQLite, MySQL and PostgreSQL with automatic timestamp resolution. |
| **FastLogin** | v1.12+ | Premium UUID bindings, cracked account mappings and player history. |
| **LoginTo** | v4.1.0+ | Credentials, registration dates and password hashes. |
| **LibreLogin / LibreLoginProd** | any | Both modern and legacy database columns. |
| **NavAuth** | v0.3.0+ | UUIDs, premium bindings, BCrypt, Argon2, SHA and PBKDF2 passwords, 2FA secrets, join/last-seen dates and last IP; SQLite, MySQL/MariaDB and PostgreSQL. |

1. Set `migration.type` to one of `authme-sqlite`, `authme-mysql`, `authme-postgresql`, `fastlogin-sqlite`, `fastlogin-mysql`, `loginto-sqlite`, `loginto-mysql`, `navauth-sqlite`, `navauth-mysql`, `navauth-postgresql`, `librelogin-migration-sqlite`, `librelogin-migration-mysql`, `librelogin-migration-postgresql`.
2. Fill in the `migration.old-database` connection details and set `migration.on-next-startup = true`.
3. Restart. Legacy hashes (SHA-256, SHA-512, LogIt, NavAuth PBKDF2) stay verifiable and are upgraded to the default algorithm on the next login, so players keep their existing passwords.

> [!NOTE]
> Accounts whose password cannot be verified (unsupported hash, or a NavAuth 2FA-only account) are imported **locked**: the name stays reserved and the player data is kept, and an administrator unlocks the account with `/librelogin user setpassword`. The migration ends with a summary of read, imported, already present and skipped accounts.

> [!TIP]
> NavAuth's default H2 database is not supported directly: first convert it to SQLite, MySQL or PostgreSQL with NavAuth's own database type migration.

## Why LibreLogin Next?

| Feature | LibreLogin Next | Legacy LibreLogin | AuthMeReloaded | FastLogin | LoginTo |
|---|:---:|:---:|:---:|:---:|:---:|
| Velocity 3.x & 4.x | ✅ Native | 3.x only | Bukkit only | Hook only | Native |
| Paper 1.13.2 – 26.3 | ✅ Universal | Outdated | Patchy | Patchy | Basic |
| Redis multi-proxy mesh | ✅ | ❌ | MySQL only | Basic Bungee | ❌ |
| Fail-closed circuit breaker | ✅ | ❌ | ❌ | ❌ | ❌ |
| Salted IP privacy & GDPR forget | ✅ | Plaintext | Plaintext | Plaintext | Plaintext |
| In-game 2FA map projection | ✅ Dynamic QR | Legacy NBT | Chat only | ❌ | Basic |
| Self-contained shaded jar | ✅ | Runtime downloader | Mixed | Mixed | ✅ |
| Zero telemetry / tracking | ✅ | Telemetry | Telemetry | Telemetry | ✅ |

## Why is the jar ~41 MB?

Every dependency is **shaded and relocated directly into the jar** instead of being downloaded at runtime.

| | Runtime downloaders | LibreLogin Next |
|---|---|---|
| **Size** | ~5 MB stub + 20+ jars downloaded on boot | ~41 MB standalone jar (about 14 MB of it is the Discord bot library) |
| **Security** | Executes bytecode fetched over the network — exposed to mirror outages, DNS spoofing and compromised repositories. | Nothing is downloaded from Maven mirrors at startup. |
| **Startup** | Fails to boot if Maven Central or a mirror is slow, down or rate-limited. | Starts reliably in air-gapped, firewalled and Docker environments. |
| **Classpath** | Libraries injected into the shared classloader can cause `NoSuchMethodError` clashes. | Every library is relocated to `xyz.kyngs.librelogin.lib.*` — no conflicts with other plugins. |

The only network calls are the optional forbidden-password list download (`forbidden-passwords-download`) and the GitHub update check (`check-for-updates`), both can be disabled, plus Discord when the `discord` section is enabled.

## Developer API

The API is published on [JitPack](https://jitpack.io/#samupro-dev/LibreLoginNext). Use `compileOnly`: the classes are provided at runtime by the installed plugin.

```kotlin
repositories {
    maven("https://jitpack.io")
}

dependencies {
    compileOnly("com.github.samupro-dev.LibreLoginNext:API:0.26.5")
}
```

Adventure types in the API are relocated to `xyz.kyngs.librelogin.lib.adventure`.

Both platform bootstraps implement `LibreLoginProvider`, which exposes the `LibreLoginPlugin` instance (events, database, crypto providers and more).

```java
public void hook(LibreLoginPlugin<?, ?> plugin) {
    var events = plugin.getEventProvider();
    var types = events.getTypes();

    // Listen for player authorisations
    events.subscribe(types.authenticated, event -> {
        var user = event.getUser();
        plugin.getLogger().info("Authorized " + user.getLastNickname() + " via " + event.getReason());
    });

    // Audit password changes
    events.subscribe(types.passwordChange, event ->
            plugin.getLogger().warn("Password changed: " + event.getUser().getLastNickname()));
}
```

Available events: `authenticated`, `wrongPassword`, `passwordChange`, `premiumLoginSwitch`, `limboServerChoose`, `lobbyServerChoose`.

## Building from source

Requires **JDK 25** (bytecode targets Java 17).

```bash
git clone https://github.com/samupro-dev/LibreLoginNext.git
cd LibreLoginNext
./gradlew build shadowJar
```

The jar is written to `target/LibreLoginNext-<version>.jar`. Run `./gradlew spotlessApply` before opening a pull request.

| Module | Content |
|---|---|
| `API/` | Public API (`xyz.kyngs.librelogin.api`). |
| `Plugin/` | Paper and Velocity implementations and the shared core. |
| `Libraries/` | Relocated Adventure and Lettuce bundled in the jar. |

## About the project

**From private tool to public standard.** LibreLogin Next started as a private, in-house solution for a high-concurrency Minecraft server. Its architectural changes, security hardening and stability fixes proved useful well beyond that network, so it is now open source — a reliable, modern and maintained authentication plugin without bloat.

- 🤖 **AI-assisted development** — modern workflows with AI-assisted engineering and rigorous auditing speed up features, improve reliability and clear legacy architectural issues faster.
- 🤝 **Community driven** — pull requests are warmly welcome, whether you fix an edge case, add an integration or improve the docs.

Questions or feedback? **[Join our Discord](https://discord.gg/rD8TZzSYZB)**.

## Acknowledgments

This project stands on the shoulders of giants:

- **[LibreLoginProd](https://github.com/Navio1430/LibreLoginProd)** by Navio1430 — pioneering support for modern Minecraft versions and network architectures.
- **[LibreLogin](https://github.com/kyngs/LibreLogin)** by kyngs — the original plugin architecture and security foundation.
- **[Our contributors](https://github.com/samupro-dev/LibreLoginNext/graphs/contributors)** — everyone who submits pull requests, reports bugs and tests releases.

## License

LibreLogin Next is an open-source fork of LibreLoginProd, licensed under the **Mozilla Public License 2.0** — see [LICENSE](LICENSE).