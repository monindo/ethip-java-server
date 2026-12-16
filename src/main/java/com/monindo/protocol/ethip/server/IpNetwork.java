package com.monindo.protocol.ethip.server;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Objects;

/** An address block of the peer allow-list. */
public final class IpNetwork {

    private final byte[] address;
    private final int prefix;

    /**
     * Creates a block.
     *
     * @param address first address of the block
     * @param prefix  number of leading bits that must match
     */
    public IpNetwork(InetAddress address, int prefix) {
        this.address = Objects.requireNonNull(address, "address").getAddress();
        if (prefix < 0 || prefix > this.address.length * 8) {
            throw new IllegalArgumentException("prefix out of range: " + prefix);
        }
        this.prefix = prefix;
    }

    /**
     * Returns whether an address is in this block.
     *
     * @param peer address to test
     * @return {@code true} when the leading bits match
     */
    public boolean contains(InetAddress peer) {
        byte[] p = peer.getAddress();
        if (address.length != p.length) {
            return false;
        }
        for (int bit = 0; bit < prefix; bit++) {
            if (((address[bit / 8] ^ p[bit / 8]) & (0x80 >>> (bit % 8))) != 0) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof IpNetwork n && prefix == n.prefix && Arrays.equals(address, n.address);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(address) + prefix;
    }
}
