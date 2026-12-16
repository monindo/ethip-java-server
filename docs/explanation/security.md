# Security of ethip-server

Explanation. What the protocol cannot protect, what the server does about it, and what you must do.

## The protocol trusts the network

EtherNet/IP has no password, no signature and no encryption. The server cannot know who a peer is. A host that can
connect can read every tag and every attribute that the server serves. CIP Security is not implemented.

## Deny by default

CIP lets any peer ask for a reset or a write. So the server refuses all changes until the application allows them by
name. The check sits at each point that changes something:

| Change | Allowed by |
|---|---|
| a tag write, from any tag service | `allowTag`, `allowAllTags` |
| Set_Attribute_Single on an assembly | `allowAssembly` |
| an exclusive owner, or configuration data | `allowAssembly` |
| the Identity Reset service | `allowReset` |

A refusal is a diagnostic event that names the setting.

## Bounds

Every table and queue has a bound. A peer that reaches a bound gets a refusal or loses its own connection. It does
not stop the service of other peers. UDP discovery replies are limited in rate, so that the server is a poor
amplifier for forged source addresses. A message that starts and does not end is cut after a time.

A malformed message gets an error status, or the server closes that connection only. A request that has the reply bit
set gets no reply, so that two devices cannot answer each other forever.

## What it cannot protect

There is no authentication and no integrity protection. The peer allow-list checks an address, and an address can be
forged on the local network.

## I/O connections

See [I/O connections](io.md).

## What you must do

- Bind one interface, the one that faces your devices.
- Set `allowPeers`. See [Restrict access](../how-to/restrict-access.md).
- Allow only the writes that your process needs.
- Put the server in a separate network zone. Do not expose ports 44818 or 2222 to an office network.
- Do not use it for a safety function.
