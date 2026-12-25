# Documentation of ethip-java-server

Start with [First server: a simulated device](tutorials/first-server.md). Then use the how-to guides for a task, the
reference for exact names and defaults, and the explanation to understand the design.

New to EtherNet/IP: after the tutorial, read [EtherNet/IP and CIP](explanation/ethernet-ip-and-cip.md). To build the
library or report a bug, read [CONTRIBUTING.md](../CONTRIBUTING.md).

## Tutorials

| Page | Content |
|---|---|
| [First server: a simulated device](tutorials/first-server.md) | A simulated device with tags, assemblies and one allowed write |
| [First I/O adapter](tutorials/first-io-adapter.md) | Exchange cyclic data with a scanner |

## How-to guides

| Page | Content |
|---|---|
| [Serve tags](how-to/serve-tags.md) | Serve tags and allow writes |
| [Serve assemblies](how-to/serve-assemblies.md) | Serve blocks of bytes |
| [Serve I/O connections](how-to/serve-io.md) | Accept cyclic I/O connections |
| [Decide each write](how-to/decide-writes.md) | Accept or refuse each write |
| [Handle resets](how-to/handle-resets.md) | Allow and act on a reset |
| [Restrict access](how-to/restrict-access.md) | Interfaces, peers, rights and bounds |
| [Observe the server](how-to/observe-the-server.md) | Diagnostics and counters |
| [Troubleshoot the server](how-to/troubleshoot.md) | Symptom, cause and fix |
| [Report a protocol anomaly](how-to/report-a-protocol-anomaly.md) | Log a message that breaks the protocol and report it |

## Reference

| Page | Content |
|---|---|
| [Compatibility](reference/compatibility.md) | Tested third-party clients and scanners |
| [API overview](reference/api-overview.md) | The exported types |
| [Configuration of ethip-server](reference/configuration.md) | Builder settings, limits and defaults |
| [Services of ethip-server](reference/supported-services.md) | Objects and services that the server answers |
| [Objects and attributes](reference/objects.md) | Attributes of each object |
| [Status codes](reference/status-codes.md) | Status codes and when they happen |
| [Glossary](reference/glossary.md) | Terms |

## Explanation

| Page | Content |
|---|---|
| [EtherNet/IP and CIP, from the target side](explanation/ethernet-ip-and-cip.md) | The protocol as the server sees it |
| [The tag server](explanation/logix-tag-server.md) | How tags look to clients |
| [Identity and electronic keys](explanation/identity-and-electronic-keys.md) | Who a device is and how controllers check it |
| [I/O connections of ethip-server](explanation/io.md) | Run/idle, timeouts and safe state of I/O connections |
| [Security of ethip-server](explanation/security.md) | Defaults, bounds and what the server cannot protect |
| [Architecture of the server](explanation/architecture.md) | Code tour for contributors |

## Security

EtherNet/IP has no authentication and no encryption. Put your devices in a protected network zone. Do not expose
ports 44818 or 2222 to an office network or to the Internet.

## Maintenance

Each page describes the current code. Update a page when the public API, a default or a behaviour that it describes
changes. `DocsConsistencyTest` checks that every page is in this index and that its links resolve.
