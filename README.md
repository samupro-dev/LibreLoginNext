<p align="center">
  <img src=".github/assets/banner.png" alt="LibreLogin Next: login, premium autologin and 2FA for Paper and Velocity" width="100%">
</p>

<p align="center">
  <a href="https://github.com/samupro-dev/LibreLoginNext/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/samupro-dev/LibreLoginNext/build.yml?branch=master&label=build&style=for-the-badge" alt="Build status"></a>
  <a href="https://www.spigotmc.org/resources/139932/"><img src="https://img.shields.io/github/v/release/samupro-dev/LibreLoginNext?label=release&style=for-the-badge" alt="Latest release"></a>
  <a href="https://jitpack.io/#samupro-dev/LibreLoginNext"><img src="https://img.shields.io/jitpack/version/com.github.samupro-dev/LibreLoginNext?label=JitPack&style=for-the-badge" alt="JitPack"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MPL--2.0-orange?style=for-the-badge" alt="MPL-2.0 license"></a>
  <a href="https://discord.gg/rD8TZzSYZB"><img src="https://img.shields.io/badge/Discord-join-5865F2?logo=discord&logoColor=white&style=for-the-badge" alt="Discord"></a>
</p>

<p align="center">
  <b>Login, premium autologin and 2FA for Velocity networks and Paper servers.</b><br>
  <a href="https://www.spigotmc.org/resources/139932/">Download</a> ·
  <a href="https://stellarlabs.club/docs/librelogin-next">Docs</a> ·
  <a href="#-installation">Install</a> ·
  <a href="#-commands-and-permissions">Commands</a> ·
  <a href="#-migrating-from-another-plugin">Migrate</a> ·
  <a href="https://discord.gg/rD8TZzSYZB">Discord</a>
</p>

