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
import com.monindo.protocol.ethip.support.Diagnostics;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** The configuration of one server and the way back to the application. */
public final class ServerContext {

    private static final int PENDING_LIMIT = 256;

    /** What the application configured. */
    public record Config(DeviceIdentity identity, WritePolicy policy, ServerLimits limits,
            Map<Integer, AssemblyObject> assemblies, Optional<TagStore> tags,
            String programName, boolean ignoreDataAfterTagWrite, NetworkInterface networkInterface, int slot,
            Runnable onReset, Consumer<String> onTagWrite, Consumer<Integer> onAssemblyWrite, IoConfig io,
            KeyCheck keyCheck) {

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
     */
    public record IoConfig(List<IoPoint> points, InetSocketAddress multicast, IoListener listener, int localPort,
            int peerPort) {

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
     */
    public record IoPoint(IoListener.Type type, AssemblyObject config, int outputPoint, AssemblyObject output,
            AssemblyObject input) {
    }

    private final Config config;
    private final Diagnostics diagnostics;
    private final Executor callbacks;
    private final AtomicInteger pending = new AtomicInteger();

    public ServerContext(Config config, Diagnostics diagnostics, Executor callbacks) {
        this.config = config;
        this.diagnostics = diagnostics;
        this.callbacks = callbacks;
    }

    public Config config() {
        return config;
    }

    public Diagnostics diagnostics() {
        return diagnostics;
    }

    /**
     * Runs an application listener, never on the I/O thread's time. Notifications beyond the bound are lost.
     *
     * @return whether the notification will run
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
