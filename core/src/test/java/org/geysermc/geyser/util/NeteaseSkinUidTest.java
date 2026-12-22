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

package org.geysermc.geyser.util;

import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.auth.AuthData;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NeteaseSkinUidTest {
    @Test
    void followsSessionLifetimeAndDoesNotCacheFallbacks() {
        var geyser = mock(GeyserImpl.class);
        var viewer = mock(GeyserSession.class);
        UUID self = UUID.randomUUID();
        when(viewer.getAuthData()).thenReturn(new AuthData("viewer", self, "1", 0, ""));
        when(viewer.getGeyser()).thenReturn(geyser);
        when(viewer.getNeteaseSkinUid()).thenReturn(100L);
        assertEquals(100L, PlayerListUtils.skinUid(viewer, self));

        UUID other = UUID.fromString("12345678-0000-0000-0000-000000000001");
        long fallback = Math.abs(other.toString().replace("-", "").hashCode());
        assertEquals(fallback, PlayerListUtils.skinUid(viewer, other));
        var first = mock(GeyserSession.class);
        when(geyser.connectionByUuid(other)).thenReturn(first);
        when(first.getNeteaseSkinUid()).thenReturn(200L);
        assertEquals(200L, PlayerListUtils.skinUid(viewer, other));
        when(first.isClosed()).thenReturn(true);
        assertEquals(fallback, PlayerListUtils.skinUid(viewer, other));
        var next = mock(GeyserSession.class);
        when(geyser.connectionByUuid(other)).thenReturn(next);
        when(next.getNeteaseSkinUid()).thenReturn(300L);
        assertEquals(300L, PlayerListUtils.skinUid(viewer, other));
    }
}
