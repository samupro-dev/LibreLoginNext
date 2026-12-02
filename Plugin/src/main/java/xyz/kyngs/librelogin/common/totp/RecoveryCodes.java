/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.totp;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.jetbrains.annotations.Nullable;
import xyz.kyngs.librelogin.api.crypto.CryptoProvider;
import xyz.kyngs.librelogin.api.crypto.HashedPassword;

/**
 * Single-use 2FA recovery codes.
 *
 * <p>Codes are 10 characters (about 50 bits) from an alphabet without look-alike characters, shown
 * as {@code XXXXX-XXXXX}. They are stored hashed with a password {@link CryptoProvider}, one {@code
 * algo<TAB>salt<TAB>hash} line per code, so a leaked database does not reveal them.
 */
public final class RecoveryCodes {

    static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    static final int LENGTH = 10;
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * Result of a successful {@link #consume}.
     *
     * @param remaining the stored hashes left, or null when no code is left
     * @param count how many codes are left
     */
    public record Consumed(@Nullable String remaining, int count) {}

    private RecoveryCodes() {}

    /**
     * Generates new codes, formatted for display.
     *
     * @param count how many codes to generate
     * @return the codes, as {@code XXXXX-XXXXX}
     */
    public static List<String> generate(int count) {
        var codes = new ArrayList<String>(count);
        for (int i = 0; i < count; i++) {
            var code = new StringBuilder(LENGTH + 1);
            for (int j = 0; j < LENGTH; j++) {
                if (j == LENGTH / 2) code.append('-');
                code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
            codes.add(code.toString());
        }
        return codes;
    }

    /**
     * Normalizes what a player typed: upper case, without spaces and dashes.
     *
     * @param input the typed code
     * @return the normalized code
     */
    public static String normalize(String input) {
        return input.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    /**
     * Whether a normalized input has the shape of a recovery code rather than a TOTP code.
     *
     * @param normalized the normalized input
     * @return true if it could be a recovery code
     */
    public static boolean isRecoveryCode(String normalized) {
        if (normalized.length() != LENGTH) return false;
        for (int i = 0; i < LENGTH; i++) {
            if (ALPHABET.indexOf(normalized.charAt(i)) < 0) return false;
        }
        return true;
    }

    /**
     * Hashes codes for storage.
     *
     * @param codes the codes, in any format {@link #normalize} accepts
     * @param crypto the provider used to hash them
     * @return the serialized hashes, or null if there are no codes
     */
    public static @Nullable String hash(List<String> codes, CryptoProvider crypto) {
        var lines = new ArrayList<String>(codes.size());
        for (var code : codes) {
            var hashed = crypto.createHash(normalize(code));
            if (hashed == null) throw new IllegalStateException("Could not hash a recovery code");
            var salt = hashed.salt() == null ? "" : hashed.salt();
            lines.add(hashed.algo() + '\t' + salt + '\t' + hashed.hash());
        }
        return lines.isEmpty() ? null : String.join("\n", lines);
    }

    /**
     * Counts the stored codes.
     *
     * @param serialized the stored hashes, or null
     * @return how many codes are left
     */
    public static int count(@Nullable String serialized) {
        return serialized == null || serialized.isBlank() ? 0 : serialized.split("\n").length;
    }

    /**
     * Checks a typed code against the stored ones and removes it if it matches.
     *
     * @param serialized the stored hashes, or null
     * @param normalized the normalized typed code
     * @param providers looks up a crypto provider by its identifier
     * @return the codes left, or null if no stored code matches
     */
    public static @Nullable Consumed consume(
            @Nullable String serialized,
            String normalized,
            Function<String, CryptoProvider> providers) {
        if (serialized == null || serialized.isBlank()) return null;
        var lines = new ArrayList<>(List.of(serialized.split("\n")));
        for (int i = 0; i < lines.size(); i++) {
            var parts = lines.get(i).split("\t", -1);
            if (parts.length != 3) continue;
            var crypto = providers.apply(parts[0]);
            if (crypto == null) continue;
            var salt = parts[1].isEmpty() ? null : parts[1];
            if (crypto.matches(normalized, new HashedPassword(parts[2], salt, parts[0]))) {
                lines.remove(i);
                return new Consumed(
                        lines.isEmpty() ? null : String.join("\n", lines), lines.size());
            }
        }
        return null;
    }
}
