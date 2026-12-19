# Restrict access

How-to guide. Reduce who can reach the server and what they can do.

## Listen on one interface

Bind the address of the interface that faces your devices, not `0.0.0.0`.

```java
InetSocketAddress bind = new InetSocketAddress("192.0.2.20", 44818);
```

## Allow only some peers

```java
EthipServer.Builder builder = EthipServer.builder()
        .anomalyReports(true)
        .bindAddress(bind)
        .identity(identity)
        .allowPeers(new IpNetwork(InetAddress.getByName("192.0.2.10"), 32))
        .allowPeers(new IpNetwork(InetAddress.getByName("192.0.2.64"), 26));
```

Each call adds one block. A connection or a datagram from another address is dropped. An address can be forged on
the local network: filter at the network too.

## Allow only the writes that you need

```java
WritePolicy policy = WritePolicy.builder()
        .allowTag("Setpoint")
        .allowAssembly(150)
        .build();
```

`allowAllTags` allows every tag, including the ones that you add later. Prefer names.

## Tighten the bounds

```java
ServerLimits d = ServerLimits.defaults();
ServerLimits tight = new ServerLimits(8, 2, 4, d.requestsInFlightPerSession(), d.requestsInFlight(),
        d.encapsulationDataOctets(), d.udpIdentityRepliesPerSecond(), d.udpIdentityRepliesPerPeer(),
        Duration.ofSeconds(60), d.partialMessageTimeout(), 2, d.minimumRpi(), d.ioDataOctets());
```

This allows 8 sessions, 2 for each peer, 4 class 3 connections and 2 I/O connections. See
[limits](../reference/configuration.md#limits).

## Block the rest outside the server

Filter TCP 44818, UDP 44818 and UDP 2222 at the zone boundary.
