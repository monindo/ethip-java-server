package com.monindo.protocol.ethip.server;

/**
 * How the server compares the electronic key of a connection request with its identity. An originator sends a key to
 * say which device it expects. A field of the key that is 0 accepts every value. A request without a key is not
 * checked.
 */
public enum KeyCheck {

    /**
     * Vendor id, device type and product code must be those of the identity. Without the compatibility bit, the major
     * and the minor revision must be equal too. With the bit, the major revision must be equal, and the minor revision
     * of the key must not be later than the one of the identity. This is the default.
     */
    STRICT,

    /** Vendor id, device type and product code must be those of the identity. The revision is not compared. */
    ANY_REVISION,

    /** No key is refused. The originator can then exchange data with a device that it did not expect. */
    IGNORE
}
