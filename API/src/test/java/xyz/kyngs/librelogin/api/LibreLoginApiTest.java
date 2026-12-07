/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.api;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LibreLoginApiTest {

    @Test
    void notRunningIsReported() {
        LibreLoginApi.set(null);
        assertThrows(IllegalStateException.class, LibreLoginApi::get);
        assertTrue(LibreLoginApi.find().isEmpty());
    }
}
