package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.DeviceIdentity;
import com.monindo.protocol.ethip.diagnostics.DiagnosticEvent;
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
     * What the application configured.
     *
     * @param identity                the identity of the device
     * @param policy                  what clients may change
     * @param limits                  the bounds of the server
     * @param assemblies              the assembly objects, by instance; copied
     * @param tags                    the tag store, when the server offers tags
     * @param programName             the program name that the server gives to Logix tag clients
     * @param ignoreDataAfterTagWrite true to accept a Write Tag request with octets after its declared values
     * @param networkInterface        the values of the TCP/IP Interface and Ethernet Link objects
     * @param slot                    the backplane slot that routed requests name
     * @param onReset                 runs when a client resets the Identity object
     * @param onTagWrite              receives the name of each tag that a client writes
     * @param onAssemblyWrite         receives the instance of each assembly that a client writes
     * @param io                      the I/O connection points
     * @param keyCheck                how the server checks an electronic key
     */
    public record Config(DeviceIdentity identity, WritePolicy policy, ServerLimits limits,
            Map<Integer, AssemblyObject> assemblies, Optional<TagStore> tags,
            String programName, boolean ignoreDataAfterTagWrite, NetworkInterface networkInterface, int slot,
            Runnable onReset, Consumer<String> onTagWrite, Consumer<Integer> onAssemblyWrite, IoConfig io,
            KeyCheck keyCheck) {

        /** Copies the assemblies. */
        public Config {
            assemblies = Map.copyOf(assemblies);
        }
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

    private boolean execute(Runnable listener) {
        try {
            callbacks.execute(() -> {
                try {
                    listener.run();
                } catch (RuntimeException e) {
                    diagnostics.emit(DiagnosticEvent.Type.HANDLER_ERROR, "", "listener failed: " + e);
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
