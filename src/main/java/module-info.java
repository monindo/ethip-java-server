/** EtherNet/IP server (target): explicit messaging and the Logix tag services. */
module com.monindo.protocol.ethip.server {
    requires transitive com.monindo.protocol.ethip.common;

    exports com.monindo.protocol.ethip.server;
    exports com.monindo.protocol.ethip.server.logix;
}
