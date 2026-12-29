/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common;

import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import xyz.kyngs.librelogin.api.Logger;
import xyz.kyngs.librelogin.api.PlatformHandle;
import xyz.kyngs.librelogin.api.crypto.CryptoProvider;
import xyz.kyngs.librelogin.api.database.ReadWriteDatabaseProvider;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.premium.PremiumUser;
import xyz.kyngs.librelogin.api.server.ServerHandler;
import xyz.kyngs.librelogin.api.server.ServerPing;
import xyz.kyngs.librelogin.common.authorization.AuthenticAuthorizationProvider;
import xyz.kyngs.librelogin.common.config.HoconMessages;
import xyz.kyngs.librelogin.common.config.HoconPluginConfiguration;
import xyz.kyngs.librelogin.common.config.key.ConfigurationKey;
import xyz.kyngs.librelogin.common.crypto.BCrypt2ACryptoProvider;
import xyz.kyngs.librelogin.common.database.AuthenticUser;
import xyz.kyngs.librelogin.common.database.connector.AuthenticSQLiteDatabaseConnector;
import xyz.kyngs.librelogin.common.database.provider.LibreLoginSQLiteDatabaseProvider;
import xyz.kyngs.librelogin.common.dialog.AuthDialogs;
import xyz.kyngs.librelogin.common.discord.DiscordManager;
import xyz.kyngs.librelogin.common.event.AuthenticEventProvider;
import xyz.kyngs.librelogin.common.image.AuthenticImageProjector;
import xyz.kyngs.librelogin.common.listener.LoginTryListener;
import xyz.kyngs.librelogin.common.premium.AuthenticPremiumProvider;
import xyz.kyngs.librelogin.common.util.CancellableTask;
import xyz.kyngs.librelogin.lib.adventure.audience.Audience;
import xyz.kyngs.librelogin.lib.adventure.text.Component;

/**
 * LibreLogin without a platform, on a real SQLite file: players are {@link Player} objects and
 * servers are their names.
 */
