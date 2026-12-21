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
import io.netty.channel.unix.UnixChannel;
import io.netty.util.NetUtil;
import org.geysermc.geyser.util.Uoa;
import org.geysermc.geyser.util.UoaUtils;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class UoaResolver {
    private final Consumer<String> warning;
    private final AtomicLong nextWarning = new AtomicLong();
    @FunctionalInterface
    interface Query {
        UoaUtils.UoaResult lookup(int fd, String source, int port, String local, int localPort);
    }

    private volatile Query bridge;

    UoaResolver(Query bridge, Consumer<String> warning) {
        this.bridge = bridge;
        this.warning = warning;
    }

    public static UoaResolver load(Consumer<String> info, Consumer<String> warning) {
        try {
            Uoa bridge = new Uoa();
            info.accept("网易 UOA JNI 已加载，登录时将查询 UDP 真实地址。");
            return new UoaResolver(bridge::getsockoptNative, warning);
        } catch (LinkageError | SecurityException failure) {
            warning.accept("网易 UOA 不可用，保留连接地址: " + failure.getMessage());
            return new UoaResolver(null, warning);
        }
    }

    public InetSocketAddress resolve(Channel child) {
        Query api = bridge;
        if (api == null) {
            return null;
        }
        try {
            // RakChildChannel -> RakServerChannel -> the actual bound UDP socket.
            Channel server = child.parent();
            if (server == null || !(server.parent() instanceof DatagramChannel udp)
                    || !(udp instanceof UnixChannel unix) || !udp.isActive()
                    || !(child.remoteAddress() instanceof InetSocketAddress source) || source.isUnresolved()) {
                return unavailable("需要 Linux 原生 UDP 通道（epoll）");
            }
            InetSocketAddress local = udp.localAddress();
            if (local == null || local.isUnresolved() || local.getAddress().isAnyLocalAddress()) {
                return unavailable("请将 bedrock.address 绑定到网易 LB 后端 RS 的实际 IP");
            }
            UoaUtils.UoaResult result = api.lookup(unix.fd().intValue(),
                    literal(source), source.getPort(), literal(local), local.getPort());
            if (result != null && result.getRealSourceIp() != null
                    && result.getRealSourcePort() > 0 && result.getRealSourcePort() <= 65535) {
                InetAddress ip = NetUtil.createInetAddressFromIpAddressString(result.getRealSourceIp());
                if (ip != null && !ip.isAnyLocalAddress() && !ip.isMulticastAddress()) {
                    return new InetSocketAddress(ip, result.getRealSourcePort());
                }
            }
            return unavailable("未获得有效映射，请检查 noa 和 LB 转发配置");
        } catch (LinkageError error) {
            bridge = null;
            return unavailable("JNI 接口不匹配，已停用查询: " + error.getMessage());
        } catch (Exception error) {
            return unavailable(error.getClass().getSimpleName());
        }
    }

    public static String literal(InetSocketAddress address) {
        String ip = address.getAddress().getHostAddress();
        int scope = ip.indexOf('%');
        return scope < 0 ? ip : ip.substring(0, scope);
    }

    private InetSocketAddress unavailable(String reason) {
        long now = System.currentTimeMillis();
        long next = nextWarning.get();
        if (now >= next && nextWarning.compareAndSet(next, now + 30000)) {
            warning.accept("网易 UOA 查询失败，保留连接地址: " + reason);
        }
        return null;
    }
}
