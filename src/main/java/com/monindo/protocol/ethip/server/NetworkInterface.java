package com.monindo.protocol.ethip.server;

import com.monindo.protocol.ethip.CipData;
import java.util.Objects;

/**
 * What the Ethernet Link object reports. The library does not read the host: the application gives the values.
 *
 * @param speedMbps  link speed in Mbit/s
 * @param flags      interface flags; bit 0 link active, bit 1 full duplex
 * @param macAddress 6 octets
 */
public record NetworkInterface(long speedMbps, long flags, CipData macAddress) {

    /** Checks the fields. */
    public NetworkInterface {
        Objects.requireNonNull(macAddress, "macAddress");
        if (speedMbps < 0 || speedMbps > 0xFFFF_FFFFL || flags < 0 || flags > 0xFFFF_FFFFL
                || macAddress.length() != 6) {
            throw new IllegalArgumentException("invalid interface values");
        }
    }

    /**
     * An active full-duplex link of 100 Mbit/s with an all-zero address.
     *
     * @return the default values
     */
    public static NetworkInterface unspecified() {
        return new NetworkInterface(100, 3, CipData.of(new byte[6]));
    }
}
