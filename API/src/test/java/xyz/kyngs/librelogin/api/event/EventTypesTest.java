/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.api.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EventTypesTest {

    // An event interface without an EventTypes field could never be subscribed to.
    @Test
    void everyEventInterfaceHasAType() throws Exception {
        var dir = Path.of(EventTypes.class.getResource("events").toURI());
        Set<Class<?>> interfaces = new HashSet<>();
        try (var files = Files.list(dir)) {
            for (var file : (Iterable<Path>) files::iterator) {
                var name = file.getFileName().toString();
                if (!name.endsWith(".class") || name.contains("$")) continue;
                var clazz =
                        Class.forName(
                                "xyz.kyngs.librelogin.api.event.events."
                                        + name.substring(0, name.length() - 6));
                if (clazz.isInterface()) interfaces.add(clazz);
            }
        }
        assertTrue(interfaces.size() >= 9, interfaces.toString());

        var types = new EventTypes<>();
        Set<Class<?>> covered = new HashSet<>();
        for (var field : EventTypes.class.getFields()) {
            covered.add(((EventType<?, ?, ?>) field.get(types)).getClazz());
        }
        assertEquals(interfaces, covered);
    }
}
