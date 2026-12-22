/*
 * Copyright (c) 2019-2022 GeyserMC. http://geysermc.org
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

package org.geysermc.geyser.network;

import io.netty.buffer.Unpooled;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.protocol.bedrock.BedrockDisconnectReasons;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.compat.BedrockCompat;
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm;
import org.cloudburstmc.protocol.bedrock.data.ResourcePackType;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionStrategy;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.SimpleCompressionStrategy;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.ZlibCompression;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.LoginPacket;
import org.cloudburstmc.protocol.bedrock.packet.ModalFormResponsePacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayStatusPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.cloudburstmc.protocol.bedrock.packet.RequestNetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackChunkDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackChunkRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackClientResponsePacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackDataInfoPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePacksInfoPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetTitlePacket;
import org.cloudburstmc.protocol.common.PacketSignal;
import org.cloudburstmc.protocol.common.util.Zlib;
import org.geysermc.api.util.BedrockPlatform;
import org.geysermc.geyser.Constants;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.event.bedrock.SessionInitializeEvent;
import org.geysermc.geyser.api.network.AuthType;
import org.geysermc.geyser.api.pack.PackCodec;
import org.geysermc.geyser.api.pack.ResourcePack;
import org.geysermc.geyser.api.pack.ResourcePackManifest;
import org.geysermc.geyser.api.pack.option.ResourcePackOption;
import org.geysermc.geyser.event.type.SessionLoadBehaviorPacksEventImpl;
import org.geysermc.geyser.event.type.SessionLoadOptionalResourcePacksEventImpl;
import org.geysermc.geyser.event.type.SessionLoadResourcePacksEventImpl;
import org.geysermc.geyser.netease.NeteaseResourcePackChunkThrottle;
import org.geysermc.geyser.netease.packet.NeteasePacketHandler;
import org.geysermc.geyser.netease.packet.NeteasePythonRpcPacket;
import org.geysermc.geyser.pack.GeyserResourcePack;
import org.geysermc.geyser.pack.ResourcePackHolder;
import org.geysermc.geyser.pack.url.GeyserUrlPackCodec;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.registry.loader.ResourcePackLoader;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.PendingMicrosoftAuthentication;
import org.geysermc.geyser.text.GeyserLocale;
import org.geysermc.geyser.util.LoginEncryptionUtils;
import org.geysermc.geyser.util.MathUtils;
import org.geysermc.geyser.util.VersionCheckUtils;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

public class UpstreamPacketHandler extends LoggingPacketHandler implements NeteasePacketHandler {

    private boolean networkSettingsRequested = false;
    private boolean receivedLoginPacket = false;
    private volatile boolean finishedResourcePackSending = false;
    private final Deque<String> packsToSend = new ArrayDeque<>();
    private final CompressionStrategy compressionStrategy;
    // Avoid overloading consoles when downloading larger resource packs
    private static final int PACKET_SEND_DELAY = 4 * 50;
    private final Queue<ResourcePackChunkRequestPacket> chunkRequestQueue = new ConcurrentLinkedQueue<>();
    private boolean currentlySendingChunks = false;
    private SessionLoadResourcePacksEventImpl resourcePackLoadEvent;
    private SessionLoadOptionalResourcePacksEventImpl optionalResourcePacksEvent;
    private boolean optionalPacksPending;
    private SessionLoadBehaviorPacksEventImpl behaviorPackLoadEvent;

    public UpstreamPacketHandler(GeyserImpl geyser, GeyserSession session) {
        super(geyser, session);

        ZlibCompression compression = new ZlibCompression(Zlib.RAW);
        compression.setLevel(this.geyser.config().advanced().bedrock().compressionLevel());
        this.compressionStrategy = new SimpleCompressionStrategy(compression);
    }

    private PacketSignal translateAndDefault(BedrockPacket packet) {
        Registries.BEDROCK_PACKET_TRANSLATORS.translate(packet.getClass(), packet, session, false);
        return PacketSignal.HANDLED; // PacketSignal.UNHANDLED will log a WARN publicly
    }

    @Override
    PacketSignal defaultHandler(BedrockPacket packet) {
        return translateAndDefault(packet);
    }

    private boolean setCorrectCodec(int protocolVersion) {
        BedrockCodec packetCodec = GameProtocol.getBedrockCodec(protocolVersion);
        if (packetCodec == null) {
            // None of our Bedrock codecs support this client version, so we can simply compare it to our default protocol.
            String supportedVersions = GameProtocol.getAllSupportedBedrockVersions();
            if (protocolVersion > GameProtocol.DEFAULT_BEDROCK_PROTOCOL) {
                // Too early to determine session locale
                String disconnectMessage = GeyserLocale.getLocaleStringLog("geyser.network.outdated.server", supportedVersions);
                // If the latest release matches this version, then let the user know.
                OptionalInt latestRelease = VersionCheckUtils.getLatestBedrockRelease();
                if (latestRelease.isPresent() && latestRelease.getAsInt() == protocolVersion) {
                    // Random note: don't make the disconnect message too long or Bedrock will cut it off on smaller screens
                    disconnectMessage += "\n" + GeyserLocale.getLocaleStringLog("geyser.version.new.on_disconnect", Constants.GEYSER_DOWNLOAD_LOCATION);
                }
                session.disconnect(disconnectMessage);
                return false;
            } else if (protocolVersion < GameProtocol.DEFAULT_BEDROCK_PROTOCOL) {
                // A note on the following line: various older client versions have different forms of DisconnectPacket.
                // Using only the latest BedrockCompat for such clients leads to inaccurate disconnect messages: https://github.com/GeyserMC/Geyser/issues/4378
                // This updates the BedrockCompat protocol if necessary:
                session.getUpstream().getSession().setCodec(BedrockCompat.disconnectCompat(protocolVersion));

                session.disconnect(GeyserLocale.getLocaleStringLog("geyser.network.outdated.client", supportedVersions));
                return false;
            } else {
                throw new IllegalStateException("Default codec of protocol version " + protocolVersion + " should have been found");
            }
        }

        session.getUpstream().getSession().setCodec(packetCodec);
        return true;
    }

    @Override
    public void onDisconnect(CharSequence reason) {
        // Use our own disconnect messages for these reasons
        if (BedrockDisconnectReasons.CLOSED.contentEquals(reason)) {
            this.session.getUpstream().getSession().setDisconnectReason(GeyserLocale.getLocaleStringLog("geyser.network.disconnect.closed_by_remote_peer"));
        } else if (BedrockDisconnectReasons.TIMEOUT.contentEquals(reason)) {
            this.session.getUpstream().getSession().setDisconnectReason(GeyserLocale.getLocaleStringLog("geyser.network.disconnect.timed_out"));
        }
        this.session.disconnect(this.session.getUpstream().getSession().getDisconnectReason().toString());
    }

    @Override
    public PacketSignal handle(RequestNetworkSettingsPacket packet) {
        if (!setCorrectCodec(packet.getProtocolVersion())) {
            return PacketSignal.HANDLED;
        }

        // New since 1.19.30 - sent before login packet
        PacketCompressionAlgorithm algorithm = PacketCompressionAlgorithm.ZLIB;

        NetworkSettingsPacket responsePacket = new NetworkSettingsPacket();
        responsePacket.setCompressionAlgorithm(algorithm);
        responsePacket.setCompressionThreshold(512);
        session.sendUpstreamPacketImmediately(responsePacket);
        session.getUpstream().getSession().getPeer().setCompression(compressionStrategy);

        networkSettingsRequested = true;
        return PacketSignal.HANDLED;
    }

    @Override
    public PacketSignal handle(NeteasePythonRpcPacket packet) {
        return translateAndDefault(packet);
    }

    @Override
    public PacketSignal handle(LoginPacket loginPacket) {
        if (geyser.isShuttingDown() || geyser.isReloading()) {
            // Don't allow new players in if we're no longer operating
            session.disconnect(GeyserLocale.getLocaleStringLog("geyser.core.shutdown.kick.message"));
            return PacketSignal.HANDLED;
        }

        if (!networkSettingsRequested) {
            session.disconnect(GeyserLocale.getLocaleStringLog("geyser.network.outdated.client", GameProtocol.getAllSupportedBedrockVersions()));
            return PacketSignal.HANDLED;
        }

        if (receivedLoginPacket) {
            session.disconnect("Received duplicate login packet!");
            session.forciblyCloseUpstream();
            return PacketSignal.HANDLED;
        }
        receivedLoginPacket = true;

        if (geyser.getSessionManager().reachedMaxConnectionsPerAddress(session)) {
            session.disconnect("Too many connections are originating from this location!");
            return PacketSignal.HANDLED;
        }

        LoginEncryptionUtils.encryptPlayerConnection(session, loginPacket);

        if (session.isClosed()) {
            // Can happen if Xbox validation fails
            session.forciblyCloseUpstream();
            return PacketSignal.HANDLED;
        }

        if (geyser.getSessionManager().isXuidAlreadyPending(session.xuid()) || geyser.getSessionManager().sessionByXuid(session.xuid()) != null) {
            session.disconnect(GeyserLocale.getLocaleStringLog("geyser.auth.already_loggedin", session.bedrockUsername()));
            return PacketSignal.HANDLED;
        }

        // Set the block translation based off of version
        session.setBlockMappings(BlockRegistries.BLOCKS.forVersion(loginPacket.getProtocolVersion()));
        session.setItemMappings(Registries.ITEMS.forVersion(loginPacket.getProtocolVersion()));

        geyser.getSessionManager().addPendingSession(session);

        // Fire SessionInitializeEvent here as we now know the client data
        geyser.eventBus().fire(new SessionInitializeEvent(session));

        PlayStatusPacket playStatus = new PlayStatusPacket();
        playStatus.setStatus(PlayStatusPacket.Status.LOGIN_SUCCESS);
        session.sendUpstreamPacket(playStatus);

        this.resourcePackLoadEvent = new SessionLoadResourcePacksEventImpl(session);
        this.geyser.eventBus().fireEventElseKick(this.resourcePackLoadEvent, session);
        if (session.isClosed()) {
            // Can happen if an error occurs in the resource pack event; that'll disconnect the player
            return PacketSignal.HANDLED;
        }
        session.integratedPackActive(resourcePackLoadEvent.isIntegratedPackActive());

        ResourcePacksInfoPacket resourcePacksInfo = new ResourcePacksInfoPacket();
        resourcePacksInfo.getResourcePackInfos().addAll(this.resourcePackLoadEvent.infoPacketEntries());

        if (geyser.config().netease().optionalPacks().enableOptionalPacks()) {
            optionalPacksPending = true;
            var eventLoop = session.getUpstream().getSession().getPeer().getChannel().eventLoop();
            geyser.getNeteaseStorage().getPlayerOptionalPackIdsAsync(session.getAuthData().uuid())
                    .thenAcceptAsync(packs -> {
                        if (session.isClosed() || session.getUpstream().isClosed()
                                || geyser.isShuttingDown() || geyser.isReloading()) {
                            return;
                        }
                        optionalPacksPending = false;
                        try {
                            sendResourcePacksInfo(resourcePacksInfo, packs);
                        } catch (RuntimeException e) {
                            geyser.getLogger().error("Failed to prepare NetEase resource packs", e);
                            session.disconnect("disconnectionScreen.resourcePack");
                        }
                    }, eventLoop);
            return PacketSignal.HANDLED;
        }
        return sendResourcePacksInfo(resourcePacksInfo, null);
    }

    private PacketSignal sendResourcePacksInfo(ResourcePacksInfoPacket resourcePacksInfo, String packs) {
        // null means the feature is disabled. An empty selection still fires the optional pack event.
        if (packs != null) {
            this.optionalResourcePacksEvent = new SessionLoadOptionalResourcePacksEventImpl(session);
            if (!packs.isBlank()) {
                Map<UUID, ResourcePackHolder> optionalPackMap = Registries.OPTIONAL_RESOURCE_PACKS.get();
                Map<Integer, String> idToUuid = geyser.getNeteaseStorage().getOptionalPacks();
                for (String rawPackId : packs.split(",")) {
                    try {
                        String uuidStr = idToUuid.get(Integer.valueOf(rawPackId.trim()));
                        if (uuidStr != null) {
                            UUID packUuid = UUID.fromString(uuidStr);
                            if (optionalPackMap.containsKey(packUuid)) {
                                this.optionalResourcePacksEvent.getPacks().put(packUuid, optionalPackMap.get(packUuid));
                            }
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
            this.geyser.eventBus().fireEventElseKick(this.optionalResourcePacksEvent, session);
            if (session.isClosed()) {
                return PacketSignal.HANDLED;
            }
            resourcePacksInfo.getResourcePackInfos().addAll(this.optionalResourcePacksEvent.infoPacketEntries());
        }

        this.behaviorPackLoadEvent = new SessionLoadBehaviorPacksEventImpl(session);
        this.geyser.eventBus().fireEventElseKick(this.behaviorPackLoadEvent, session);
        if (session.isClosed()) {
            return PacketSignal.HANDLED;
        }
        resourcePacksInfo.getResourcePackInfos().addAll(this.behaviorPackLoadEvent.infoPacketEntries());

        resourcePacksInfo.setVibrantVisualsForceDisabled(!session.isAllowVibrantVisuals());

        resourcePacksInfo.setForcedToAccept(GeyserImpl.getInstance().config().gameplay().forceResourcePacks() ||
            resourcePackLoadEvent.isIntegratedPackActive());
        resourcePacksInfo.setWorldTemplateId(UUID.randomUUID());
        resourcePacksInfo.setWorldTemplateVersion("*");

        session.sendUpstreamPacket(resourcePacksInfo);

        GeyserLocale.loadGeyserLocale(session.locale());
        return PacketSignal.HANDLED;
    }

    @Override
    public PacketSignal handle(ResourcePackClientResponsePacket packet) {
        if (optionalPacksPending) {
            return PacketSignal.HANDLED;
        }
        if (session.getUpstream().isClosed() || session.isClosed()) {
            return PacketSignal.HANDLED;
        }

        if (finishedResourcePackSending) {
            session.disconnect("Illegal duplicate resource pack response packet received!");
            return PacketSignal.HANDLED;
        }

        switch (packet.getStatus()) {
            case COMPLETED -> {
                finishedResourcePackSending = true;
                if (geyser.config().java().authType() != AuthType.ONLINE) {
                    session.authenticate(session.getAuthData().name());
                } else if (!couldLoginUserByName(session.getAuthData().name())) {
                    // We must spawn the white world
                    session.connect();
                }
                geyser.getLogger().info(GeyserLocale.getLocaleStringLog("geyser.network.connect", session.getAuthData().name() +
                    " (" + session.protocolVersion() + ")"));
            }
            case SEND_PACKS -> {
                // Bedrock clients can send empty "send_packs" responses, in which case we shouldn't send anything back
                if (!packet.getPackIds().isEmpty()) {
                    // Keep the client's order within each category, but download regular packs before optional and behavior packs.
                    var orderedPackIds = packet.getPackIds().stream()
                        .sorted(Comparator.comparingInt(this::resourcePackDownloadOrder))
                        .toList();
                    session.executeInEventLoop(() -> {
                        if (session.getUpstream().isClosed() || session.isClosed() || finishedResourcePackSending) {
                            return;
                        }
                        packsToSend.addAll(orderedPackIds);
                        if (!packsToSend.isEmpty()) {
                            sendPackDataInfo(packsToSend.pop());
                        }
                    });
                    return PacketSignal.HANDLED;
                }
            }
            case HAVE_ALL_PACKS -> {
                ResourcePackStackPacket stackPacket = new ResourcePackStackPacket();
                stackPacket.setExperimentsPreviouslyToggled(false);
                stackPacket.setForcedToAccept(true);
                stackPacket.setGameVersion(session.getClientData().getGameVersion());
                stackPacket.getResourcePacks().addAll(this.resourcePackLoadEvent.orderedPacks());
                if (this.optionalResourcePacksEvent != null) {
                    stackPacket.getResourcePacks().addAll(this.optionalResourcePacksEvent.orderedPacks());
                }
                if (this.behaviorPackLoadEvent != null) {
                    stackPacket.getBehaviorPacks().addAll(this.behaviorPackLoadEvent.orderedPacks());
                }

                session.sendUpstreamPacket(stackPacket);
            }
            case REFUSED -> session.disconnect("disconnectionScreen.resourcePack");
            default -> {
                GeyserImpl.getInstance().getLogger().debug("received unknown status packet: " + packet);
                session.disconnect("disconnectionScreen.resourcePack");
            }
        }

        return PacketSignal.HANDLED;
    }

    @Override
    public PacketSignal handle(ModalFormResponsePacket packet) {
        if (session.getUpstream().isClosed() || session.isClosed()) {
            return PacketSignal.HANDLED;
        }
        session.executeInEventLoop(() -> session.getFormCache().handleResponse(packet));
        return PacketSignal.HANDLED;
    }

    private boolean couldLoginUserByName(String bedrockUsername) {
        if (geyser.config().savedUserLogins().contains(bedrockUsername)) {
            String authChain = geyser.authChainFor(bedrockUsername);
            if (authChain != null) {
                geyser.getLogger().info(GeyserLocale.getLocaleStringLog("geyser.auth.stored_credentials", session.getAuthData().name()));
                session.authenticateWithAuthChain(authChain);
                return true;
            }
        }
        PendingMicrosoftAuthentication.AuthenticationTask task = geyser.getPendingMicrosoftAuthentication().getTask(session.getAuthData().xuid());
        if (task != null) {
            return task.getAuthentication().isDone() && session.onMicrosoftLoginComplete(task);
        }

        return false;
    }

    @Override
    public PacketSignal handle(PlayerAuthInputPacket packet) {
        // This doesn't catch rotation, but for a niche case I don't exactly want to cache rotation...
        if (!session.isClosed() && session.isLoggingIn() && !packet.getMotion().equals(Vector2f.ZERO)) {
            SetTitlePacket titlePacket = new SetTitlePacket();
            titlePacket.setType(SetTitlePacket.Type.ACTIONBAR);
            titlePacket.setText(GeyserLocale.getPlayerLocaleString("geyser.auth.login.wait", session.locale()));
            titlePacket.setXuid("");
            titlePacket.setPlatformOnlineId("");
            session.sendUpstreamPacket(titlePacket);
        }

        return translateAndDefault(packet);
    }

    @Override
    public PacketSignal handle(ResourcePackChunkRequestPacket packet) {
        if (optionalPacksPending) {
            return PacketSignal.HANDLED;
        }
        if (session.getUpstream().isClosed() || session.isClosed()) {
            return PacketSignal.HANDLED;
        }

        // Resolve some console pack downloading issues.
        // See <https://github.com/PowerNukkitX/PowerNukkitX/pull/1997> for reference
        session.executeInEventLoop(() -> {
            if (session.getUpstream().isClosed() || session.isClosed()) {
                return;
            }
            chunkRequestQueue.add(packet);
            if (shouldThrottleResourcePackChunks()) {
                if (!currentlySendingChunks) {
                    currentlySendingChunks = true;
                    processNextChunk();
                }
            } else {
                processNextChunk();
            }
        });
        return PacketSignal.HANDLED;
    }

    public void processNextChunk() {
        ResourcePackChunkRequestPacket packet = chunkRequestQueue.poll();
        if (packet == null || session.isClosed()) {
            currentlySendingChunks = false;
            return;
        }

        ResourcePackHolder holder = findPackHolder(packet.getPackId());
        if (holder == null) {
            GeyserImpl.getInstance().getLogger().debug("Client %s tried to request pack id %s not sent to it!",
                session.bedrockUsername(), packet.getPackId());
            chunkRequestQueue.clear();
            session.disconnect("disconnectionScreen.resourcePack");
            return;
        }

        PackCodec codec = holder.codec();
        // If a remote pack ends up here, that usually implies that a client was not able to download the pack
        if (codec instanceof GeyserUrlPackCodec urlPackCodec) {
            ResourcePackLoader.testRemotePack(session, urlPackCodec, holder);
            if (!resourcePackLoadEvent.value(holder.uuid(), ResourcePackOption.Type.FALLBACK, true)) {
                session.disconnect("Unable to provide downloaded resource pack. Contact an administrator!");
                chunkRequestQueue.clear();
                return;
            }
        } else if (finishedResourcePackSending) {
            GeyserImpl.getInstance().getLogger().warning("Received resource pack chunk packet after stage completed! " + packet);
            session.disconnect("Duplicate resource pack packet received!");
            chunkRequestQueue.clear();
            return;
        }

        ResourcePackChunkDataPacket data = new ResourcePackChunkDataPacket();
        data.setChunkIndex(packet.getChunkIndex());
        data.setProgress((long) packet.getChunkIndex() * GeyserResourcePack.CHUNK_SIZE);
        data.setPackVersion(packet.getPackVersion());
        data.setPackId(packet.getPackId());

        int offset = packet.getChunkIndex() * GeyserResourcePack.CHUNK_SIZE;
        long remainingSize = codec.size() - offset;
        byte[] packData = new byte[(int) MathUtils.constrain(remainingSize, 0, GeyserResourcePack.CHUNK_SIZE)];

        try (SeekableByteChannel channel = codec.serialize()) {
            channel.position(offset);
            channel.read(ByteBuffer.wrap(packData, 0, packData.length));
        } catch (IOException e) {
            session.disconnect("disconnectionScreen.resourcePack");
            e.printStackTrace();
        }

        data.setData(Unpooled.wrappedBuffer(packData));

        if (shouldThrottleResourcePackChunks()) {
            // Also flushes packets
            // Avoids bursting slower / delayed clients
            session.sendUpstreamPacketImmediately(data);
            session.scheduleInEventLoop(this::processNextChunk, resourcePackChunkSendDelayMs(), TimeUnit.MILLISECONDS);
        } else {
            session.sendUpstreamPacket(data);
        }

        // Check if it is the last chunk and send next pack in queue when available.
        if (remainingSize <= GeyserResourcePack.CHUNK_SIZE && !packsToSend.isEmpty()) {
            sendPackDataInfo(packsToSend.pop());
        }
    }

    private int resourcePackDownloadOrder(String id) {
        String[] packId = id.split("_");
        if (packId.length < 2) {
            return 3;
        }

        UUID uuid;
        try {
            uuid = UUID.fromString(packId[0]);
        } catch (IllegalArgumentException e) {
            return 3;
        }

        if (this.behaviorPackLoadEvent != null && this.behaviorPackLoadEvent.getPacks().containsKey(uuid)) {
            return 2;
        }
        if (this.optionalResourcePacksEvent != null && this.optionalResourcePacksEvent.getPacks().containsKey(uuid)) {
            return 1;
        }
        if (this.resourcePackLoadEvent.getPacks().containsKey(uuid)) {
            return 0;
        }
        return 3;
    }

    private ResourcePackHolder findPackHolder(UUID packId) {
        ResourcePackHolder holder = this.resourcePackLoadEvent.getPacks().get(packId);
        if (holder == null && this.optionalResourcePacksEvent != null) {
            holder = this.optionalResourcePacksEvent.getPacks().get(packId);
        }
        if (holder == null && this.behaviorPackLoadEvent != null) {
            holder = this.behaviorPackLoadEvent.getPacks().get(packId);
        }
        return holder;
    }

    private void sendPackDataInfo(String id) {
        ResourcePackDataInfoPacket data = new ResourcePackDataInfoPacket();
        String[] packID = id.split("_");

        if (packID.length < 2) {
            GeyserImpl.getInstance().getLogger().debug("Client %s tried to request invalid pack id %s!",
                session.bedrockUsername(), Arrays.toString(packID));
            session.disconnect("disconnectionScreen.resourcePack");
            return;
        }

        UUID packId;
        try {
            packId = UUID.fromString(packID[0]);
        } catch (IllegalArgumentException e) {
            GeyserImpl.getInstance().getLogger().debug("Client %s tried to request pack with an invalid id %s)",
                session.bedrockUsername(), id);
            session.disconnect("disconnectionScreen.resourcePack");
            return;
        }

        ResourcePackHolder holder = null;
        if (this.resourcePackLoadEvent.getPacks().containsKey(packId)) {
            holder = this.resourcePackLoadEvent.getPacks().get(packId);
            data.setType(ResourcePackType.RESOURCES);
        }
        if (this.optionalResourcePacksEvent != null && this.optionalResourcePacksEvent.getPacks().containsKey(packId)) {
            holder = this.optionalResourcePacksEvent.getPacks().get(packId);
            data.setType(ResourcePackType.RESOURCES);
        }
        if (this.behaviorPackLoadEvent != null && this.behaviorPackLoadEvent.getPacks().containsKey(packId)) {
            holder = this.behaviorPackLoadEvent.getPacks().get(packId);
            data.setType(ResourcePackType.DATA_ADD_ON);
        }

        if (holder == null) {
            GeyserImpl.getInstance().getLogger().debug("Client %s tried to request pack id %s not sent to it!",
                session.bedrockUsername(), id);
            session.disconnect("disconnectionScreen.resourcePack");
            return;
        }

        ResourcePack pack = holder.pack();
        PackCodec codec = pack.codec();
        ResourcePackManifest.Header header = pack.manifest().header();

        data.setPackId(header.uuid());
        int chunkCount = (int) Math.ceil(codec.size() / (double) GeyserResourcePack.CHUNK_SIZE);
        data.setChunkCount(chunkCount);
        data.setCompressedPackSize(codec.size());
        data.setMaxChunkSize(GeyserResourcePack.CHUNK_SIZE);
        data.setHash(codec.sha256());
        data.setPackVersion(packID[1]);
        data.setPremium(false);

        session.sendUpstreamPacket(data);
    }

    private boolean shouldThrottleResourcePackChunks() {
        return NeteaseResourcePackChunkThrottle.shouldThrottle(
            geyser.config().netease().resourcePackChunkSendDelayMs(), isConsole());
    }

    private int resourcePackChunkSendDelayMs() {
        return NeteaseResourcePackChunkThrottle.chunkSendDelayMs(
            geyser.config().netease().resourcePackChunkSendDelayMs(), isConsole(), PACKET_SEND_DELAY);
    }

    private boolean isConsole() {
        BedrockPlatform platform = session.platform();
        return platform == BedrockPlatform.PS4 || platform == BedrockPlatform.XBOX || platform == BedrockPlatform.NX;
    }
}