LibreLogin Next is an authentication plugin for **Velocity** 3.x/4.x proxies and standalone **Paper** 1.13.2 – 26.4.1 servers. Offline-mode players register and log in with a password. Players who own a paid Mojang account can turn on premium autologin and join without one. It is a fork of [LibreLoginProd](https://github.com/Navio1430/LibreLoginProd), itself based on [LibreLogin](https://github.com/kyngs/LibreLogin).

## ✨ Features

| | Feature | In short |
|---|---|---|
| 🔑 | **Passwords** | Argon2id by default, forbidden-password list, per-player and per-IP attempt limits, 12-hour remembered sessions. |
| 👑 | **Premium autologin** | `/premium` lets a paid account join without a password. Names are protected against case variations. |
| 🔐 | **Two-factor auth** | TOTP with any authenticator app, QR code on an in-game map, 10 single-use recovery codes. |
| 🪟 | **Login dialogs** | Login, register, 2FA and reset windows on 1.21.6+ clients, and Bedrock forms through Geyser. |
| 📧 | **Email** | Recovery address, password reset by code, optional mandatory email, blocked domains. |
| 💬 | **Discord** | Account linking, Approve/Deny login approval, login alerts, reset codes, staff webhook. |
| 🌐 | **Several proxies** | Redis Pub/Sub keeps caches and sessions in sync between proxies. |
| 🛡️ | **Storage and privacy** | SQLite, MySQL/MariaDB or PostgreSQL. Logins stop if the database fails. Optional hashed IPs and account erasure. |

<details>
<summary><b>Accounts and passwords</b></summary>

- Passwords are hashed with **Argon2id** by default. Set `default-crypto-provider` to use `BCrypt-2A`, `SCrypt` or `PBKDF2` instead. Hashes from older algorithms and imported plugins stay verifiable and are rehashed with the default on the next login.
- A list of forbidden passwords is downloaded on start (`forbidden-passwords-download`) and checked whenever a password is set: registration, password changes and resets, `/cracked` and staff commands.
- Wrong passwords are limited per player (`max-login-attempts`) and per IP across all accounts (`login-security.max-ip-login-attempts`). The IP limit is checked before the password, so a blocked IP can't keep guessing.
- Remembered sessions (`session-timeout`, 12 hours by default) let a player rejoin from the same IP without typing the password.
- Optional boss bar countdown of the time left to log in (`use-boss-bar`).

</details>

<details>
<summary><b>Premium autologin</b></summary>

A player with a paid account runs `/premium <password>` once and joins without a password from then on. Names are protected against case variations, and `profile-conflict-resolution-strategy` (`BLOCK`, `USE_OFFLINE` or `OVERWRITE`) decides what happens when an offline account and a premium account claim the same name.

</details>

<details>
<summary><b>Two-factor authentication</b></summary>

- `/2fa` starts TOTP setup for any authenticator app (Google Authenticator, Microsoft Authenticator, Authy, ...). On Paper, and on Velocity with [PacketEvents](https://modrinth.com/plugin/packetevents), 1.14+ clients receive the QR code as an in-game map. Other clients get the secret key in chat.
- Confirming 2FA generates single-use **recovery codes** (10 by default, `totp.recovery-codes`), shown on the disconnect screen and stored hashed. `/2fa codes <password>` replaces them.

</details>

<details>
<summary><b>Login dialogs</b></summary>

With `dialogs.enabled = true`, 1.21.6+ clients get login, registration, 2FA, email and password-reset windows instead of chat commands. Bedrock players joining through Geyser without Floodgate get the same steps as Bedrock forms. Dialogs need PacketEvents and, on Paper, a 1.21.6+ server. `/login` and `/register` keep working for everyone.

</details>

<details>
<summary><b>Email</b></summary>

With `mail.enabled` and the SMTP settings in the `mail` section, players add a recovery address with `/email set` and reset a forgotten password with a code sent by email.

- `mail.require-email` makes a verified address mandatory before playing, existing accounts included. Premium and Bedrock players skip it, and so does anyone with `librelogin.bypass.email`.
- `mail.max-accounts-per-email` caps the accounts per address (1 by default).
- `mail.blocked-domains` and `mail.blocked-domains-url` (an `https://` list downloaded on start and reload) refuse addresses on listed domains and their subdomains.

</details>

<details>
<summary><b>Discord</b></summary>

The `discord` section (off by default, restart required) runs a Discord bot built on JDA. It needs a bot token but no privileged intents. You can read the token from an environment variable with `token = ${?DISCORD_TOKEN}`.

- `/auth link <password>` shows a code that the player sends with `/link` on Discord. Each Discord account can link to one Minecraft account.
- `/auth 2fa on <password>` makes every login wait for **Approve** or **Deny** in a direct message. Accounts that also use TOTP can still log in with the 2FA code if the bot is offline.
- Login alerts with a **Not me** button that ends the session (`/auth alerts on|off`).
- Password reset codes by direct message (`/auth reset`, and the "Forgot password?" dialog).
- `discord.require-link` makes a linked account mandatory before playing.
- `discord.staff-webhook-url` posts lockouts, denied logins and "Not me" reports to a staff channel, and works without the bot.
- With several proxies, only the one with `discord.run-bot = true` connects the bot, and the others send their messages to it through Redis.

</details>

<details>
<summary><b>Networks with several proxies</b></summary>

With `redis.enabled`, proxies share cache invalidations and player presence over Redis Pub/Sub: a password or 2FA change on one proxy is seen by the others, and logging in on one proxy disconnects an older session on another.

</details>

<details>
<summary><b>Storage and privacy</b></summary>

- SQLite (default), MySQL/MariaDB or PostgreSQL through a HikariCP pool, with an in-memory cache of accounts by UUID, name and premium UUID.
- After 3 database failures in a row, new logins are refused. The plugin checks the database every 5 seconds and lets logins through again once it answers.
- `privacy.ip-storage-mode = "HASHED"` stores IP addresses as HMAC-SHA256 with `privacy.ip-hash-salt` instead of plain text.
- `/librelogin user forget <name>` erases an account and its login history, and `privacy.auto-purge-inactive-days` deletes inactive accounts on its own.
- `/librelogin user history <name>` lists the last logins of an account (`login-history-size`, 10 by default).
- No telemetry. Besides the database, Redis and SMTP servers you configure, the plugin connects to Discord (if enabled), to Mojang for premium name lookups (playerdb.co and minetools.eu only when Mojang does not answer), and to GitHub for the forbidden-password list and the update check. The downloads can each be turned off.

</details>

## 🧩 Compatibility

| Platform | Versions | Notes |
|---|---|---|
| Velocity | 3.x, 4.x | Install on the proxy only. [PacketEvents](https://modrinth.com/plugin/packetevents) is optional and enables 2FA maps and login dialogs. |
| Paper | 1.13.2 – 26.4.1 | Requires PacketEvents. |
| Clients | 1.7 – 26.4.1 | 2FA maps need 1.14+ clients, login dialogs 1.21.6+. |
| Bedrock | Floodgate 2.2.5+ | Floodgate players are authorized automatically. |
| Java | 17 or newer | Bytecode targets Java 17. |

BungeeCord is not supported.

## 🚀 Installation

Download the jar from [SpigotMC](https://www.spigotmc.org/resources/139932/) or the [releases](https://github.com/samupro-dev/LibreLoginNext/releases), or [build it](#-building-from-source).

**Velocity**

1. Put the jar in the proxy's `plugins/` folder, optionally with the Velocity build of PacketEvents. Do not install it on the backend servers.
2. Start the proxy once to generate `plugins/librelogin/config.conf` and `messages.conf`.
3. Set `limbo` (servers where players authenticate) and `lobby` (where they go afterwards), and a shared MySQL/MariaDB or PostgreSQL database if more than one proxy uses it.
4. Restart the proxy, or run `/librelogin reload` for changes that do not need a restart.

> [!TIP]
> Keep the limbo servers in offline mode behind the proxy and make sure players cannot connect to them directly.

**Paper**

1. Install [PacketEvents](https://modrinth.com/plugin/packetevents) in `plugins/`.
2. Add the LibreLogin Next jar and start the server once.
3. Edit `plugins/LibreLogin/config.conf`, then restart or run `/librelogin reload`.

## 🔧 Configuration

Two HOCON files are generated on first start: `config.conf` for settings and `messages.conf` for every player-facing text, written in [MiniMessage](https://docs.papermc.io/adventure/minimessage/format/). Each option is documented inline in the generated file, and options added by an update are appended automatically.

```hocon
database {
  type = "librelogin-mysql"
}

default-crypto-provider = "Argon-2ID"
session-timeout = 43200

privacy {
  ip-storage-mode = "HASHED"
  ip-hash-salt = "replace-with-a-long-random-secret"
}

discord {
  enabled = true
  token = ${?DISCORD_TOKEN}
}
```

> [!WARNING]
> With `ip-storage-mode = "HASHED"`, replace the default `ip-hash-salt` with a long random secret. Keep `discord.token` private, ideally by setting it through the environment variable.

<details>
<summary><b>Frequently changed options</b></summary>

| Key | Default | Description |
|---|---|---|
| `database.type` | `librelogin-sqlite` | `librelogin-sqlite`, `librelogin-mysql` (also MariaDB) or `librelogin-postgresql`. |
| `default-crypto-provider` | `Argon-2ID` | Algorithm for new hashes: `Argon-2ID`, `BCrypt-2A`, `SCrypt` or `PBKDF2`. |
| `auto-register` | `false` | Register premium players automatically. |
| `session-timeout` | `43200` | Remembered session length in seconds; `0` asks for the password on every join. |
| `seconds-to-authorize` | `60` | Time to log in before being kicked. |
| `max-login-attempts` | `3` | Wrong passwords before a kick. |
| `login-security.max-ip-login-attempts` | `10` | Failed attempts per IP across all accounts (`-1` disables). |
| `ip-limit` | `-1` | Registered accounts per IP (`-1` for no limit). |
| `minimum-password-length` | `6` | Minimum password length. |
| `require-password-confirmation` | `true` | `/register` asks for the password twice. |
| `totp.enabled` | `true` | Enables `/2fa`. |
| `dialogs.enabled` | `false` | Login dialogs for 1.21.6+ clients. |
| `use-boss-bar` | `false` | Boss bar countdown while not logged in. |
| `mail.enabled` | `false` | Email recovery; needs the SMTP settings in `mail`. |
| `discord.enabled` | `false` | Discord bot and webhook. |
| `redis.enabled` | `false` | Synchronisation across proxies. |
| `privacy.ip-storage-mode` | `PLAIN` | `PLAIN` or `HASHED`. |
| `privacy.auto-purge-inactive-days` | `0` | Delete accounts inactive for this many days (`0` disables). |
| `check-for-updates` | `true` | Checks GitHub releases on start. |

</details>

## 💬 Commands and permissions

Every permission is under `librelogin.*`, and **none is granted by default**: give players the `librelogin.command.*` permissions they need with your permission plugin.

| Command | Aliases | Arguments | Permission |
|---|---|---|---|
| `/login` | `/l` | `<password> [2fa_code]` | `librelogin.command.login` |
| `/register` | `/reg` | `<password> <passwordRepeat>` (repeat omitted when `require-password-confirmation = false`) | `librelogin.command.register` |
| `/changepassword` | `/changepass` | `<oldPassword> <newPassword>` | `librelogin.command.changepassword` |
| `/unregister` | | `<password>` | `librelogin.command.unregister` |
| `/premium` | | `<password>`, then `confirm` | `librelogin.command.premium` |
| `/cracked` | | `[password] [passwordRepeat]` | `librelogin.command.cracked` |
| `/2fa` | `/totp` | none, `confirm <code>`, `codes <password>`, `disable <password>` | `librelogin.command.2fa` |
| `/email` | | `set <address> [password]`, `verify <code>`, `reset`, `reset confirm <code> <password> <passwordRepeat>` | `librelogin.command.email` |
| `/auth` | | none (status), `link <password>`, `unlink <password>`, `2fa <on\|off> <password>`, `alerts <on\|off>`, `reset`, `reset confirm <code> <new_password> <new_password>` | `librelogin.command.auth` |

| Other permission | Effect |
|---|---|
| `librelogin.bypass.email` | Skips `mail.require-email`. |
| `librelogin.bypass.discord` | Skips `discord.require-link`. |
| `librelogin.limbo.access` | Lets an authenticated player enter a limbo world (Paper). |

<details>
<summary><b>Staff commands: <code>/librelogin</code></b></summary>

| Subcommand | Arguments | Permission |
|---|---|---|
| `about` | | |
| `health` | | `librelogin.admin.health` |
| `dump` | | `librelogin.admin.dump` |
| `reload` | `[config\|configuration\|messages]` | `librelogin.admin.reload` |
| `email test` | `<address>` | `librelogin.admin.email.test` |
| `user info` | `<name>` | `librelogin.admin.user.info` |
| `user history` | `<name>` | `librelogin.admin.user.history` |
| `user alts` | `<name>` | `librelogin.admin.user.alts` |
| `user migrate` | `<name> <newName>` | `librelogin.admin.user.migrate` |
| `user register` | `<name> <password>` | `librelogin.admin.user.register` |
| `user login` | `<name>` | `librelogin.admin.user.login` |
| `user setpassword` | `<name> <newPassword>` | `librelogin.admin.user.setpassword` |
| `user setemail` | `<name> <email>` | `librelogin.admin.user.setemail` |
| `user removeemail` | `<name>` | `librelogin.admin.user.removeemail` |
| `user premium` | `<name>` | `librelogin.admin.user.premium` |
| `user cracked` | `<name>` | `librelogin.admin.user.cracked` |
| `user remove2fa` | `<name>` | `librelogin.admin.user.remove2fa` |
| `user discord` | `<name> [unlink]` | `librelogin.admin.user.discord` |
| `user unregister` | `<name>` | `librelogin.admin.user.unregister` |
| `user delete` | `<name>` | `librelogin.admin.user.delete` |
| `user forget` | `<name>` | `librelogin.admin.user.forget` |

`user unregister` removes the password, 2FA, premium link and Discord link but keeps the account. `user delete` removes the record. `user forget` deletes it too, and also kicks the player and erases the login history and archived copies.

</details>

## 📦 Migrating from another plugin

| Source | `migration.type` | Imported |
|---|---|---|
| AuthMeReloaded | `authme-sqlite`, `authme-mysql`, `authme-postgresql` | Accounts, password hashes and premium accounts (AuthMe 6). |
| FastLogin | `fastlogin-sqlite`, `fastlogin-mysql` | Premium flags of existing accounts. |
| LoginTo | `loginto-sqlite`, `loginto-mysql` | Accounts, registration dates and password hashes. |
| NavAuth | `navauth-sqlite`, `navauth-mysql`, `navauth-postgresql` | Accounts, premium bindings, password hashes, 2FA secrets, dates and last IP. |
| LibreLogin / LibreLoginProd | `librelogin-migration-sqlite`, `-mysql`, `-postgresql` | Everything, including 2FA recovery codes and Discord links. |

1. Set `migration.type`, fill in `migration.old-database` and set `migration.on-next-startup = true`.
2. Restart. The migration logs a summary of read, imported, already present and skipped accounts.

> [!NOTE]
> Accounts whose password cannot be verified (an unsupported hash, or a NavAuth account with 2FA only) are imported locked: the name stays reserved and an administrator unlocks the account with `/librelogin user setpassword`. NavAuth's default H2 database has to be converted to SQLite, MySQL or PostgreSQL with NavAuth first.

## 💻 Developer API

The API is published on [JitPack](https://jitpack.io/#samupro-dev/LibreLoginNext). Add it as `compileOnly`: the installed plugin provides the classes at runtime.

```kotlin
repositories {
    maven("https://jitpack.io")
}

dependencies {
    compileOnly("com.github.samupro-dev.LibreLoginNext:API:0.26.7")
}
```

`LibreLoginApi.get()` returns the running `LibreLoginPlugin` instance on both platforms (`LibreLoginApi.find()` returns an `Optional`). On Paper the instance is also registered in Bukkit's `ServicesManager` as `LibreLoginPlugin`. It gives access to the event provider, the database provider, the crypto providers and the account manager. Adventure types in the API are relocated to `xyz.kyngs.librelogin.lib.adventure`.

```java
public void hook(LibreLoginPlugin<?, ?> plugin) {
    var events = plugin.getEventProvider();
    var types = events.getTypes();

    events.subscribe(types.authenticated, event ->
            plugin.getLogger().info(event.getUser().getLastNickname() + " logged in via " + event.getReason()));

    events.subscribe(types.passwordChange, event ->
            plugin.getLogger().warn("Password changed: " + event.getUser().getLastNickname()));
}
```

Events: `authenticated`, `wrongPassword`, `passwordChange`, `register`, `unregister`, `premiumLoginSwitch`, `limboServerChoose`, `lobbyServerChoose`, `discordLink`.

## 🔨 Building from source

Building needs **JDK 25**. The jar it produces runs on Java 17.

```bash
git clone https://github.com/samupro-dev/LibreLoginNext.git
cd LibreLoginNext
./gradlew build
```

`build` runs the tests and the Spotless format check, and writes the plugin to `target/LibreLoginNext-<version>.jar`. Run `./gradlew spotlessApply` before opening a pull request.

| Module | Content |
|---|---|
| `API/` | Public API, `xyz.kyngs.librelogin.api`. |
| `Plugin/` | Shared core plus the Paper (`xyz.kyngs.librelogin.paper`) and Velocity (`xyz.kyngs.librelogin.velocity`) implementations. |
| `Libraries/` | Adventure and Lettuce, relocated and bundled in the jar. |

The jar is about 41 MB because every library is shaded and relocated under `xyz.kyngs.librelogin.lib` instead of being downloaded at startup. The SQLite driver, with native libraries for every OS, takes about 12 MB and the Discord libraries about 11 MB.

## 📜 Credits and license

LibreLogin Next builds on [LibreLoginProd](https://github.com/Navio1430/LibreLoginProd) by Navio1430 and [LibreLogin](https://github.com/kyngs/LibreLogin) by kyngs, with the help of [its contributors](https://github.com/samupro-dev/LibreLoginNext/graphs/contributors). Questions and feedback are welcome on [Discord](https://discord.gg/rD8TZzSYZB).

Licensed under the [Mozilla Public License 2.0](LICENSE).