public final class TestPlugin extends AuthenticLibreLogin<TestPlugin.Player, String>
        implements AutoCloseable {

    /** A connected player; {@code host} is the address typed in the client. */
    public record Player(UUID uuid, String name, String host) {}

    public final Set<Player> online = ConcurrentHashMap.newKeySet();
    public final Set<UUID> bedrock = ConcurrentHashMap.newKeySet();
    public final Set<String> servers = ConcurrentHashMap.newKeySet();
    public final Map<String, PremiumUser> mojang = new HashMap<>();
    public final List<Component> kicks = new CopyOnWriteArrayList<>();
    public final List<Player> authorizedPlayers = new CopyOnWriteArrayList<>();
    public final List<String> log = new CopyOnWriteArrayList<>();
    public final AuthenticSQLiteDatabaseConnector connector;
    public final LibreLoginSQLiteDatabaseProvider database;

    private final File folder;
    private final HoconPluginConfiguration configuration;
    private final HoconMessages messages;
    private final AuthenticEventProvider<Player, String> events;
    private final AuthenticPremiumProvider premium;
    private final LoginTryListener<Player, String> loginTries;
    private final AuthenticAuthorizationProvider<Player, String> authorization;
    private ServerHandler<Player, String> serverHandler;
    private DiscordManager<Player, String> discord;

    public TestPlugin(Path folder) throws Exception {
        this.folder = folder.toFile();
        logger = provideLogger();
        configuration = new HoconPluginConfiguration(logger, List.of());
        configuration.reload(this);
        // Read directly by some methods of the superclass, which sets it only while enabling.
        var field = AuthenticLibreLogin.class.getDeclaredField("configuration");
        field.setAccessible(true);
        field.set(this, configuration);
        messages = new HoconMessages(logger);
        messages.reload(this);
        registerCryptoProvider(new BCrypt2ACryptoProvider());
        connector = new AuthenticSQLiteDatabaseConnector(this, "database.properties.sqlite.");
        connector.connect();
        database = new LibreLoginSQLiteDatabaseProvider(connector, this);
        events = new AuthenticEventProvider<>(this);
        premium =
                new AuthenticPremiumProvider(this) {
                    @Override
                    public PremiumUser getUserForName(String name) {
                        return mojang.get(name);
                    }
                };
        loginTries = new LoginTryListener<>(this);
        authorization = new AuthenticAuthorizationProvider<>(this);
    }

    /** Must run before the key is first read: values are cached. */
    public void set(ConfigurationKey<?> key, Object value) {
        configuration.getHelper().set(key.key(), value);
    }

    public void setServerHandler(ServerHandler<Player, String> handler) {
        serverHandler = handler;
    }

    public void setDiscordManager(DiscordManager<Player, String> manager) {
        discord = manager;
    }

    /** Inserts an account; {@code password} may be null. */
    public User account(String name, UUID premium, String password) {
        var user =
                new AuthenticUser(
                        UUID.nameUUIDFromBytes(name.getBytes()),
                        premium,
                        password == null ? null : getDefaultCryptoProvider().createHash(password),
                        name,
                        new Timestamp(1000),
                        new Timestamp(1000),
                        null,
                        null,
                        null,
                        null,
                        null);
        database.insertUser(user);
        return user;
    }

    public Player join(User user) {
        var player = new Player(user.getUuid(), user.getLastNickname(), null);
        online.add(player);
        return player;
    }

    @Override
    public DiscordManager<Player, String> getDiscordManager() {
        return discord;
    }

    @Override
    public CryptoProvider getDefaultCryptoProvider() {
        return getCryptoProvider("BCrypt-2A");
    }

    @Override
    public void close() throws Exception {
        // Saves started by the test would keep the database file open.
        awaitSaves();
        connector.disconnect();
    }

    /** Waits for the saves running in the background. */
    public void awaitSaves() throws InterruptedException {
        var executor = (java.util.concurrent.ThreadPoolExecutor) EXECUTOR;
        while (executor != null
                && (executor.getActiveCount() > 0 || !executor.getQueue().isEmpty())) {
            Thread.sleep(10);
        }
    }

    @Override
    public Logger getLogger() {
        return logger;
    }

    @Override
    public HoconPluginConfiguration getConfiguration() {
        return configuration;
    }

    @Override
    public HoconMessages getMessages() {
        return messages;
    }

    @Override
    public ReadWriteDatabaseProvider getDatabaseProvider() {
        return database;
    }

    @Override
    public AuthenticEventProvider<Player, String> getEventProvider() {
        return events;
    }

    @Override
    public AuthenticPremiumProvider getPremiumProvider() {
        return premium;
    }

    @Override
    public LoginTryListener<Player, String> getLoginTryListener() {
        return loginTries;
    }

    @Override
    public AuthenticAuthorizationProvider<Player, String> getAuthorizationProvider() {
        return authorization;
    }

    @Override
    public ServerHandler<Player, String> getServerHandler() {
        return serverHandler;
    }

    @Override
    protected PlatformHandle<Player, String> providePlatformHandle() {
        return new Handle();
    }

    @Override
    protected Logger provideLogger() {
        return new Logger() {
            private void add(String level, String message) {
                log.add(level + " " + message);
            }

            @Override
            public void info(String message) {
                add("INFO", message);
            }

            @Override
            public void info(String message, Throwable throwable) {
                add("INFO", message);
            }

            @Override
            public void warn(String message) {
                add("WARN", message);
            }

            @Override
            public void warn(String message, Throwable throwable) {
                add("WARN", message);
            }

            @Override
            public void error(String message) {
                add("ERROR", message);
            }

            @Override
            public void error(String message, Throwable throwable) {
                add("ERROR", message);
            }

            @Override
            public void debug(String message) {}

            @Override
            public void debug(String message, Throwable throwable) {}
        };
    }

    @Override
    public CommandManager<?, ?, ?, ?, ?, ?> provideManager() {
        throw new UnsupportedOperationException();
    }

    @Override
    public Player getPlayerFromIssuer(CommandIssuer issuer) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Player getPlayerForUUID(UUID uuid) {
        return online.stream().filter(p -> p.uuid().equals(uuid)).findFirst().orElse(null);
    }

    @Override
    public boolean hasPermission(Player player, String permission) {
        return false;
    }

    @Override
    public void authorize(Player player, User user, Audience audience) {
        authorizedPlayers.add(player);
    }

    @Override
    public CancellableTask delay(Runnable runnable, long delayInMillis) {
        return () -> {};
    }

    @Override
    public CancellableTask repeat(Runnable runnable, long delayInMillis, long repeatInMillis) {
        return () -> {};
    }

    @Override
    public boolean pluginPresent(String pluginName) {
        return false;
    }

    @Override
    protected AuthenticImageProjector<Player, String> provideImageProjector() {
        return null;
    }

    @Override
    protected AuthDialogs<Player> provideAuthDialogs() {
        return null;
    }

    @Override
    public Audience getAudienceFromIssuer(CommandIssuer issuer) {
        return Audience.empty();
    }

    @Override
    public InputStream getResourceAsStream(String name) {
        return TestPlugin.class.getClassLoader().getResourceAsStream(name);
    }

    @Override
    public File getDataFolder() {
        return folder;
    }

    @Override
    public String getVersion() {
        return "0.0.0";
    }

    @Override
    public boolean fromFloodgate(UUID uuid) {
        return bedrock.contains(uuid);
    }

    @Override
    public boolean isPresent(UUID uuid) {
        return getPlayerForUUID(uuid) != null;
    }

    @Override
    public boolean multiProxyEnabled() {
        return false;
    }

    private final class Handle implements PlatformHandle<Player, String> {

        @Override
        public Audience getAudienceForPlayer(Player player) {
            return Audience.empty();
        }

        @Override
        public UUID getUUIDForPlayer(Player player) {
            return player.uuid();
        }

        @Override
        public CompletableFuture<Throwable> movePlayer(Player player, String to) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void kick(Player player, Component reason) {
            kicks.add(reason);
        }

        @Override
        public String getServer(String name, boolean limbo) {
            return servers.contains(name) ? name : null;
        }

        @Override
        public Class<String> getServerClass() {
            return String.class;
        }

        @Override
        public Class<Player> getPlayerClass() {
            return Player.class;
        }

        @Override
        public String getIP(Player player) {
            return "10.0.0.1";
        }

        @Override
        public ServerPing ping(String server) {
            return new ServerPing(100);
        }

        @Override
        public Collection<String> getServers() {
            return servers;
        }

        @Override
        public String getServerName(String server) {
            return server;
        }

        @Override
        public int getConnectedPlayers(String server) {
            return 0;
        }

        @Override
        public String getPlayersServerName(Player player) {
            return null;
        }

        @Override
        public String getPlayersVirtualHost(Player player) {
            return player == null ? null : player.host();
        }

        @Override
        public String getUsernameForPlayer(Player player) {
            return player.name();
        }

        @Override
        public String getPlatformIdentifier() {
            return "test";
        }

        @Override
        public ProxyData getProxyData() {
            return null;
        }
    }
}
