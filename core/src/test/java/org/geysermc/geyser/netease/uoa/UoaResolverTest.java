/*
 * Copyright (c) 2019-2023 GeyserMC. http://geysermc.org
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

package org.geysermc.geyser.netease.uoa;

import io.netty.channel.Channel;
import io.netty.channel.socket.DatagramChannel;
import io.netty.channel.unix.FileDescriptor;
import io.netty.channel.unix.UnixChannel;
import org.geysermc.geyser.util.UoaUtils;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UoaResolverTest {
    private final Channel child = mock(Channel.class);
    private final DatagramChannel udp = mock(DatagramChannel.class, withSettings().extraInterfaces(UnixChannel.class));
    private final UoaResolver.Query query = mock(UoaResolver.Query.class);
    private final UoaResolver resolver = new UoaResolver(query, message -> {});

    UoaResolverTest() {
        Channel parent = mock(Channel.class);
        when(child.parent()).thenReturn(parent);
        when(parent.parent()).thenReturn(udp);
        when(child.remoteAddress()).thenReturn(new InetSocketAddress("10.0.0.1", 41000));
        when(udp.localAddress()).thenReturn(new InetSocketAddress("10.0.0.2", 19132));
        when(udp.isActive()).thenReturn(true);
        when(((UnixChannel) udp).fd()).thenReturn(new FileDescriptor(42));
    }

    @Test
    void usesBoundSocketAndValidatesReply() {
        var result = new UoaUtils.UoaResult();
        result.setRealSourceIp("192.0.2.1");
        result.setRealSourcePort(12345);
        when(query.lookup(42, "10.0.0.1", 41000, "10.0.0.2", 19132)).thenReturn(result);
        assertEquals(new InetSocketAddress("192.0.2.1", 12345), resolver.resolve(child));
        result.setRealSourcePort(0);
        assertNull(resolver.resolve(child));
        result.setRealSourcePort(12345);
        result.setRealSourceIp("localhost");
        assertNull(resolver.resolve(child));
    }

    @Test
    void skipsWildcardAndDisablesBrokenLibrary() {
        when(udp.localAddress()).thenReturn(new InetSocketAddress(19132));
        assertNull(resolver.resolve(child));
        verifyNoInteractions(query);
        when(udp.localAddress()).thenReturn(new InetSocketAddress("10.0.0.2", 19132));
        when(query.lookup(anyInt(), anyString(), anyInt(), anyString(), anyInt())).thenThrow(new UnsatisfiedLinkError());
        assertNull(resolver.resolve(child));
        assertNull(resolver.resolve(child));
        verify(query).lookup(42, "10.0.0.1", 41000, "10.0.0.2", 19132);
    }
}
