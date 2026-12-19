# Troubleshoot the server

How-to guide. Find why a client cannot do something. Turn on [diagnostics](observe-the-server.md) first.

## Start and connect

| Symptom | Likely cause | What to do |
|---|---|---|
| `UncheckedIOException: cannot bind` | the port is in use, or the address is not on this host | stop the other program; check the address |
| the client gets no connection | a firewall, or `allowPeers` | look for `SECURITY_REFUSED` |
| encapsulation status `0x0002` | too many sessions | raise `sessions` or `sessionsPerPeer` |
| no discovery answer | a broadcast does not reach the bound address | bind the address of the right interface |

## Read and write

| Symptom | Likely cause | What to do |
|---|---|---|
| status `0x0F` on a write | the policy does not allow it | call `allowTag` or `allowAssembly` |
| status `0x05` | the tag or object does not exist | check the name; check that `tags` or `assembly` is set |
| status `0xFF` with `0x2107` | the client sends another type | use the type of the tag |
| status `0x15` on a tag write | the client sends extra bytes | see [extra octets](../reference/configuration.md#write-tag-requests-with-extra-octets) |
| status `0x13` | the request is too short | check the client |
| status `0x01` with `0x0312` | the route names another slot | set `slot` |

## I/O connections

| Symptom | Likely cause | What to do |
|---|---|---|
| `0x0117` | the connection points are not declared | declare them with `exclusiveOwner`, `inputOnly` or `listenOnly` |
| `0x0127`, `0x0128` | the sizes differ | give the assemblies the sizes of the originator |
| `0x0106` | another originator owns the output | stop it |
| `0x0108` | multicast without `multicast` | call `multicast`, or ask for unicast |
| `0x0111` | the interval is below `minimumRpi` | use a slower interval |
| `0x0119` | listen-only before any multicast producer | open an input-only or owner connection first |
| `0x0114` to `0x0116` | the electronic key differs | see [electronic keys](../reference/configuration.md#electronic-keys) |
| the connection times out | datagrams are lost | check UDP 2222 in both directions; use a slower interval |

## A client that does not follow the protocol

Turn on `anomalyReports(true)`. Each `SECURITY_MALFORMED` event then names a report line that you can send to the
maintainers. See [report a protocol anomaly](report-a-protocol-anomaly.md).
