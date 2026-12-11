/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.paper.protocol;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.XECPublicKey;
import java.security.spec.NamedParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Random;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * The X25519 login key exchange of Minecraft 26.4+, server side, matching vanilla's {@code
 * net.minecraft.util.crypto} classes.
 */
public final class SessionKeyExchange {

    private static final String KEY_ALGORITHM = "XDH";
    private static final String HMAC = "HmacSHA256";
    private static final byte SEPARATOR = '+';
    private static final byte[] SALT =
            ByteBuffer.allocate(24)
                    .putLong(3195254534265565831L)
                    .putLong(8302438179253405948L)
                    .putLong(6794457759077931664L)
                    .array();
    private static final char[] BASE32_HEX = "0123456789ABCDEFGHIJKLMNOPQRSTUV".toCharArray();

    private SessionKeyExchange() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * The keys of one session, seen from the server.
     *
     * @param serverToClient the outbound AES key
     * @param serverToClientIv the outbound IV
     * @param clientToServer the inbound AES key
     * @param clientToServerIv the inbound IV
     * @param integrityDigest the signature the client must send in its key packet
     * @param serverId the server id to send to the session server's {@code hasJoined}
     */
    public record SessionKeys(
            SecretKey serverToClient,
            byte[] serverToClientIv,
            SecretKey clientToServer,
            byte[] clientToServerIv,
            byte[] integrityDigest,
            String serverId) {}

    public static KeyPair generateKeyPair(SecureRandom random) throws GeneralSecurityException {
        var generator = KeyPairGenerator.getInstance(KEY_ALGORITHM);
        generator.initialize(NamedParameterSpec.X25519, random);
        return generator.generateKeyPair();
    }

    /** Parses an X.509-encoded X25519 public key; keys on other curves are rejected. */
    public static PublicKey parsePublicKey(byte[] encoded) throws GeneralSecurityException {
        var key =
                KeyFactory.getInstance(KEY_ALGORITHM)
                        .generatePublic(new X509EncodedKeySpec(encoded));
        if (!(key instanceof XECPublicKey xec)
                || !(xec.getParams() instanceof NamedParameterSpec spec)
                || !spec.getName().equals(NamedParameterSpec.X25519.getName())) {
            throw new GeneralSecurityException("Wrong curve parameters");
        }
        return key;
    }

    /**
     * Derives the session keys on the server side.
     *
     * @param serverKeyPair the server's X25519 key pair
     * @param serverName the server id sent in the key packet
     * @param clientKey the client's public key
     * @param clientName the username the client logged in with
     * @param protocolVersion the client's protocol version number
     * @param salt the salt sent in the key packet
     * @param authenticate whether the key packet asked the client to authenticate
     * @return the session keys
     * @throws GeneralSecurityException if the key agreement fails
     */
    public static SessionKeys deriveServerSide(
            KeyPair serverKeyPair,
            String serverName,
            PublicKey clientKey,
            String clientName,
            int protocolVersion,
            long salt,
            boolean authenticate)
            throws GeneralSecurityException {
        var agreement = KeyAgreement.getInstance(KEY_ALGORITHM);
        agreement.init(serverKeyPair.getPrivate(), NamedParameterSpec.X25519);
        agreement.doPhase(clientKey, true);

        // HKDF-SHA256 extract; the salt is the packet salt followed by the fixed vanilla salt
        byte[] prk =
                hmac(
                        ByteBuffer.allocate(8 + SALT.length).putLong(salt).put(SALT).array(),
                        agreement.generateSecret());

        String connectionParams =
                "a=" + serverName + ";b=" + clientName + ";protocol=" + protocolVersion;
        String authParams = "a=" + serverName + ";b=" + clientName;
        var serverToClient =
                new SecretKeySpec(expand(prk, "a_to_b;" + connectionParams, 16), "AES");
        var clientToServer =
                new SecretKeySpec(expand(prk, "b_to_a;" + connectionParams, 16), "AES");
        byte[] authKey = expand(prk, "authenticate;" + authParams, 32);
        byte[] integrityKey = expand(prk, "verify;" + authParams, 32);

        byte[] serverPublic = serverKeyPair.getPublic().getEncoded();
        byte[] clientPublic = clientKey.getEncoded();

        var integrity = mac(integrityKey);
        integrity.update(ByteBuffer.allocate(4).putInt(protocolVersion).array());
        integrity.update(SEPARATOR);
        integrity.update(ByteBuffer.allocate(8).putLong(salt).array());
        integrity.update(SEPARATOR);
        integrity.update((byte) (authenticate ? 1 : 2));
        integrity.update(SEPARATOR);
        integrity.update(utf8(serverName));
        integrity.update(SEPARATOR);
        integrity.update(serverPublic);
        integrity.update(SEPARATOR);
        integrity.update(utf8(clientName));
        integrity.update(SEPARATOR);
        integrity.update(clientPublic);
        byte[] integrityDigest = integrity.doFinal();

        var auth = mac(authKey);
        auth.update(serverPublic);
        auth.update(SEPARATOR);
        auth.update(clientPublic);
        String serverId = base32Hex(Arrays.copyOf(auth.doFinal(), 25));

        // Vanilla seeds both IVs from the integrity digest: server->client first
        var ivRandom = new Random(Arrays.hashCode(integrityDigest));
        byte[] serverToClientIv = new byte[16];
        byte[] clientToServerIv = new byte[16];
        ivRandom.nextBytes(serverToClientIv);
        ivRandom.nextBytes(clientToServerIv);

        return new SessionKeys(
                serverToClient,
                serverToClientIv,
                clientToServer,
                clientToServerIv,
                integrityDigest,
                serverId);
    }

    // HKDF-SHA256 expand (RFC 5869) for outputs up to one block; javax.crypto.KDF needs Java 24
    private static byte[] expand(byte[] prk, String info, int length)
            throws GeneralSecurityException {
        var mac = mac(prk);
        mac.update(utf8(info));
        mac.update((byte) 1);
        return Arrays.copyOf(mac.doFinal(), length);
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        return mac(key).doFinal(data);
    }

    private static Mac mac(byte[] key) throws GeneralSecurityException {
        var mac = Mac.getInstance(HMAC);
        mac.init(new SecretKeySpec(key, HMAC));
        return mac;
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    // RFC 4648 base32 with the extended hex alphabet, whole 5-byte groups only (no padding)
    static String base32Hex(byte[] data) {
        var out = new StringBuilder(data.length * 8 / 5);
        for (int i = 0; i + 5 <= data.length; i += 5) {
            long group = 0;
            for (int j = 0; j < 5; j++) {
                group = (group << 8) | (data[i + j] & 0xFF);
            }
            for (int shift = 35; shift >= 0; shift -= 5) {
                out.append(BASE32_HEX[(int) ((group >>> shift) & 0x1F)]);
            }
        }
        return out.toString();
    }
}
