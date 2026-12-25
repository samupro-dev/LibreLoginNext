/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.paper.protocol;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import xyz.kyngs.librelogin.paper.PaperListeners;

/**
 * PacketEvents listener that intercepts LibreLogin's login handshake packets (see {@link
 * PaperListeners#handlesLoginPacket}).
 */
public class PacketListener extends PacketListenerAbstract {

    private final PaperListeners delegate;

    /**
     * Constructs a new {@link PacketListener}.
     *
     * @param delegate the delegate PaperListeners instance to handle packet logic
     */
    public PacketListener(PaperListeners delegate) {
        super(PacketListenerPriority.HIGHEST);
        this.delegate = delegate;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.isCancelled()) {
            return;
        }
        if (delegate.isBlockedInLimbo(event)) {
            event.setCancelled(true);
            return;
        }
        if (!delegate.handlesLoginPacket(event)) {
            return;
        }

        delegate.onPacketReceive(event);
    }
}
