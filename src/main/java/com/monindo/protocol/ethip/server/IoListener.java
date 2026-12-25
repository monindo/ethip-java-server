package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.CipData;

/**
 * Tells the application about the I/O connections of a server. Give it to
 * {@link EthipServer.Builder#ioListener(IoListener)}. Each method has an empty default: implement the ones you need.
 * {@snippet class=JavadocSnippetsTest region=io}
 *
 * <p>The calls run on the callback executor, never on the I/O thread. A slow listener gets the latest run state and
 * output data, not every change: do not use the calls to count datagrams. An exception that the listener throws
 * does not stop the connection.
 *
 * <p>The calls for one connection come one at a time and in order, also on an executor with many threads.
 * {@link #ended(Connection, String)} is the last one. The calls for two connections can overlap on such an executor.
 * When too many calls wait for the executor, a call about a connection comes later, with the state at that time. A
 * connection that ends before its {@link #opened(Connection)} call could wait gives no call.
 */
public interface IoListener {

    /** What an originator may do on a connection. */
    enum Type {
        /** It drives the output assembly and reads the input assembly. One at a time for an output assembly. */
        EXCLUSIVE_OWNER,
        /** It reads the input assembly and sends a heartbeat. */
        INPUT_ONLY,
        /** It listens to the multicast data that another connection already causes. */
        LISTEN_ONLY
    }

    /**
     * One I/O connection, as the listener sees it. Use it to tell two connections apart.
     *
     * @param peer        address of the originator, as text
     * @param type        what it may do
     * @param outputPoint the output assembly instance, or the heartbeat point
     * @param inputPoint  the input assembly instance
     * @param multicast   whether the input data goes to a multicast group
     */
    record Connection(String peer, Type type, int outputPoint, int inputPoint, boolean multicast) {
    }

    /**
     * A connection opened. No output data has arrived yet.
     *
     * @param connection the connection
     */
    default void opened(Connection connection) {
    }

    /**
     * The originator changed between run and idle. A connection starts idle. In idle, the output assembly keeps its
     * data: the application decides what its outputs do.
     *
     * @param connection the connection
     * @param run        {@code true} for run
     */
    default void runChanged(Connection connection, boolean run) {
    }

    /**
     * The originator changed the data of the output assembly.
     *
     * @param connection the connection
     * @param data       the data of the output assembly
     */
    default void outputChanged(Connection connection, CipData data) {
    }

    /**
     * A connection ended: closed by the originator, timed out, or ended by {@link EthipServer#close()}. The output
     * assembly keeps its last data: the application puts its outputs in their safe state here.
     *
     * @param connection the connection
     * @param reason     why it ended, as text for a log, for example {@code timed out}
     */
    default void ended(Connection connection, String reason) {
    }
}
