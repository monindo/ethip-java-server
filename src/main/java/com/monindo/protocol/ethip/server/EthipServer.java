package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.diagnostics.DiagnosticListener;
import com.monindo.protocol.ethip.diagnostics.Statistics;
import com.monindo.protocol.ethip.server.internal.Network;
import com.monindo.protocol.ethip.server.internal.ServerContext;
import com.monindo.protocol.ethip.server.logix.TagStore;
import com.monindo.protocol.ethip.support.AnomalyReports;
import com.monindo.protocol.ethip.support.Diagnostics;
import com.monindo.protocol.ethip.transport.EventLoop;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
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
 * application declares them, and, with a {@link TagStore}, the Logix tag services.
 * {@snippet class=JavadocSnippetsTest region=quick-start}
 *
 * <h2>Life cycle</h2>
 * <ol>
 * <li>{@link #builder()} starts the configuration. {@link Builder#bindAddress bindAddress} and
 *     {@link Builder#identity identity} are required; every other setting has a safe default.</li>
 * <li>{@link Builder#build()} checks the configuration and creates the server. No socket opens yet.</li>
 * <li>{@link #start()} opens the TCP and UDP sockets, and the I/O socket on UDP port 2222 when the application
 *     declares I/O connection points.</li>
 * <li>{@link #close()} closes every session, connection and socket. Use a try-with-resources statement.</li>
 * </ol>
 *
 * <h2>Configuration</h2>
 * {@snippet class=JavadocSnippetsTest region=configure}
 *
 * <h2>What clients may change</h2>
 * Every change that a client asks for is refused until the {@link WritePolicy} allows it: tag and assembly writes,
 * the Reset service, and I/O connections that write an assembly. The client then gets status 0x0F (privilege
 * violation). The listeners {@link Builder#onTagWrite onTagWrite}, {@link Builder#onAssemblyWrite onAssemblyWrite}
 * and {@link Builder#onReset onReset} tell the application about each change that the policy allowed.
 *
 * <h2>Threads</h2>
 * The server is safe for use by many threads. It answers clients on its own network thread, and calls the listeners
 * on the callback executor. At most 256 calls wait for the executor: the server drops the next ones, except those
 * of the {@link IoListener}, which come later. It counts both as
 * {@link com.monindo.protocol.ethip.diagnostics.DiagnosticEvent.Type#SECURITY_OVERLOAD SECURITY_OVERLOAD} events.
 * A listener that throws an exception gives a
 * {@link com.monindo.protocol.ethip.diagnostics.DiagnosticEvent.Type#HANDLER_ERROR HANDLER_ERROR} event and does
 * not stop the server.
 *
 * <p>EtherNet/IP does not authenticate clients. Use the server on a network that only trusted hosts reach, and use
 * {@link Builder#allowPeers(IpNetwork)} to serve only known hosts.
 */
public final class EthipServer implements AutoCloseable {

    private static final int IO_PORT = 2222;

    private final Builder config;
    private EventLoop loop;
    private ExecutorService ownCallbacks;
    // Volatile, not read under the lock: close() holds the lock while it waits for the I/O thread.
    private volatile Diagnostics diagnostics;
    private Network network;
    private boolean closed;

    private EthipServer(Builder config) {
        this.config = config;
    }

    /**
     * Starts the configuration of a server.
     *
     * @return a builder with the default settings
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * The configuration of a server. Set the bind address and the identity, then call {@link #build()}. Each method
     * returns this builder. A builder is not safe for use by many threads.
     */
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
        private boolean anomalyReports;
        private NetworkInterface networkInterface = NetworkInterface.unspecified();
        private int slot;
        private Executor callbacks;
        private WriteHandler writeHandler;
        private Duration writeHandlerTimeout = Duration.ofSeconds(10);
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
            anomalyReports = o.anomalyReports;
            networkInterface = o.networkInterface;
            slot = o.slot;
            callbacks = o.callbacks;
            writeHandler = o.writeHandler;
            writeHandlerTimeout = o.writeHandlerTimeout;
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
         * @param address local address and port, usually {@code 44818}; port 0 picks a free port
         * @return this builder
         * @throws NullPointerException if {@code address} is {@code null}
         */
        public Builder bindAddress(InetSocketAddress address) {
            this.bind = Objects.requireNonNull(address, "address");
            return this;
        }

        /**
         * Sets the identity of the device. There is no default. The server gives it in ListIdentity replies and in
         * the Identity object, and compares it with the electronic key of a connection request.
         *
         * @param deviceIdentity identity; the vendor id is assigned by ODVA
         * @return this builder
         * @throws NullPointerException if {@code deviceIdentity} is {@code null}
         */
        public Builder identity(DeviceIdentity deviceIdentity) {
            this.identity = Objects.requireNonNull(deviceIdentity, "identity");
            return this;
        }

        /**
         * Sets what clients may change. The default, {@link WritePolicy#denyAll()}, refuses every change.
         *
         * @param writePolicy the policy
         * @return this builder
         * @throws NullPointerException if {@code writePolicy} is {@code null}
         */
        public Builder policy(WritePolicy writePolicy) {
            this.policy = Objects.requireNonNull(writePolicy, "policy");
            return this;
        }

        /**
         * Replaces all bounds. The default is {@link ServerLimits#defaults()}.
         *
         * @param serverLimits the bounds
         * @return this builder
         * @throws NullPointerException if {@code serverLimits} is {@code null}
         */
        public Builder limits(ServerLimits serverLimits) {
            this.limits = Objects.requireNonNull(serverLimits, "limits");
            return this;
        }

        /**
         * Restricts the peers. Without any block, every host that reaches the bound address is served. Call it once
         * for each block: a host in any of the blocks is served. The server closes a TCP connection from another
         * host at once, and does not answer its datagrams.
         *
         * @param block an allowed address block
         * @return this builder
         * @throws NullPointerException if {@code block} is {@code null}
         */
        public Builder allowPeers(IpNetwork block) {
            allowed.add(Objects.requireNonNull(block, "block"));
            return this;
        }

        /**
         * Adds an instance of the Assembly object. Clients read its data; they write it only when the policy allows
         * the instance. The application keeps the object and changes its data at any time.
         *
         * @param assembly the assembly
         * @return this builder
         * @throws IllegalArgumentException if another assembly has the same instance id
         */
        public Builder assembly(AssemblyObject assembly) {
            if (assemblies.putIfAbsent(assembly.instance(), assembly) != null) {
                throw new IllegalArgumentException("assembly instance used twice: " + assembly.instance());
            }
            return this;
        }

        /**
         * Offers Logix tags. The server then answers the tag services of a Logix controller. The application keeps
         * the store and changes its values at any time.
         *
         * @param store the tags
         * @return this builder
         * @throws NullPointerException if {@code store} is {@code null}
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
         * @throws IllegalArgumentException if {@code name} is out of range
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
         * @throws NullPointerException if {@code check} is {@code null}
         */
        public Builder keyCheck(KeyCheck check) {
            this.keyCheck = Objects.requireNonNull(check, "check");
            return this;
        }

        /**
         * Logs a report when a client sends a message that does not follow the protocol. Each report is one WARNING
         * line on the {@link System.Logger} named {@code com.monindo.protocol.ethip.anomaly}: a link to open an
         * issue, then the report as JSON. The report holds the message, with IP addresses, tag names and process data
         * removed. The server never sends a report: you read the line and you open the issue.
         *
         * @param enabled true to log the reports, default false
         * @return this builder
         */
        public Builder anomalyReports(boolean enabled) {
            this.anomalyReports = enabled;
            return this;
        }

        /**
         * Sets the values of the Ethernet Link object. The default is {@link NetworkInterface#unspecified()}.
         *
         * @param values link values
         * @return this builder
         * @throws NullPointerException if {@code values} is {@code null}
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
         * @throws IllegalArgumentException if {@code slotNumber} is out of range
         */
        public Builder slot(int slotNumber) {
            if (slotNumber < 0 || slotNumber > 255) {
                throw new IllegalArgumentException("slot out of range");
            }
            this.slot = slotNumber;
            return this;
        }

        /**
         * Sets the executor for the listeners. The server does not shut it down. By default, the server uses one
         * thread of its own, so the listeners run one at a time and in order. With an executor of many threads,
         * the calls can overlap, except the calls of the {@link IoListener} for one connection.
         *
         * @param executor the executor
         * @return this builder
         * @throws NullPointerException if {@code executor} is {@code null}
         */
        public Builder callbackExecutor(Executor executor) {
            this.callbacks = Objects.requireNonNull(executor, "executor");
            return this;
        }

        /**
         * Sets the handler that decides each write of an explicit message before the server stores it and answers. The
         * {@link WritePolicy} must still allow the write. By default there is no handler: the policy alone decides.
         * The handler does not see the data that an I/O connection writes: limit those clients with
         * {@link #allowPeers}.
         *
         * @param handler the handler
         * @return this builder
         * @throws NullPointerException if {@code handler} is {@code null}
         */
        public Builder writeHandler(WriteHandler handler) {
            this.writeHandler = Objects.requireNonNull(handler, "handler");
            return this;
        }

        /**
         * Sets how long the server waits for the {@link WriteHandler} before it refuses the write. Keep it shorter
         * than the request timeout of the clients, else they give up first.
         *
         * @param timeout from 100 milliseconds to 60 seconds; default 10 seconds
         * @return this builder
         * @throws IllegalArgumentException if {@code timeout} is out of range
         */
        public Builder writeHandlerTimeout(Duration timeout) {
            if (timeout.compareTo(Duration.ofMillis(100)) < 0 || timeout.compareTo(Duration.ofSeconds(60)) > 0) {
                throw new IllegalArgumentException("writeHandlerTimeout out of range: " + timeout);
            }
            this.writeHandlerTimeout = timeout;
            return this;
        }

        /**
         * Sets the receiver of diagnostic events. Each event names the setting that changes the behaviour, when
         * there is one. Without a listener, the server only counts the events: see {@link EthipServer#statistics()}.
         *
         * @param diagnosticListener the listener; it runs on the callback executor
         * @return this builder
         * @throws NullPointerException if {@code diagnosticListener} is {@code null}
         */
        public Builder diagnostics(DiagnosticListener diagnosticListener) {
            this.listener = Objects.requireNonNull(diagnosticListener, "listener");
            return this;
        }

        /**
         * Called after an allowed Reset request. The server itself does not restart: the application decides what a
         * reset does. The policy must allow the Reset service ({@link WritePolicy.Builder#allowReset()}).
         *
         * @param action the action; it runs on the callback executor
         * @return this builder
         * @throws NullPointerException if {@code action} is {@code null}
         */
        public Builder onReset(Runnable action) {
            this.onReset = Objects.requireNonNull(action, "action");
            return this;
        }

        /**
         * Called after a client wrote a tag. The value is already in the store: read it with
         * {@link TagStore#get(String)}.
         *
         * @param action receives the tag name, the full name for a program tag; it runs on the callback executor
         * @return this builder
         * @throws NullPointerException if {@code action} is {@code null}
         */
        public Builder onTagWrite(Consumer<String> action) {
            this.onTagWrite = Objects.requireNonNull(action, "action");
            return this;
        }

        /**
         * Called after a client wrote an assembly with an explicit message or with configuration data. Output data of
         * an I/O connection goes to {@link IoListener#outputChanged} instead.
         *
         * @param action receives the instance id; it runs on the callback executor
         * @return this builder
         * @throws NullPointerException if {@code action} is {@code null}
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
         * <p>{@link IoListener#outputChanged} receives the output data. When the connection ends, the output assembly
         * keeps its last data: {@link IoListener#ended} is where the application puts its outputs in a safe state.
         *
         * @param configuration configuration assembly, or {@code null} for none
         * @param output        assembly that the originator writes
         * @param input         assembly that the originator reads
         * @return this builder
         * @throws IllegalArgumentException if the same output and input points are declared twice
         * @throws NullPointerException     if {@code output} or {@code input} is {@code null}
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
         * @throws IllegalArgumentException if {@code heartbeatPoint} is out of range, or if the same points are
         *                                  declared twice
         * @throws NullPointerException     if {@code input} is {@code null}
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
         * @throws IllegalArgumentException if {@code heartbeatPoint} is out of range, or if the same points are
         *                                  declared twice
         * @throws NullPointerException     if {@code input} is {@code null}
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
         * @throws IllegalArgumentException if {@code firstGroup} is not in 239.192.0.0/14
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
         * Sets the receiver of I/O connection changes. Without it, the server keeps the output data in the output
         * assembly and tells the application nothing.
         *
         * @param listener the listener; it runs on the callback executor
         * @return this builder
         * @throws NullPointerException if {@code listener} is {@code null}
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
         * Creates the server. The builder can then make another server with the same settings.
         *
         * @return a server that is not started yet
         * @throws IllegalStateException without bind address or identity, or when an I/O connection point is not
         *                               valid: an assembly not added with {@link #assembly(AssemblyObject)}, an
         *                               assembly larger than {@link ServerLimits#ioDataOctets()}, a heartbeat point
         *                               that is an assembly with data, or a listen-only point without
         *                               {@link #multicast multicast} group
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

    /** The settings of the builder, as the network layer reads them. */
    private ServerContext.Config configuration() {
        ServerContext.Device device = new ServerContext.Device(config.identity, programName(),
                config.networkInterface, config.slot);
        ServerContext.Actions actions = new ServerContext.Actions(config.onReset, config.onTagWrite,
                config.onAssemblyWrite, Optional.ofNullable(config.writeHandler), config.writeHandlerTimeout);
        ServerContext.IoConfig io = new ServerContext.IoConfig(config.ioPoints, config.multicast, config.ioListener,
                config.ioLocalPort, config.ioPeerPort);
        return new ServerContext.Config(device, config.policy, config.limits, config.assemblies,
                Optional.ofNullable(config.tags), actions, io,
                new ServerContext.Compatibility(config.ignoreExtraWriteData, config.keyCheck));
    }

    private String programName() {
        if (config.programName != null) {
            return config.programName;
        }
        String product = config.identity.productName();
        return product.length() > 40 ? product.substring(0, 40) : product;
    }

    /**
     * Opens the TCP and UDP sockets and serves clients. The I/O socket on UDP port 2222 opens too when the server
     * has I/O connection points. A second call does nothing.
     *
     * @throws UncheckedIOException  when the address cannot be bound, for example when another program uses the port
     * @throws IllegalStateException when the server is closed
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
        ServerContext context = new ServerContext(configuration(), diagnostics, callbacks);
        if (config.anomalyReports) {
            AnomalyReports anomalies = new AnomalyReports("server", callbacks, AnomalyReports.systemLogger(),
                    Map.of("ignoreDataAfterTagWrite", config.ignoreExtraWriteData, "keyCheck",
                            config.keyCheck.name()), System::nanoTime);
            anomalies.library("ethip-server", EthipServer.class);
            context.anomalies(anomalies);
            diagnostics.reporter(anomalies::reported);
        }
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
     * Returns the bound address, with the port that was picked. Use it after a bind to port 0.
     *
     * @return the address of TCP and UDP
     * @throws IllegalStateException when the server is not started, or is closed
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
     * Returns the number of diagnostic events of each type since {@link #start()}. The counts include the events that
     * the server did not give to the listener.
     *
     * @return a snapshot; all counts are 0 before {@link #start()}
     */
    public Statistics statistics() {
        Diagnostics d = diagnostics;
        return d == null ? new Statistics(Map.of()) : d.statistics();
    }

    /**
     * Closes every session, connection and socket, and stops the threads of the server. The I/O connections end:
     * {@link IoListener#ended} is called for each one. A second call does nothing. A closed server cannot start again.
     */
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
