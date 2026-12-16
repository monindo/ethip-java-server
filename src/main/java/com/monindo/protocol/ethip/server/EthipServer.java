package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.diagnostics.DiagnosticListener;
import com.monindo.protocol.ethip.diagnostics.Statistics;
import com.monindo.protocol.ethip.server.internal.Network;
import com.monindo.protocol.ethip.server.internal.ServerContext;
import com.monindo.protocol.ethip.server.logix.TagStore;
import com.monindo.protocol.ethip.support.Diagnostics;
import com.monindo.protocol.ethip.transport.EventLoop;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * An EtherNet/IP target: discovery, explicit messaging, class 3 connections, class 1 I/O connections when the
 * application declares them, and, with a {@link TagStore}, the Logix tag services. No socket opens before {@link #start()}. Every change that a client asks for is refused until the
 * {@link WritePolicy} allows it.
 *
 * <p>EtherNet/IP does not authenticate clients. Use the server on a network that only trusted hosts reach.
 */
public final class EthipServer implements AutoCloseable {

    private static final int IO_PORT = 2222;

    private final Builder config;
    private EventLoop loop;
    private ExecutorService ownCallbacks;
    private Diagnostics diagnostics;
    private Network network;
    private boolean closed;

    private EthipServer(Builder config) {
        this.config = config;
    }

    /**
     * Starts a configuration.
     *
     * @return the builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /** The configuration of a server. */
    public static final class Builder {

        private InetSocketAddress bind;
        private DeviceIdentity identity;
        private WritePolicy policy = WritePolicy.denyAll();
        private ServerLimits limits = ServerLimits.defaults();
        private final List<IpNetwork> allowed = new ArrayList<>();
        private final Map<Integer, AssemblyObject> assemblies = new LinkedHashMap<>();
        private TagStore tags;
        private String programName;
        private boolean ignoreExtraWriteData;
        private KeyCheck keyCheck = KeyCheck.STRICT;
        private NetworkInterface networkInterface = NetworkInterface.unspecified();
        private int slot;
        private Executor callbacks;
        private DiagnosticListener listener = e -> {
        };
        private Runnable onReset = () -> {
        };
        private Consumer<String> onTagWrite = t -> {
        };
        private Consumer<Integer> onAssemblyWrite = a -> {
        };
        private final List<ServerContext.IoPoint> ioPoints = new ArrayList<>();
        private InetSocketAddress multicast;
        private IoListener ioListener = new IoListener() {
        };
        private int ioLocalPort = IO_PORT;
        private int ioPeerPort = IO_PORT;

        private Builder() {
        }

        private Builder(Builder o) {
            bind = o.bind;
            identity = o.identity;
            policy = o.policy;
            limits = o.limits;
            allowed.addAll(o.allowed);
            assemblies.putAll(o.assemblies);
            tags = o.tags;
            programName = o.programName;
            ignoreExtraWriteData = o.ignoreExtraWriteData;
            keyCheck = o.keyCheck;
            networkInterface = o.networkInterface;
            slot = o.slot;
            callbacks = o.callbacks;
            listener = o.listener;
            onReset = o.onReset;
            onTagWrite = o.onTagWrite;
            onAssemblyWrite = o.onAssemblyWrite;
            ioPoints.addAll(o.ioPoints);
            multicast = o.multicast;
            ioListener = o.ioListener;
            ioLocalPort = o.ioLocalPort;
            ioPeerPort = o.ioPeerPort;
        }

        /**
         * Sets the local address for TCP and UDP. There is no default. UDP broadcast discovery needs the wildcard
         * address.
         *
         * @param address local address and port; port 0 picks a free port
         * @return this builder
         */
        public Builder bindAddress(InetSocketAddress address) {
            this.bind = Objects.requireNonNull(address, "address");
            return this;
        }

        /**
         * Sets the identity of the device. There is no default.
         *
         * @param deviceIdentity identity; the vendor id is assigned by ODVA
         * @return this builder
         */
        public Builder identity(DeviceIdentity deviceIdentity) {
            this.identity = Objects.requireNonNull(deviceIdentity, "identity");
            return this;
        }

        /**
         * Sets what clients may change. The default refuses everything.
         *
         * @param writePolicy the policy
         * @return this builder
         */
        public Builder policy(WritePolicy writePolicy) {
            this.policy = Objects.requireNonNull(writePolicy, "policy");
            return this;
        }

        /**
         * Replaces all bounds.
         *
         * @param serverLimits the bounds
         * @return this builder
         */
        public Builder limits(ServerLimits serverLimits) {
            this.limits = Objects.requireNonNull(serverLimits, "limits");
            return this;
        }

        /**
         * Restricts the peers. Without any block, every host that reaches the bound address is served.
         *
         * @param block an allowed address block
         * @return this builder
         */
        public Builder allowPeers(IpNetwork block) {
            allowed.add(Objects.requireNonNull(block, "block"));
            return this;
        }

        /**
         * Adds an instance of the Assembly object.
         *
         * @param assembly the assembly
         * @return this builder
         */
        public Builder assembly(AssemblyObject assembly) {
            if (assemblies.putIfAbsent(assembly.instance(), assembly) != null) {
                throw new IllegalArgumentException("assembly instance used twice: " + assembly.instance());
            }
            return this;
        }

        /**
         * Offers Logix tags.
         *
         * @param store the tags
         * @return this builder
         */
        public Builder tags(TagStore store) {
            this.tags = Objects.requireNonNull(store, "store");
            return this;
        }

        /**
         * Sets the program name that the server gives to Logix tag clients. Some of them read it when they open.
         * The server gives it only when it offers tags. Without this call it is the product name of the identity, cut
         * to 40 characters.
         *
         * @param name 1 to 40 printable ASCII characters
         * @return this builder
         */
        public Builder programName(String name) {
            if (name.isEmpty() || name.length() > 40 || !name.chars().allMatch(c -> c >= 0x20 && c < 0x7F)) {
                throw new IllegalArgumentException("program name out of range");
            }
            this.programName = name;
            return this;
        }

        /**
         * Accepts a Write Tag request that holds more octets than the values that it declares. The server writes the
         * declared values and ignores the rest. Some clients send such requests. The server refuses them by default,
         * because a request that does not match its own lengths is malformed. The setting changes nothing else: the
         * policy, the type and the count are checked in the same way.
         *
         * @param ignore true to ignore the extra octets, default false
         * @return this builder
         */
        public Builder ignoreDataAfterTagWrite(boolean ignore) {
            this.ignoreExtraWriteData = ignore;
            return this;
        }

        /**
         * Sets how the electronic key of a connection request is compared with the identity. A request that the
         * comparison refuses is reported as a {@code SECURITY_REFUSED} diagnostic with the key, the identity and the
         * setting that accepts it.
         *
         * @param check the comparison, {@link KeyCheck#STRICT} by default
         * @return this builder
         */
        public Builder keyCheck(KeyCheck check) {
            this.keyCheck = Objects.requireNonNull(check, "check");
            return this;
        }

        /**
         * Sets the values of the Ethernet Link object.
         *
         * @param values link values
         * @return this builder
         */
        public Builder networkInterface(NetworkInterface values) {
            this.networkInterface = Objects.requireNonNull(values, "values");
            return this;
        }

        /**
         * Sets the backplane slot that routed requests name, 0 by default.
         *
         * @param slotNumber 0 to 255
         * @return this builder
         */
        public Builder slot(int slotNumber) {
            if (slotNumber < 0 || slotNumber > 255) {
                throw new IllegalArgumentException("slot out of range");
            }
            this.slot = slotNumber;
            return this;
        }

        /**
         * Sets the executor for the listeners. The server does not shut it down.
         *
         * @param executor the executor
         * @return this builder
         */
        public Builder callbackExecutor(Executor executor) {
            this.callbacks = Objects.requireNonNull(executor, "executor");
            return this;
        }

        /**
         * Sets the receiver of diagnostic events.
         *
         * @param diagnosticListener the listener
         * @return this builder
         */
        public Builder diagnostics(DiagnosticListener diagnosticListener) {
            this.listener = Objects.requireNonNull(diagnosticListener, "listener");
            return this;
        }

        /**
         * Called after an allowed Reset request. The server itself does not restart.
         *
         * @param action the action
         * @return this builder
         */
        public Builder onReset(Runnable action) {
            this.onReset = Objects.requireNonNull(action, "action");
            return this;
        }

        /**
         * Called after a client wrote a tag.
         *
         * @param action receives the tag name
         * @return this builder
         */
        public Builder onTagWrite(Consumer<String> action) {
            this.onTagWrite = Objects.requireNonNull(action, "action");
            return this;
        }

        /**
         * Called after a client wrote an assembly.
         *
         * @param action receives the instance id
         * @return this builder
         */
        public Builder onAssemblyWrite(Consumer<Integer> action) {
            this.onAssemblyWrite = Objects.requireNonNull(action, "action");
            return this;
        }

        /**
         * Offers an exclusive-owner I/O connection: one originator writes {@code output} and reads {@code input},
         * cyclically on UDP port 2222. The connection opens only when the {@link WritePolicy} allows the output
         * assembly, and the configuration assembly when the originator sends configuration data.
         *
         * @param configuration configuration assembly, or {@code null} for none
         * @param output        assembly that the originator writes
         * @param input         assembly that the originator reads
         * @return this builder
         */
        public Builder exclusiveOwner(AssemblyObject configuration, AssemblyObject output, AssemblyObject input) {
            Objects.requireNonNull(output, "output");
            return ioPoint(new ServerContext.IoPoint(IoListener.Type.EXCLUSIVE_OWNER, configuration,
                    output.instance(), output, Objects.requireNonNull(input, "input")));
        }

        /**
         * Offers an input-only I/O connection: an originator reads {@code input} and sends a heartbeat.
         *
         * @param configuration  configuration assembly, or {@code null} for none
         * @param heartbeatPoint connection point that the heartbeat names, 1 to 0xFFFF, not an assembly with data
         * @param input          assembly that the originator reads
         * @return this builder
         */
        public Builder inputOnly(AssemblyObject configuration, int heartbeatPoint, AssemblyObject input) {
            return ioPoint(new ServerContext.IoPoint(IoListener.Type.INPUT_ONLY, configuration, heartbeatPoint, null,
                    Objects.requireNonNull(input, "input")));
        }

        /**
         * Offers a listen-only I/O connection: an originator listens to the multicast data of {@code input} that an
         * exclusive-owner or input-only connection already causes. It needs {@link #multicast(InetAddress)}.
         *
         * @param configuration  configuration assembly, or {@code null} for none
         * @param heartbeatPoint connection point that the heartbeat names, 1 to 0xFFFF, not an assembly with data
         * @param input          assembly that the originator reads
         * @return this builder
         */
        public Builder listenOnly(AssemblyObject configuration, int heartbeatPoint, AssemblyObject input) {
            return ioPoint(new ServerContext.IoPoint(IoListener.Type.LISTEN_ONLY, configuration, heartbeatPoint, null,
                    Objects.requireNonNull(input, "input")));
        }

        private Builder ioPoint(ServerContext.IoPoint point) {
            if (point.outputPoint() < 1 || point.outputPoint() > 0xFFFF) {
                throw new IllegalArgumentException("connection point out of range");
            }
            if (ioPoints.stream().anyMatch(p -> p.outputPoint() == point.outputPoint()
                    && p.input().instance() == point.input().instance())) {
                throw new IllegalArgumentException("connection points declared twice");
            }
            ioPoints.add(point);
            return this;
        }

        /**
         * Allows multicast input data. Without this call, the server refuses multicast connections. Each input
         * assembly uses one group, counted from {@code firstGroup} in the order of the declarations. The datagrams
         * have a time to live of 1.
         *
         * @param firstGroup an IPv4 group in 239.192.0.0/14, the block that EtherNet/IP devices use
         * @return this builder
         */
        public Builder multicast(InetAddress firstGroup) {
            byte[] a = firstGroup.getAddress();
            if (a.length != 4 || (a[0] & 0xFF) != 239 || (a[1] & 0xFC) != 192) {
                throw new IllegalArgumentException("multicast group outside 239.192.0.0/14");
            }
            this.multicast = new InetSocketAddress(firstGroup, IO_PORT);
            return this;
        }

        /**
         * Sets the receiver of I/O connection changes.
         *
         * @param listener the listener
         * @return this builder
         */
        public Builder ioListener(IoListener listener) {
            this.ioListener = Objects.requireNonNull(listener, "listener");
            return this;
        }

        /** For tests on one host, where the two sides cannot both use port 2222. */
        Builder ioPorts(int local, int peer) {
            this.ioLocalPort = local;
            this.ioPeerPort = peer;
            return this;
        }

        /**
         * Creates the server.
         *
         * @return a server that is not started yet
         * @throws IllegalStateException without bind address or identity
         */
        public EthipServer build() {
            if (bind == null || identity == null) {
                throw new IllegalStateException("bindAddress() and identity() are required");
            }
            ioPoints.forEach(this::check);
            return new EthipServer(new Builder(this));
        }

        /** The assemblies of an I/O connection point are those of the server, and small enough to send. */
        private void check(ServerContext.IoPoint point) {
            for (AssemblyObject a : new AssemblyObject[] {point.config(), point.output(), point.input()}) {
                if (a != null && assemblies.get(a.instance()) != a) {
                    throw new IllegalStateException("assembly " + a.instance() + " of an I/O point is not added");
                }
            }
            for (AssemblyObject a : new AssemblyObject[] {point.output(), point.input()}) {
                if (a != null && a.size() > limits.ioDataOctets()) {
                    throw new IllegalStateException("assembly " + a.instance()
                            + " is larger than ServerLimits ioDataOctets");
                }
            }
            AssemblyObject heartbeat = point.output() == null ? assemblies.get(point.outputPoint()) : null;
            if (heartbeat != null && heartbeat.size() != 0) {
                throw new IllegalStateException("heartbeat point " + point.outputPoint() + " is an assembly");
            }
            if (point.type() == IoListener.Type.LISTEN_ONLY && multicast == null) {
                throw new IllegalStateException("listen-only connections need multicast()");
            }
        }
    }

    private String programName() {
        if (config.programName != null) {
            return config.programName;
        }
        String product = config.identity.productName();
        return product.length() > 40 ? product.substring(0, 40) : product;
    }

    /**
     * Opens the TCP and UDP sockets and serves clients.
     *
     * @throws UncheckedIOException when the address cannot be bound
     */
    public synchronized void start() {
        if (closed) {
            throw new IllegalStateException("server closed");
        }
        if (network != null) {
            return;
        }
        Executor callbacks = config.callbacks;
        if (callbacks == null) {
            ownCallbacks = Executors.newSingleThreadExecutor(
                    Thread.ofPlatform().name("ethip-server-callback").daemon(true).factory());
            callbacks = ownCallbacks;
        }
        diagnostics = new Diagnostics(config.listener, callbacks);
        ServerContext context = new ServerContext(new ServerContext.Config(config.identity, config.policy,
                config.limits, config.assemblies, Optional.ofNullable(config.tags), programName(), config.ignoreExtraWriteData, config.networkInterface, config.slot, config.onReset,
                config.onTagWrite, config.onAssemblyWrite, new ServerContext.IoConfig(config.ioPoints,
                        config.multicast, config.ioListener, config.ioLocalPort, config.ioPeerPort), config.keyCheck),
                diagnostics,
                callbacks);
        loop = EventLoop.start("ethip-server-io", diagnostics);
        CompletableFuture<Network> opened = new CompletableFuture<>();
        EventLoop running = loop;
        running.execute(() -> {
            try {
                opened.complete(Network.open(running, context, config.allowed, config.bind));
            } catch (IOException | RuntimeException e) {
                opened.completeExceptionally(e);
            }
        });
        try {
            network = opened.join();
        } catch (CompletionException e) {
            release();
            if (e.getCause() instanceof IOException io) {
                throw new UncheckedIOException("cannot bind " + config.bind, io);
            }
            throw e;
        }
    }

    /**
     * Returns the bound address, with the port that was picked.
     *
     * @return the address of TCP and UDP
     * @throws IllegalStateException when the server is not started
     */
    public synchronized InetSocketAddress address() {
        if (network == null || closed) {
            throw new IllegalStateException("server not started");
        }
        return network.address();
    }

    /** The I/O socket address, for tests; {@code null} without I/O connection points. */
    synchronized InetSocketAddress ioAddress() {
        if (network == null || closed) {
            throw new IllegalStateException("server not started");
        }
        return network.ioAddress();
    }

    /**
     * Returns the event counters.
     *
     * @return a snapshot
     */
    public synchronized Statistics statistics() {
        return diagnostics == null ? new Statistics(Map.of()) : diagnostics.statistics();
    }

    /** Closes every session and socket. */
    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            release();
        }
    }

    private void release() {
        if (loop != null) {
            loop.close();
            loop = null;
        }
        if (ownCallbacks != null) {
            ownCallbacks.shutdown();
            ownCallbacks = null;
        }
    }
}
