/**
 * The EtherNet/IP server: configuration, write policy, assemblies and I/O connections.
 *
 * <h2>The server and its data</h2>
 * {@link EthipServer} answers the clients. The application gives it the data and keeps a reference to it:
 * <ul>
 * <li>an {@link AssemblyObject} is a block of octets, for example the inputs and outputs of an I/O device;</li>
 * <li>a {@link com.monindo.protocol.ethip.server.logix.TagStore} holds named tags for Logix tag clients.</li>
 * </ul>
 * The application changes the values at any time, from any thread. Clients see the new values at their next
 * request or in the next I/O datagram.
 * {@snippet class=JavadocSnippetsTest region=quick-start}
 *
 * <h2>Changes that clients ask for</h2>
 * The default {@link WritePolicy} refuses every change: a write, a Reset, an I/O connection that writes an
 * assembly. The client gets status 0x0F (privilege violation), and the server emits a
 * {@link com.monindo.protocol.ethip.diagnostics.DiagnosticEvent.Type#SECURITY_REFUSED SECURITY_REFUSED} event that
 * names the setting that allows it. Allow each change by name:
 * {@snippet class=JavadocSnippetsTest region=policy}
 *
 * <h2>I/O connections</h2>
 * Declare the connection points on the builder: {@link EthipServer.Builder#exclusiveOwner exclusiveOwner},
 * {@link EthipServer.Builder#inputOnly inputOnly} and {@link EthipServer.Builder#listenOnly listenOnly}. An
 * {@link IoListener} tells the application when an originator changes the outputs and when a connection ends.
 * {@snippet class=JavadocSnippetsTest region=io}
 *
 * <h2>Threads</h2>
 * The server is safe for use by many threads. It answers clients on its own network thread. It calls the
 * listeners of the application on the callback executor, one thread of the server unless
 * {@link EthipServer.Builder#callbackExecutor(java.util.concurrent.Executor)} gives another one. A listener that
 * throws an exception does not stop the server: the server emits a
 * {@link com.monindo.protocol.ethip.diagnostics.DiagnosticEvent.Type#HANDLER_ERROR HANDLER_ERROR} event.
 *
 * <h2>Bounds and access</h2>
 * {@link ServerLimits} bounds the sessions, connections and requests of the clients. {@link IpNetwork} blocks
 * restrict the hosts that the server serves, and {@link KeyCheck} sets how it checks the electronic key of a
 * connection request.
 */
package com.monindo.protocol.ethip.server;
