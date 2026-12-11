/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.paper.protocol;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.NamedParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import org.junit.jupiter.api.Test;

class SessionKeyExchangeTest {

    private static final HexFormat HEX = HexFormat.of();
    private static final byte[] PLAINTEXT =
            "Velocity 26.4 known answer".getBytes(StandardCharsets.UTF_8);

    // Known answers produced by vanilla 26.4-pre-2's own net.minecraft.util.crypto classes on
    // both sides (published with Velocity's SessionKeyExchangeTest); ciphertexts are vanilla's
    // AES/CFB8 output for PLAINTEXT.
    private record Vector(
            String serverName,
            String clientName,
            int protocol,
            long salt,
            boolean authenticate,
            String serverPrivate,
            String serverPublic,
            String clientPublic,
            String signature,
            String serverId,
            String serverToClient,
            String clientToServer,
            String serverToClientIv,
            String clientToServerIv,
            String serverToClientCiphertext,
            String clientToServerCiphertext) {}

    private static final Vector AUTHENTICATED =
            new Vector(
                    "server",
                    "Notch",
                    1073742174,
                    81985529216486895L,
                    true,
                    "302e020100300506032b656e042204205478c5613ba5000d00189e7f8daaf69f92294f8cd2cbf552f618108edc7958db",
                    "302a300506032b656e0321009ae55a19e16e7cca1090d28a0a0bfdf3f6520baa21396b47f6c5d674a5223700",
                    "302a300506032b656e0321000c3663bd4d628c6631ddced483ebb76e191ef4fde62c542d8b2c188f2879296b",
                    "3eefb2ea1d95bb3bd207aa58f9a88b945f48be3e53e495c48c8efac18d9d6360",
                    "0TE8IQADBPBPAVDLKLA1GAB3RV2I4SMO70PVR0KT",
                    "3c66b44c0119a5559cc5b953c65f4a3e",
                    "2c2b3e679fc77fe1b5a8e5d2664357be",
                    "5a1715088275f81730b426785b2fdfd3",
                    "ac4217eb7a356e779a4f3003b45f6c56",
                    "81fb4e4676a3b50bfbb87fd71a057e43e332065b238d2b3db420",
                    "56c76158ed4885db198b9fc2700773d6ebe4367bf88337e22ece");

    private static final Vector UNAUTHENTICATED =
            new Vector(
                    "server",
                    "jeb_",
                    778,
                    -6066532066870390270L,
                    false,
                    "302e020100300506032b656e0422042086a5435e64e5147b0b69c2196f8487bf38c712565899d24b422805e7a265a617",
                    "302a300506032b656e032100613def833aa695f6230f4af2aff7b04a2808d9dbfe72f7abd5a62e1bbc9cae1e",
                    "302a300506032b656e032100c7e04f4d9e5fc4a8be68ef5cc5fd3284d2b2979fd65eee51c662750daff4912a",
                    "4687badc15ec05eba3e9d58bf374f9f58a81d2b33104ccf96c64eb0fe7693c95",
                    "7CVI49CH73VC35CK9GSSPT1SKODQMFNMIPUDHB2R",
                    "bfc18072ffc000dfc11d396e152eb3ff",
                    "cb01a8fcd46a15435ecab7f39b4dcee5",
                    "d9c89dcf53074fdc8ca632eeb89e73f1",
                    "33795b90bd6bc2b1798aa680a0d814a8",
                    "2910000c58f24830980113b3d63bee8cdfde90fd0ecfb30dfc6d",
                    "fe87bd0aa8e81ab37a6e79d10d98de94604db18c6321e6d03fc6");

    @Test
    void matchesVanillaAuthenticated() throws GeneralSecurityException {
        assertMatchesVanilla(AUTHENTICATED);
    }

    @Test
    void matchesVanillaUnauthenticated() throws GeneralSecurityException {
        assertMatchesVanilla(UNAUTHENTICATED);
    }

    @Test
    void base32HexMatchesRfc4648() {
        assertEquals("", SessionKeyExchange.base32Hex(new byte[0]));
        assertEquals(
                "CPNMUOJ1",
                SessionKeyExchange.base32Hex("fooba".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("VVVVVVVV", SessionKeyExchange.base32Hex(HEX.parseHex("ffffffffff")));
    }

    @Test
    void rejectsOtherCurvesAndGarbage() throws GeneralSecurityException {
        var generator = KeyPairGenerator.getInstance("XDH");
        generator.initialize(NamedParameterSpec.X448, new SecureRandom());
        byte[] x448 = generator.generateKeyPair().getPublic().getEncoded();
        assertThrows(GeneralSecurityException.class, () -> SessionKeyExchange.parsePublicKey(x448));
        assertThrows(
                GeneralSecurityException.class,
                () -> SessionKeyExchange.parsePublicKey(new byte[] {1, 2, 3}));
    }

    private static void assertMatchesVanilla(Vector v) throws GeneralSecurityException {
        var serverPair =
                new KeyPair(
                        SessionKeyExchange.parsePublicKey(HEX.parseHex(v.serverPublic())),
                        KeyFactory.getInstance("XDH")
                                .generatePrivate(
                                        new PKCS8EncodedKeySpec(HEX.parseHex(v.serverPrivate()))));
        var keys =
                SessionKeyExchange.deriveServerSide(
                        serverPair,
                        v.serverName(),
                        SessionKeyExchange.parsePublicKey(HEX.parseHex(v.clientPublic())),
                        v.clientName(),
                        v.protocol(),
                        v.salt(),
                        v.authenticate());

        assertEquals(v.signature(), HEX.formatHex(keys.integrityDigest()), "integrity digest");
        assertEquals(v.serverId(), keys.serverId(), "server id");
        assertEquals(v.serverToClient(), HEX.formatHex(keys.serverToClient().getEncoded()));
        assertEquals(v.clientToServer(), HEX.formatHex(keys.clientToServer().getEncoded()));
        assertEquals(v.serverToClientIv(), HEX.formatHex(keys.serverToClientIv()));
        assertEquals(v.clientToServerIv(), HEX.formatHex(keys.clientToServerIv()));

        assertEquals(
                v.serverToClientCiphertext(),
                HEX.formatHex(
                        cfb8(
                                Cipher.ENCRYPT_MODE,
                                keys.serverToClient(),
                                keys.serverToClientIv(),
                                PLAINTEXT)));
        assertArrayEquals(
                PLAINTEXT,
                cfb8(
                        Cipher.DECRYPT_MODE,
                        keys.clientToServer(),
                        keys.clientToServerIv(),
                        HEX.parseHex(v.clientToServerCiphertext())));
    }

    private static byte[] cfb8(int mode, SecretKey key, byte[] iv, byte[] data)
            throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/CFB8/NoPadding");
        cipher.init(mode, key, new IvParameterSpec(iv));
        return cipher.doFinal(data);
    }
}
