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

package org.geysermc.geyser.netease.storage;

import org.geysermc.geyser.netease.storage.NeteaseStorageService.RedisLookup;
import org.junit.jupiter.api.Test;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.exceptions.JedisConnectionException;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NeteaseRedisLookupTest {
    private final UUID uuid = UUID.randomUUID();
    private final JedisPool pool = mock(JedisPool.class);
    private final AtomicInteger warnings = new AtomicInteger();

    @Test
    void usesWorkerAndClosesConnectionEvenForMissingKeys() throws Exception {
        Jedis jedis = mock(Jedis.class);
        AtomicReference<Thread> worker = new AtomicReference<>();
        when(pool.getResource()).thenAnswer(call -> {
            worker.set(Thread.currentThread());
            return jedis;
        });
        when(jedis.get("HeyCore:Resource:" + uuid)).thenReturn("1,2", (String) null);
        try (RedisLookup lookup = new RedisLookup(pool, message -> warnings.incrementAndGet())) {
            assertEquals("1,2", lookup.get(uuid).get(2, TimeUnit.SECONDS));
            assertNotSame(Thread.currentThread(), worker.get());
            assertEquals("", lookup.get(uuid).get(2, TimeUnit.SECONDS));
            verify(jedis, times(2)).close();
            assertEquals(0, warnings.get());
        }
        verify(pool).close();
    }

    @Test
    void failsOpenAndRateLimitsWarnings() throws Exception {
        when(pool.getResource()).thenThrow(new JedisConnectionException("unavailable"));
        RedisLookup lookup = new RedisLookup(pool, message -> warnings.incrementAndGet());
        try (lookup) {
            assertEquals("", lookup.get(uuid).get(2, TimeUnit.SECONDS));
            assertEquals("", lookup.get(uuid).get(2, TimeUnit.SECONDS));
            assertEquals(1, warnings.get());
        }
        assertEquals("", lookup.get(uuid).getNow(null));
        verify(pool, times(2)).getResource();
        assertEquals("", new NeteaseStorageService().getPlayerOptionalPackIdsAsync(uuid).getNow(null));
    }

    @Test
    void ignoresLateRedisResultAfterDeadline() throws Exception {
        Jedis jedis = mock(Jedis.class);
        var release = new CountDownLatch(1);
        when(pool.getResource()).thenReturn(jedis);
        when(jedis.get(anyString())).thenAnswer(call -> {
            release.await(5, TimeUnit.SECONDS);
            return "4,5";
        });
        try (RedisLookup lookup = new RedisLookup(pool, message -> warnings.incrementAndGet())) {
            var result = lookup.get(uuid);
            assertEquals("", result.get(3, TimeUnit.SECONDS));
            assertEquals(1, warnings.get());
            release.countDown();
            verify(jedis, timeout(2000)).close();
            assertEquals("", result.join());
        } finally {
            release.countDown();
        }
    }
    @Test
    void storesRealIpAndResetsDatabase() {
        Jedis jedis = mock(Jedis.class);
        var tx = mock(redis.clients.jedis.Transaction.class);
        when(pool.getResource()).thenReturn(jedis);
        when(jedis.multi()).thenReturn(tx);
        try (RedisLookup lookup = new RedisLookup(pool, message -> fail(message))) {
            lookup.cacheUoa(uuid, "10.0.0.1:41000", "192.0.2.1");
            verify(jedis, timeout(2000)).close();
            var order = inOrder(jedis, tx);
            order.verify(jedis).select(12);
            order.verify(tx).hset("UoaIp:" + uuid, "10.0.0.1:41000", "192.0.2.1");
            order.verify(tx).expire("UoaIp:" + uuid, 86400);
            order.verify(tx).exec();
            order.verify(jedis).select(0);
            order.verify(jedis).close();
        }
    }
}
