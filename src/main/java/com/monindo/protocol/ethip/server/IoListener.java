package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.CipData;

/**
 * Tells the application about the I/O connections of a server. The calls run on the callback executor, never on the
 * I/O thread. A slow listener gets the latest run state and output data, not every change.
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
     * One I/O connection.
     *
     * @param peer        address of the originator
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
     * A connection ended: closed, timed out or server closed. The output assembly keeps its last data: the
     * application puts its outputs in their safe state here.
     *
     * @param connection the connection
     * @param reason     why it ended
     */
    default void ended(Connection connection, String reason) {
    }
}
