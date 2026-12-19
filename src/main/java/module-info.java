/**
 * An EtherNet/IP server: the target side of EtherNet/IP. It answers discovery and explicit messages, accepts class 3
 * and class 1 (I/O) connections, and can serve Logix tags.
 *
 * <h2>Start here</h2>
 * {@link com.monindo.protocol.ethip.server.EthipServer} is the entry point. Give it an address, an identity, and the
 * data that clients can reach: {@link com.monindo.protocol.ethip.server.AssemblyObject assemblies},
 * {@link com.monindo.protocol.ethip.server.logix.TagStore tags}, or both. This server offers two tags, and clients
 * may write one of them:
 * {@snippet id=quick-start :
 * TagStore tags = new TagStore();
 * tags.define("Counter", CipType.DINT);
 * tags.define("Setpoint", CipType.DINT);
 *
 * WritePolicy policy = WritePolicy.builder()
 *         .allowTag("Setpoint")                            // clients may write Setpoint only
 *         .build();
 *
 * EthipServer server = EthipServer.builder()
 *         // @replace substring="(bind)" replacement='(new InetSocketAddress("192.0.2.20", 44818))' :
 *         .bindAddress(bind)
 *         .identity(new DeviceIdentity(vendorId, 12, 1, 1, 0, 0, serialNumber, "My device", 3))
 *         .tags(tags)
 *         .policy(policy)
 *         .anomalyReports(true)
 *         .build();
 * server.start();                                          // clients can connect until server.close()
 * tags.set("Counter", TagValue.of(CipType.DINT, 42));      // the application changes values at any time
 * }
 * The description of {@link com.monindo.protocol.ethip.server.EthipServer} gives the life cycle, the configuration
 * and the rules for threads. The description of each package shows how to use it.
 *
 * <table class="striped">
 * <caption>Packages</caption>
 * <thead>
 * <tr><th scope="col">Package</th><th scope="col">Use it to</th></tr>
 * </thead>
 * <tbody>
 * <tr><th scope="row">{@link com.monindo.protocol.ethip.server}</th>
 *     <td>configure and run the server, set what clients may change, serve assemblies and I/O connections</td></tr>
 * <tr><th scope="row">{@link com.monindo.protocol.ethip.server.logix}</th>
 *     <td>offer tags to Logix tag clients</td></tr>
 * <tr><th scope="row">{@link com.monindo.protocol.ethip}</th>
 *     <td>the shared types: identity, paths, values, status and exceptions (module
 *     {@code com.monindo.protocol.ethip.common}, which this module requires transitively)</td></tr>
 * <tr><th scope="row">{@link com.monindo.protocol.ethip.diagnostics}</th>
 *     <td>observe the server: diagnostic events and counters</td></tr>
 * </tbody>
 * </table>
 *
 * <h2>What the server does and does not do</h2>
 * <ul>
 * <li>It serves the Identity, Message Router, Assembly, Connection Manager, TCP/IP Interface and Ethernet Link
 *     objects, and the tag objects when it has a tag store.</li>
 * <li>It refuses every change until the application allows it: see
 *     {@link com.monindo.protocol.ethip.server.WritePolicy}.</li>
 * <li>Every resource that a client can use has a bound: see {@link com.monindo.protocol.ethip.server.ServerLimits}.
 *     </li>
 * <li>It does not forward requests to other devices: a routed request must name the slot of the server. It does
 *     not run a program: the application changes the values.</li>
 * </ul>
 *
 * <p>EtherNet/IP does not authenticate clients. Use the server on a network that only trusted hosts can reach, and
 * allow only the changes that the application needs.
 *
 * <p>The guides (tutorials, how-to guides and the full reference) are on
 * <a href="https://github.com/monindo/ethip-java-server/blob/main/docs/README.md">the project page</a>.
 */
module com.monindo.protocol.ethip.server {
    requires transitive com.monindo.protocol.ethip.common;

    exports com.monindo.protocol.ethip.server;
    exports com.monindo.protocol.ethip.server.logix;
}
