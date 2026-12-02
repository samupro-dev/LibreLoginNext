/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.totp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import xyz.kyngs.librelogin.common.crypto.BCrypt2ACryptoProvider;

class RecoveryCodesTest {

    @Test
    void generatesDistinctCodesInDisplayFormat() {
        var codes = RecoveryCodes.generate(10);
        assertEquals(10, new HashSet<>(codes).size());
        for (var code : codes) {
            assertTrue(code.matches("[2-9A-HJ-NP-Z]{5}-[2-9A-HJ-NP-Z]{5}"), code);
            assertTrue(RecoveryCodes.isRecoveryCode(RecoveryCodes.normalize(code)));
        }
    }

    @Test
    void normalizesWhatPlayersType() {
        assertEquals("ABCDE23456", RecoveryCodes.normalize(" abcde-23456 "));
        assertEquals("ABCDE23456", RecoveryCodes.normalize("ABCDE 23456"));
        // TOTP codes never look like recovery codes.
        assertFalse(RecoveryCodes.isRecoveryCode(RecoveryCodes.normalize("123 456")));
        assertFalse(RecoveryCodes.isRecoveryCode("ABCDE2345O")); // O is not in the alphabet
    }

    @Test
    void eachCodeWorksOnce() {
        var crypto = new BCrypt2ACryptoProvider();
        var codes = RecoveryCodes.generate(3);
        var stored = RecoveryCodes.hash(codes, crypto);
        assertEquals(3, RecoveryCodes.count(stored));
        assertFalse(stored.contains(codes.get(0)), "codes must be stored hashed");

        var first = RecoveryCodes.normalize(codes.get(1).toLowerCase());
        var consumed = RecoveryCodes.consume(stored, first, id -> crypto);
        assertNotNull(consumed);
        assertEquals(2, consumed.count());
        assertNull(RecoveryCodes.consume(consumed.remaining(), first, id -> crypto), "reused code");
        assertNull(RecoveryCodes.consume(stored, "ABCDE23456", id -> crypto), "unknown code");

        var left = consumed.remaining();
        for (var code : new String[] {codes.get(0), codes.get(2)}) {
            var next = RecoveryCodes.consume(left, RecoveryCodes.normalize(code), id -> crypto);
            assertNotNull(next);
            left = next.remaining();
        }
        assertNull(left, "no codes left");
        assertEquals(0, RecoveryCodes.count(left));
    }
}
