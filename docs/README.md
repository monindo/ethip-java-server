# Documentation of ethip-server

This library is the server (target) of a Java library for EtherNet/IP and CIP.

## Where to start

- **New to EtherNet/IP:** do [First server](tutorials/first-server.md). Then read
  [EtherNet/IP and CIP](explanation/ethernet-ip-and-cip.md).
- **You know EtherNet/IP:** read the [README](../README.md), then go to a how-to guide.
- **You want to know how the library works inside:** read [Architecture](explanation/architecture.md). To build it
  or report a bug, read [CONTRIBUTING.md](../CONTRIBUTING.md).

## Learn

| Page | Type | Content |
|---|---|---|
| [tutorials/first-server.md](tutorials/first-server.md) | Tutorial | A simulated device with tags, assemblies and one allowed write |
| [tutorials/first-io-adapter.md](tutorials/first-io-adapter.md) | Tutorial | Exchange cyclic data with a scanner |

## Do a task

| Page | Type | Content |
|---|---|---|
| [how-to/serve-tags.md](how-to/serve-tags.md) | How-to guide | Serve tags and allow writes |
| [how-to/serve-assemblies.md](how-to/serve-assemblies.md) | How-to guide | Serve blocks of bytes |
| [how-to/serve-io.md](how-to/serve-io.md) | How-to guide | Accept cyclic I/O connections |
| [how-to/decide-writes.md](how-to/decide-writes.md) | How-to guide | Accept or refuse each write |
| [how-to/handle-resets.md](how-to/handle-resets.md) | How-to guide | Allow and act on a reset |
| [how-to/restrict-access.md](how-to/restrict-access.md) | How-to guide | Interfaces, peers, rights and bounds |
| [how-to/observe-the-server.md](how-to/observe-the-server.md) | How-to guide | Diagnostics and counters |
| [how-to/troubleshoot.md](how-to/troubleshoot.md) | How-to guide | Symptom, cause and fix |
| [how-to/report-a-protocol-anomaly.md](how-to/report-a-protocol-anomaly.md) | How-to guide | Log a message that breaks the protocol and report it |

## Look up

| Page | Type | Content |
|---|---|---|
| [reference/compatibility.md](reference/compatibility.md) | Reference | Tested third-party clients and scanners |
| [reference/api-overview.md](reference/api-overview.md) | Reference | The exported types |
| [reference/configuration.md](reference/configuration.md) | Reference | Builder settings, limits and defaults |
| [reference/supported-services.md](reference/supported-services.md) | Reference | Objects and services that the server answers |
| [reference/objects.md](reference/objects.md) | Reference | Attributes of each object |
| [reference/status-codes.md](reference/status-codes.md) | Reference | Status codes and when they happen |
| [reference/glossary.md](reference/glossary.md) | Reference | Terms |

## Understand

| Page | Type | Content |
|---|---|---|
| [explanation/ethernet-ip-and-cip.md](explanation/ethernet-ip-and-cip.md) | Explanation | The protocol as the server sees it |
| [explanation/logix-tag-server.md](explanation/logix-tag-server.md) | Explanation | How tags look to clients |
| [explanation/identity-and-electronic-keys.md](explanation/identity-and-electronic-keys.md) | Explanation | Who a device is and how controllers check it |
| [explanation/io.md](explanation/io.md) | Explanation | Run/idle, timeouts and safe state of I/O connections |
| [explanation/security.md](explanation/security.md) | Explanation | Defaults, bounds and what the server cannot protect |
| [explanation/architecture.md](explanation/architecture.md) | Explanation | Code tour for contributors |

## Security

EtherNet/IP has no authentication and no encryption. Put your devices in a protected network zone. Do not expose
ports 44818 or 2222 to an office network or to the Internet.
