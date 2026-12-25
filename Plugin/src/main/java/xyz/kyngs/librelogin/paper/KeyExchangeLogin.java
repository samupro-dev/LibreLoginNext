/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.paper;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.reflection.Reflection;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientEncryptionResponse;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerApplyOptions;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerEncryptionRequest;
import io.netty.channel.Channel;
import io.netty.util.AttributeKey;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import xyz.kyngs.librelogin.paper.protocol.ProtocolUtil;
import xyz.kyngs.librelogin.paper.protocol.SessionKeyExchange;

/**
 * Premium login for Minecraft 26.4+ servers, which replaced the RSA handshake with an X25519 key
 * exchange: Key, then the client's key and signature, then ApplyOptions and OptionsApplied, after
 * which both sides turn encryption on. Only created on 26.4+ servers, so its PacketEvents types
 * never load on older ones.
 */
final class KeyExchangeLogin {

    /** The server id vanilla sends in the Key packet and mixes into every derived key. */
    private static final String SERVER_NAME = "server";

    /**
     * Set by Paper (or a protocol plugin that rewrote the handshake) when the key exchange must be
     * signed with another protocol version than the server's.
     */
    private static final AttributeKey<Integer> KEY_EXCHANGE_PROTOCOL_VERSION =
            AttributeKey.valueOf("paper:key_exchange_protocol_version");

    private static volatile Method setEncryptionKey;

    private record KeyRequest(String username, UUID uuid, KeyPair keyPair, long salt) {}

    private record PendingEncryption(
            String username, UUID uuid, SessionKeyExchange.SessionKeys keys) {}

    private final PaperListeners listeners;
    private final PaperLibreLogin plugin;
    private final SecureRandom random = new SecureRandom();
    private final int serverProtocolVersion;
    private final Cache<InetSocketAddress, KeyRequest> keyRequests = newCache();
    private final Cache<InetSocketAddress, PendingEncryption> pendingEncryption = newCache();

    KeyExchangeLogin(PaperListeners listeners, PaperLibreLogin plugin) {
        this.listeners = listeners;
        this.plugin = plugin;
        // PacketEvents maps unknown newer releases (26.4.1 = 779) to the last one it knows, but the
        // client signs with the exact number, so read it from the server itself.
        this.serverProtocolVersion = serverProtocolVersion();
    }

    private static int serverProtocolVersion() {
        try {
            return (int)
                    Class.forName("net.minecraft.SharedConstants")
                            .getMethod("getProtocolVersion")
                            .invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException("Cannot read the server's protocol version", e);
        }
    }

    /** The protocol version vanilla signs the key exchange with on this connection. */
    private int keyExchangeProtocol(Object channel) {
        var override =
                channel instanceof Channel netty
                        ? netty.attr(KEY_EXCHANGE_PROTOCOL_VERSION).get()
                        : null;
        return Objects.requireNonNullElse(override, serverProtocolVersion);
    }

    private static <V> Cache<InetSocketAddress, V> newCache() {
        return Caffeine.newBuilder()
                .expireAfterWrite(2, TimeUnit.MINUTES)
                .maximumSize(10_000)
                .build();
    }

    /** Whether this packet is the OptionsApplied answer to an ApplyOptions this class sent. */
    boolean intercepts(PacketReceiveEvent event) {
        return event.getPacketType() == PacketType.Login.Client.OPTIONS_APPLIED
                && pendingEncryption.getIfPresent((InetSocketAddress) event.getUser().getAddress())
                        != null;
    }

    /** Whether a Key packet was sent to this connection and its answer is still awaited. */
    boolean hasKeyRequest(InetSocketAddress address) {
        return keyRequests.getIfPresent(address) != null;
    }

    void forget(InetSocketAddress address) {
        keyRequests.invalidate(address);
        pendingEncryption.invalidate(address);
    }

    /** Starts the exchange by sending the Key packet with a fresh X25519 key pair. */
    void sendRequest(String username, UUID uuid, User user, Object channel)
            throws GeneralSecurityException {
        var keyPair = SessionKeyExchange.generateKeyPair(random);
        long salt = random.nextLong();
        keyRequests.put(
                (InetSocketAddress) user.getAddress(),
                new KeyRequest(username, uuid, keyPair, salt));
        PacketEvents.getAPI()
                .getProtocolManager()
                .sendPacket(
                        channel,
                        new WrapperLoginServerEncryptionRequest(
                                salt, SERVER_NAME, keyPair.getPublic(), true));
    }

