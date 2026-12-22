package com.monindo.protocol.ethip.server;

import java.util.concurrent.CompletionStage;

/**
 * Decides each write of an explicit message before the server stores it and answers. Use it to accept writes from
 * some addresses only, to refuse a value, or to send the value to the equipment before the client gets its answer.
 *
 * <p>The server calls the handler only for a write that is valid and that the {@link WritePolicy} allows: a tag
 * write, a read-modify-write of a tag, or a Set_Attribute_Single of the data of an assembly. Data that an I/O
 * connection writes does not go to the handler.
 *
 * <p>The server answers when the stage completes. {@code true} stores the value. {@code false}, a failed stage, an
 * exception or no result within {@link EthipServer.Builder#writeHandlerTimeout} refuses the write with the CIP
 * status privilege violation (0x0F). While a write waits, the server handles no other message of the same TCP
 * connection. It serves the other connections.
 *
 * <p>The handler runs on the callback executor, so return the stage at once: do slow work on another thread. With the
 * default executor, a handler that blocks delays every listener of the server.
 *
 * {@snippet class=JavadocSnippetsTest region=write-handler}
 */
@FunctionalInterface
public interface WriteHandler {

    /**
     * Decides one write.
     *
     * @param request the write
     * @return a stage that completes with {@code true} to accept the write
     */
    CompletionStage<Boolean> accept(WriteRequest request);
}
