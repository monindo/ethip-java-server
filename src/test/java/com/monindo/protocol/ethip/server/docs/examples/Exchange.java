package com.monindo.protocol.ethip.server.docs.examples;

import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.TagName;
import com.monindo.protocol.ethip.codec.MessageRouter;
import com.monindo.protocol.ethip.codec.Octets;
import com.monindo.protocol.ethip.server.EthipServer;
import com.monindo.protocol.ethip.server.ExampleSupport;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;

/** What a client does with a server of an example. */
final class Exchange {

    private Exchange() {
    }

    /** A free port on the loopback, where the documentation shows a fixed address. */
    static InetSocketAddress loopback() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
    }

    static MessageRouter.Reply readTag(EthipServer server, String name) throws IOException {
        return ExampleSupport.request(server.address(), 0x4C, new CipPath(new TagName(name).segments()),
                new Octets.Writer().u16(1).toBytes());
    }

    static MessageRouter.Reply writeDint(EthipServer server, String name, int value) throws IOException {
        return ExampleSupport.request(server.address(), 0x4D, new CipPath(new TagName(name).segments()),
                new Octets.Writer().u16(0xC4).u16(1).u32(value).toBytes());
    }
}
