/*
 * Copyright (c) 2019-2026 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/Geyser
 */

package org.geysermc.geyser.netease;

import net.kyori.adventure.text.Component;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.java.entity.player.JavaPlayerCombatKillTranslator;
import org.geysermc.geyser.translator.protocol.java.entity.player.JavaSetHealthTranslator;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundPlayerCombatKillPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundClientCommandPacket;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;

class NeteaseRespawnTest {
    @Test
    void requestsOneRespawnPerDeathWithEitherPacketOrder() {
        GeyserSession session = mock(GeyserSession.class);
        when(session.requestDeathRespawn()).thenCallRealMethod();
        doCallRealMethod().when(session).clearDeathRespawnRequest();
        SessionPlayerEntity player = mock(SessionPlayerEntity.class);
        when(session.getPlayerEntity()).thenReturn(player);
        when(player.getEntityId()).thenReturn(42);
        when(player.getHealth()).thenReturn(20f);

        var health = new JavaSetHealthTranslator();
        var combat = new JavaPlayerCombatKillTranslator();
        var death = new ClientboundPlayerCombatKillPacket(42, Component.empty());
        var zero = new ClientboundSetHealthPacket(0, 20, 5);
        combat.translate(session, death);
        health.translate(session, zero);
        verify(session, times(1)).sendDownstreamGamePacket(any(ServerboundClientCommandPacket.class));

        // JavaRespawnTranslator already restored max health when the positive update arrives.
        health.translate(session, new ClientboundSetHealthPacket(20, 20, 5));
        health.translate(session, zero);
        combat.translate(session, death);
        verify(session, times(2)).sendDownstreamGamePacket(any(ServerboundClientCommandPacket.class));
    }
}