    /** Checks the client's key packet and session, then asks the client to apply encryption. */
    void handleResponse(PacketReceiveEvent event) {
        var user = event.getUser();
        var address = (InetSocketAddress) user.getAddress();
        var request = keyRequests.getIfPresent(address);
        if (request == null) {
            listeners.kick("kick.handshake-failed", "Illegal encryption state", user);
            return;
        }
        keyRequests.invalidate(address);

        var packet = new WrapperLoginClientEncryptionResponse(event);
        SessionKeyExchange.SessionKeys keys;
        try {
            keys =
                    SessionKeyExchange.deriveServerSide(
                            request.keyPair(),
                            SERVER_NAME,
                            SessionKeyExchange.parsePublicKey(packet.getClientKeyBytes()),
                            request.username(),
                            keyExchangeProtocol(event.getChannel()),
                            request.salt(),
                            true);
        } catch (GeneralSecurityException | RuntimeException e) {
            listeners.kick("kick.handshake-failed", "Invalid client key: " + e, user);
            return;
        }
        if (packet.getSignature() == null
                || !MessageDigest.isEqual(keys.integrityDigest(), packet.getSignature())) {
            listeners.kick("kick.handshake-failed", "Key signature mismatch", user);
            return;
        }

        try {
            var clientAddress = ProtocolUtil.clientAddress(event.getChannel(), address);
            if (!listeners.hasJoined(
                    request.username(), keys.serverId(), clientAddress.getAddress())) {
                listeners.kick("kick.invalid-session", "Invalid session", user);
                return;
            }
        } catch (IOException e) {
            if (e instanceof SocketTimeoutException) {
                plugin.getLogger()
                        .warn(
                                "Session verification timed out (5 seconds) for "
                                        + request.username());
            }
            listeners.kick("kick.session-verify-failed", "Cannot verify session", user);
            return;
        }

        // Stored before sending: the client answers OptionsApplied right away
        pendingEncryption.put(
                address, new PendingEncryption(request.username(), request.uuid(), keys));
        PacketEvents.getAPI()
                .getProtocolManager()
                .sendPacket(
                        event.getChannel(),
                        new WrapperLoginServerApplyOptions(
                                WrapperLoginServerApplyOptions.FLAG_ENCRYPTION));
    }

    /** Turns encryption on once the client confirmed, then lets the server finish the login. */
    void handleOptionsApplied(PacketReceiveEvent event) {
        var user = event.getUser();
        var address = (InetSocketAddress) user.getAddress();
        var pending = pendingEncryption.getIfPresent(address);
        if (pending == null) {
            listeners.kick("kick.handshake-failed", "Illegal encryption state", user);
            return;
        }
        pendingEncryption.invalidate(address);

        var channel = event.getChannel();
        var keys = pending.keys();
        try {
            Object networkManager = ProtocolUtil.findNetworkManager(channel);
            if (networkManager == null) {
                listeners.kick("kick.handshake-failed", "Couldn't find network manager", user);
                return;
            }
            // Paper's Connection#setEncryptionKey(inKey, inIv, outKey, outIv)
            encryptionMethod(networkManager.getClass())
                    .invoke(
                            networkManager,
                            keys.clientToServer(),
                            new IvParameterSpec(keys.clientToServerIv()),
                            keys.serverToClient(),
                            new IvParameterSpec(keys.serverToClientIv()));
        } catch (Exception e) {
            plugin.getLogger()
                    .error(
                            "Failed to enable packet encryption in network pipeline for player: "
                                    + pending.username(),
                            e);
            listeners.kick("kick.handshake-failed", "Couldn't enable encryption", user);
            return;
        }

        PaperListeners.markSessionVerified(channel);
        listeners.receiveFakeStartPacket(pending.username(), null, channel, pending.uuid());
    }

    private static Method encryptionMethod(Class<?> networkManagerClass)
            throws NoSuchMethodException {
        var method = setEncryptionKey;
        if (method != null) {
            return method;
        }
        Class<?>[] parameters = {
            SecretKey.class, IvParameterSpec.class, SecretKey.class, IvParameterSpec.class
        };
        method = Reflection.getMethod(networkManagerClass, "setEncryptionKey", parameters);
        if (method == null) {
            method = PaperListeners.findBySignature(networkManagerClass, parameters);
        }
        if (method == null) {
            throw new NoSuchMethodException(
                    "No 26.4 login encryption method on " + networkManagerClass.getName());
        }
        setEncryptionKey = method;
        return method;
    }
}
