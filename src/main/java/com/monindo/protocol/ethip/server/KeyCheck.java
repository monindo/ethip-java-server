package com.monindo.protocol.ethip.server;

/**
 * How the server compares the electronic key of a connection request with its identity. An originator sends a key to
 * say which device it expects. A field of the key that is 0 accepts every value. A request without a key is not
 * checked. Set it with {@link EthipServer.Builder#keyCheck(KeyCheck)}.
 *
 * <p>The server refuses a key that does not match with a connection failure, and emits a
 * {@link com.monindo.protocol.ethip.diagnostics.DiagnosticEvent.Type#SECURITY_REFUSED SECURITY_REFUSED} event. The
 * event gives the key, the identity and the setting that accepts the key.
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
