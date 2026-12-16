# EtherNet/IP and CIP, from the target side

Explanation. This page explains what arrives at the server, and what the server does with it.

## Two protocols, one stack

**CIP**, the Common Industrial Protocol, describes a device as a set of objects with services. **EtherNet/IP**
carries CIP over Ethernet, TCP and UDP. The *IP* stands for Industrial Protocol.

```text
+---------------------------------------------+
| your application                            |
+---------------------------------------------+
| CIP: objects, services, paths, connections  |
+---------------------------------------------+
| CPF: items inside a message                 |
+---------------------------------------------+
| encapsulation: 24-byte header, sessions     |
+---------------------+-----------------------+
| TCP port 44818      | UDP ports 44818, 2222 |
+---------------------+-----------------------+
```

The server listens on TCP 44818 for requests, on UDP 44818 for discovery, and on UDP 2222 for I/O data when you
declare an I/O connection. All numbers have the low byte first.

The *originator* asks. The *target*, your server, answers.

## The envelope

Each message starts with a 24-byte header: command (2), length (2), session handle (4), status (4), sender context
(8), options (4).

| Command | Name | The server |
|---|---|---|
| `0x0000` | NOP | does nothing |
| `0x0004` | ListServices | says that it speaks CIP, and if it does I/O |
| `0x0063` | ListIdentity | gives the identity, over TCP or UDP |
| `0x0064` | ListInterfaces | answers an empty list |
| `0x0065` | RegisterSession | opens a session |
| `0x0066` | UnRegisterSession | closes the connection |
| `0x006F` | SendRRData | handles an unconnected request |
| `0x0070` | SendUnitData | handles a request on a class 3 connection |

Another command gets status `0x0001`.

In this library: `ListIdentity` needs no session. UDP replies are limited in rate, so that a forged source address
cannot turn the server into an amplifier.

## Sessions

The originator sends `RegisterSession` with protocol version 1. The server answers with a random **session handle**.
`SendRRData` without that handle gets status `0x0064`. A second registration on one connection gets an error.

The number of sessions is bounded, in total and per peer address. A session without traffic for the idle timeout is
closed, unless it holds an I/O connection: a scanner can be silent on TCP while its data flows over UDP.

In this library: `ServerLimits.sessions`, `sessionsPerPeer` and `idleTimeout`.

## The object model

A request names a **class**, an **instance** and often an **attribute**. The server has these objects:

| Class | Object | What you configure |
|---|---|---|
| `0x01` | Identity | `identity` |
| `0x02` | Message Router | nothing: it splits Multiple Service Packets |
| `0x04` | Assembly | `assembly` |
| `0x06` | Connection Manager | `exclusiveOwner`, `inputOnly`, `listenOnly` |
| `0x64` | Program Name | `programName` |
| `0x6B` | Symbol | `tags` |
| `0x6C` | Template | the structures of `tags` |
| `0xAC` | Change detection | nothing: it follows the tag list |
| `0xF5` | TCP/IP Interface | read only |
| `0xF6` | Ethernet Link | `networkInterface` |

See [objects](../reference/objects.md).

## Paths

The path of a request is a list of segments. A logical segment names a class (`20`), an instance (`24`) or an
attribute (`30`). A symbol segment (`91`) names a tag. A path that starts with a symbol goes to the tag server.

## The route of a request

A request can say *go through this chassis to the processor in slot 0*. The originator wraps it in
`Unconnected_Send`. The server has one virtual slot, set by `slot` (0 by default). It accepts an empty route or the
backplane route to that slot. Another route gets status `0x01` with `0x0312`.

## One exchange, byte by byte

A client reads the vendor id of a server whose vendor id is `0xFFFF`. After the registration, it sends (hexadecimal):

```text
6f 00 18 00  hh hh hh hh  00 00 00 00  01 00 00 00 00 00 00 00  00 00 00 00
SendRRData, 24 bytes of data, session handle hh, sender context 1
00 00 00 00  0a 00        interface handle 0, timeout 10 s
02 00                     two CPF items
00 00 00 00               item 1: null address
b2 00 08 00               item 2: unconnected data, 8 bytes
0e 03                     Get_Attribute_Single, path of 3 words
20 01 24 01 30 01         class 1, instance 1, attribute 1
```

The server answers:

```text
6f 00 16 00  hh hh hh hh  00 00 00 00  01 00 00 00 00 00 00 00  00 00 00 00
00 00 00 00  00 00  02 00
00 00 00 00
b2 00 06 00
8e 00 00 00               reply to 0x0e, status 0, no extended status
ff ff                     the vendor id
```

The sender context comes back unchanged. The reply bit (`0x80`) marks a reply: `0x0e` becomes `0x8e`.

## Connections

A **class 3** connection carries explicit messages with a connection id and a sequence number. A repeated sequence
number gets the same reply again, without a second execution. A **class 1** connection carries cyclic data: see
[I/O connections](io.md).

The originator opens both with `Forward_Open`. The Connection Manager checks, in turn: the transport class, the
path, the electronic key, the types and sizes, the intervals, the identifiers, the free room and the policy. Each
failed check has its own [extended status](../reference/status-codes.md).

## Security

Nothing above authenticates anybody. Any host that reaches the server can read it. See [Security](security.md).
