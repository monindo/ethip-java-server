# I/O connections of ethip-server

Explanation. How cyclic (class 1) connections work on the target side. For a first try, do
[First I/O adapter](../tutorials/first-io-adapter.md).

## The life of a connection

```text
originator                                        target (server)
    |                                                 |
    |--- Forward_Open (TCP) -------------------------->|  checks, then reserves
    |<-- reply: connection ids, granted intervals -----|
    |                                                 |
    |--- output datagram (UDP 2222) ------------------>|  at its interval
    |<-- input datagram (UDP 2222) --------------------|  at the other interval
    |            ...                                  |
    |--- Forward_Close (TCP) ------------------------->|  frees
```

The connection has two directions. **O→T** goes from the originator to the target: the outputs. **T→O** goes back:
the inputs. Each has its own interval.

## The connection types

| Type | The originator sends | Needs a right |
|---|---|---|
| Exclusive owner | the output data | yes: it writes the output assembly |
| Input only | a heartbeat | no |
| Listen only | a heartbeat | no; needs a multicast producer |

One owner at a time holds an output assembly. A second one gets a refusal.

## The connection path

The path of a Forward_Open names the Assembly object, a configuration instance, the output point and the input point.
An originator can send instance 0 when it has no configuration. Some originators leave the instance out. The server
accepts both. A path with configuration data must name the instance.

## Run, idle and safe state

The originator sends its output data with a run/idle flag. A connection starts in idle. In idle, the server does not
copy the received data to the output assembly. It tells the listener.

## Timeouts

When the originator is silent for the timeout, the server ends the connection:

```text
timeout = packet interval of the originator × 4 × 2^multiplier
```

The originator chooses the multiplier (0 to 7). With 20 ms and multiplier 2, the timeout is 320 ms. Before the first
datagram, the server waits at least one second.

The server never changes an output assembly by itself. It keeps the last data. Only the application knows which state
is safe for its equipment: set it in `IoListener.ended` and `runChanged`.

## What a datagram holds

```text
item 0x8002: connection id (4), sequence number (4)
item 0x00B1: CIP sequence count (2), run/idle header (4, on outputs), data
```

## Why an owner needs a right

An exclusive owner writes the output assembly many times each second. That is a write, so the policy must allow it.
Input-only and listen-only change nothing.

## Where the server sends data

The server sends unicast data to the address of the TCP connection that opened the I/O connection, never to an
address that the request names. Nobody can make it send data to a third host. Multicast data goes to the group that
you configure, with a time to live of 1. All listeners of one input assembly share one data stream, so they must ask
for the same interval.

The server accepts a datagram only with the right connection id, from the address of the originator, with the exact
size and a newer sequence number. An attacker on the same network can forge all four.

## The connection outlives its session

The originator can close the TCP connection. The I/O connection stays until it times out or a Forward_Close
arrives.

## Not real time

The server runs on a general-purpose operating system and a Java virtual machine. A garbage collection or a busy
processor delays datagrams. Choose a packet interval and a timeout multiplier that survive such a delay. Do not use
these connections for a safety function.
