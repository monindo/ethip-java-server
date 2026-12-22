package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.CipData;
import java.net.InetSocketAddress;
import java.util.Objects;

/** A write that a {@link WriteHandler} decides. Instances are immutable. */
public sealed interface WriteRequest {

    /**
     * Returns the address and port of the client that writes. EtherNet/IP does not authenticate it.
     *
     * @return the address
     */
    InetSocketAddress peer();

    /**
     * Returns the octets as the write would store them, little-endian, at the offset of the write.
     *
     * @return the octets
     */
    CipData data();

    /**
     * A write of a tag.
     *
     * @param peer the address and port of the client
     * @param name the tag, with its program for a program tag, for example {@code Program:Main.Count}
     * @param offset the first octet of the tag that the write changes: not 0 for an element, a member or a fragment
     * @param data the octets from that offset after the write; for a bit or a read-modify-write, the result
     */
    record Tag(InetSocketAddress peer, String name, int offset, CipData data) implements WriteRequest {
        /** Checks the values. */
        public Tag {
            Objects.requireNonNull(peer, "peer");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(data, "data");
        }
    }

    /**
     * A write of the data of an assembly.
     *
     * @param peer the address and port of the client
     * @param instance the instance of the assembly object
     * @param data all the octets of the assembly after the write
     */
    record Assembly(InetSocketAddress peer, int instance, CipData data) implements WriteRequest {
        /** Checks the values. */
        public Assembly {
            Objects.requireNonNull(peer, "peer");
            Objects.requireNonNull(data, "data");
        }
    }
}
