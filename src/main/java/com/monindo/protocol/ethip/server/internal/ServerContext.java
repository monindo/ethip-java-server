package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
import com.monindo.protocol.ethip.server.WriteHandler;
import com.monindo.protocol.ethip.server.AssemblyObject;
import com.monindo.protocol.ethip.server.IoListener;
import com.monindo.protocol.ethip.server.KeyCheck;
import com.monindo.protocol.ethip.server.NetworkInterface;
import com.monindo.protocol.ethip.server.ServerLimits;
import com.monindo.protocol.ethip.server.WritePolicy;
import com.monindo.protocol.ethip.server.logix.TagStore;
import com.monindo.protocol.ethip.support.AnomalyReports;
import com.monindo.protocol.ethip.support.Diagnostics;
import com.monindo.protocol.ethip.support.MessageRedaction;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** The configuration of one server and the way back to the application. */
public final class ServerContext {

    private static final int MAX_ORIGINATORS = 256;

    private static final int PENDING_LIMIT = 256;

    /**
     * What the server was built with.
     *
     * @param device        what the server says it is
     * @param policy        which state changes are allowed
     * @param limits        the bounds
     * @param assemblies    the Assembly instances by number
     * @param tags          the tag store of the tag server, if any
     * @param actions       the code of the application that a request can run
     * @param io            the class 1 settings
     * @param compatibility what the server accepts from peers that do not follow the protocol
     */
    public record Config(Device device, WritePolicy policy, ServerLimits limits,
            Map<Integer, AssemblyObject> assemblies, Optional<TagStore> tags, Actions actions, IoConfig io,
            Compatibility compatibility) {

        /** Copies the collections. */
        public Config {
            assemblies = Map.copyOf(assemblies);
        }
    }

    /**
     * What the server says it is.
     *
     * @param identity         the identity of the Identity object
     * @param programName      the program name of the tag server
     * @param networkInterface the values of the Ethernet Link object
     * @param slot             the backplane slot
     */
    public record Device(DeviceIdentity identity, String programName, NetworkInterface networkInterface, int slot) {
    }

    /**
     * The code of the application that a request can run.
     *
     * @param onReset             runs for an allowed Reset
     * @param onTagWrite          runs after a tag write
     * @param onAssemblyWrite     runs after an assembly write
     * @param writeHandler        decides each write, if any
     * @param writeHandlerTimeout longest wait for that decision
     */
    public record Actions(Runnable onReset, Consumer<String> onTagWrite, Consumer<Integer> onAssemblyWrite,
            Optional<WriteHandler> writeHandler, Duration writeHandlerTimeout) {
    }

    /**
     * What the server accepts from peers that do not follow the protocol.
     *
     * @param ignoreDataAfterTagWrite whether extra octets after a tag write are ignored
     * @param keyCheck                how an electronic key is compared
     */
    public record Compatibility(boolean ignoreDataAfterTagWrite, KeyCheck keyCheck) {
    }

    /**
     * What the application configured for I/O connections.
     *
     * @param multicast first multicast group and port, or {@code null} to refuse multicast
     * @param localPort port of the socket, 2222 outside tests
     * @param peerPort  port of the originator, 2222 outside tests
     * @param points   the declared connection point pairs; copied
     * @param listener the listener of the I/O connections
     */
    public record IoConfig(List<IoPoint> points, InetSocketAddress multicast, IoListener listener, int localPort,
            int peerPort) {

        /** Copies the points. */
        public IoConfig {
            points = List.copyOf(points);
        }
    }

    /**
     * One declared connection point pair.
     *
     * @param config      configuration assembly, or {@code null}
     * @param outputPoint output assembly instance or heartbeat point
     * @param output      output assembly of an exclusive owner, or {@code null}
     * @param input       input assembly
     * @param type        the type of connection
     */
    public record IoPoint(IoListener.Type type, AssemblyObject config, int outputPoint, AssemblyObject output,
            AssemblyObject input) {
    }

    private final Config config;
    private final Diagnostics diagnostics;
    private final Executor callbacks;
    private final AtomicInteger pending = new AtomicInteger();
    /** The originator vendor of the last connection that each peer opened, for the anomaly reports. */
    private final Map<InetAddress, Integer> originators = new ConcurrentHashMap<>();
    private volatile AnomalyReports anomalies;

    /**
     * A context.
     *
     * @param config      what the application configured
     * @param diagnostics the diagnostics of the server
     * @param callbacks   the executor that runs the application callbacks
     */
    public ServerContext(Config config, Diagnostics diagnostics, Executor callbacks) {
        this.config = config;
        this.diagnostics = diagnostics;
        this.callbacks = callbacks;
    }

    /** {@return what the application configured} */
    public Config config() {
        return config;
    }

    /** {@return the diagnostics of the server} */
    public Diagnostics diagnostics() {
        return diagnostics;
    }

    /**
     * Turns the anomaly reports on. Call before the server opens its sockets.
     *
     * @param reports the anomaly reports
     */
    public void anomalies(AnomalyReports reports) {
        reports.identities(peer -> {
            Integer vendor = originators.get(peer.getAddress());
            return vendor == null ? null : AnomalyReports.PeerIdentity.vendor(vendor);
        });
        anomalies = reports;
    }

    /**
     * Handles one received message. With anomaly reports on, a malformed message that the handling finds gives a
     * report. A message that matches no connection is not an anomaly of the peer here.
     */
    void receive(InetSocketAddress from, Supplier<byte[]> octets, MessageRedaction.Layer layer, String transport,
            Runnable handling) {
        AnomalyReports reports = anomalies;
        if (reports == null) {
            handling.run();
        } else {
            reports.receive(from, octets, layer, transport, false, handling);
        }
    }

    /** Keeps the originator vendor of a connection that a peer opened, when the anomaly reports are on. */
    void opened(InetAddress peer, int vendorId) {
        if (anomalies != null && (originators.size() < MAX_ORIGINATORS || originators.containsKey(peer))) {
            originators.put(peer, vendorId);
        }
    }

    /**
     * Runs an application listener, never on the I/O thread's time. Notifications beyond the bound are lost.
     *
     * @return whether the notification will run
     * @param listener the call to the application
     */
    public boolean callApplication(Runnable listener) {
        if (pending.incrementAndGet() > PENDING_LIMIT) {
            pending.decrementAndGet();
            diagnostics.count(DiagnosticEvent.Type.SECURITY_OVERLOAD);
            return false;
        }
        return execute(listener);
    }

    /** As {@link #callApplication}, without the bound. Only for notifications whose number is bounded otherwise. */
    boolean callAlways(Runnable listener) {
        pending.incrementAndGet();
        return execute(listener);
    }

    /** Runs code of the application here. Its exceptions are reported and go no further. */
    void guard(Runnable listener) {
        try {
            listener.run();
        } catch (RuntimeException e) {
            diagnostics.emit(DiagnosticEvent.Type.HANDLER_ERROR, "", "listener failed: " + e);
        }
    }

    private boolean execute(Runnable listener) {
        try {
            callbacks.execute(() -> {
                try {
                    guard(listener);
                } finally {
                    pending.decrementAndGet();
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            pending.decrementAndGet();
            return false;
        }
    }
}
