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

/**
 * Throttling policy for sending resource pack chunks to NetEase Bedrock clients.
 */
public final class NeteaseResourcePackChunkThrottle {
    public static final int DEFAULT_CHUNK_SEND_DELAY_MS = 200;

    private NeteaseResourcePackChunkThrottle() {
    }

    public static boolean shouldThrottle(int configuredDelayMs, boolean console) {
        return configuredDelayMs > 0 || console;
    }

    public static int chunkSendDelayMs(int configuredDelayMs, boolean console, int consoleFallbackDelayMs) {
        if (configuredDelayMs > 0) {
            return configuredDelayMs;
        }
        return console ? consoleFallbackDelayMs : 0;
    }
}
