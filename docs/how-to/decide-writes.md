# Decide each write

Use a write handler when the rights of `WritePolicy` are not enough: to accept writes from some addresses only, to
refuse a value, or to send the value to the equipment before the client gets its answer.

## Accept writes from one address

1. Allow the tags in the `WritePolicy`. The handler cannot allow what the policy refuses.
2. Set the handler on the builder:

```java
InetAddress hmi = InetAddress.getByName("192.0.2.10");
EthipServer.builder()
        .writeHandler(write -> CompletableFuture.completedFuture(write.peer().getAddress().equals(hmi)));
```

EtherNet/IP does not authenticate an address. Protect the network too.

## Send the value to the equipment first

1. Return a stage that completes when the equipment accepted the value.
2. Do the slow work on your own executor, not on the callback executor.
3. Set `writeHandlerTimeout` shorter than the request timeout of your clients.

```java
WriteHandler toEquipment = write -> CompletableFuture.supplyAsync(() -> equipment.accept(write), workers);
```

Complete the stage with `false` to refuse the write. The client gets the CIP status privilege violation (0x0F), and
the value does not change.

## Know the limits

- While a write waits, the server handles no other message of that TCP connection.
- The handler does not see the data of I/O connections. Limit those clients with `allowPeers`.
- A write that the handler accepted can still be overwritten by the next write.
