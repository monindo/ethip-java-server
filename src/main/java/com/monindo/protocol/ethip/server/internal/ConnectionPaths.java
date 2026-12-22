package com.monindo.protocol.ethip.server.internal;

import com.monindo.protocol.ethip.CipData;
import com.monindo.protocol.ethip.CipPath;
import com.monindo.protocol.ethip.MalformedMessageException;
import com.monindo.protocol.ethip.codec.ConnectionManager;
import com.monindo.protocol.ethip.codec.EPath;
import java.util.ArrayList;
import java.util.List;

/** The start that the connection paths of all transport classes share. */
final class ConnectionPaths {

    private ConnectionPaths() {
    }

    /**
     * Reads a connection path, checks its optional backplane hop and electronic key, and removes them.
     *
     * @return the application path, which the caller can change
     * @throws Refusal when the path does not decode, names another slot or has a key that does not match
     */
    static List<CipPath.Segment> application(ServerContext context, Caller caller, CipData octets) {
        List<CipPath.Segment> segments;
        try {
            segments = new ArrayList<>(EPath.decode(octets.bytes()).segments());
        } catch (MalformedMessageException e) {
            throw ElectronicKeys.unreadable(context, caller, octets, ConnectionManager.INVALID_PATH);
        }
        if (!segments.isEmpty() && segments.get(0) instanceof CipPath.Port port) {
            if (port.port() != 1 || port.link().length() != 1
                    || port.link().unsigned(0, 1) != context.config().device().slot()) {
                throw Refusal.connectionFailure(ConnectionManager.INVALID_PATH);
            }
            segments.remove(0);
        }
        ElectronicKeys.take(context, caller, segments);
        return segments;
    }
}
