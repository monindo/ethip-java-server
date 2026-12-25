# Architecture of the server

Explanation. A code tour for people who want to change the library or understand its behaviour.

## Three libraries

```text
ethip-client ---> ethip-common <--- ethip-server
```

`ethip-common` holds the value types, the wire codecs and the TCP and UDP transport. `ethip-server` is the target.
The client and the server never depend on each other.

## Packages

| Package | Exported | Holds |
|---|---|---|
| `com.monindo.protocol.ethip.server` | yes | `EthipServer`, the policy, limits, assemblies, listeners |
| `com.monindo.protocol.ethip.server.logix` | yes | `TagStore` and structures |
| `com.monindo.protocol.ethip.server.internal` | no | network, dispatcher, connections, tag services |

The classes of `server.internal`:

| Class | Job |
|---|---|
| `Network` | sockets, peers, sessions, the encapsulation layer, UDP discovery |
| `Dispatcher` | turns a Message Router request into a reply |
| `LogixService` | the tag, symbol, template and change services |
| `Connections` | class 3 connections |
| `IoConnections` | class 1 connections and their cycles |
| `ElectronicKeys` | the check of the electronic key |

## Threads

- `ethip-server-io`: one event loop. It does all network input and output and all protocol state.
- `ethip-server-callback`: runs `onReset`, `onTagWrite`, `onAssemblyWrite` and the I/O listener. You can give your own
  executor with `callbackExecutor`.

At most 256 application calls wait. Beyond that, a call is dropped and counted as `SECURITY_OVERLOAD`.
The calls about an I/O connection are not lost: they come later, with the state of the connection at that time.

`TagStore` and `AssemblyObject` are synchronized: your application can change them from any thread.

## The life of a request

1. `Network` reads one complete encapsulation message. It checks the session handle.
2. It takes the CIP request out of the CPF items.
3. `Dispatcher.handle` checks the size, parses the path and calls the object. A tag path goes to `LogixService`.
4. A refusal is thrown as an exception with a CIP status, and becomes a reply. A decode failure becomes *not enough
   data*.
5. The reply is cut to the room of the caller, or replaced by *reply data too large*.

## Where the policy is checked

The check is inside the code that changes something, not in the network layer: the assembly setter, the tag write,
the reset, and the Forward_Open of an exclusive owner. A new service that changes something must check the policy at
that point too.

## Tests

| Kind | Where | What |
|---|---|---|
| Behaviour | `src/test/java/com/monindo/protocol/ethip/server` | the server on the loopback, driven by `Wire`, a tiny originator |
| Examples | the `docs.examples` test package | every Java block of the documentation |
| Documentation | `DocsConsistencyTest` | links, indexes, and that each block of code is an example |
| Module | `ModuleDescriptorTest` | what is exported |

No test needs a network.

## Add an object or a service: an example

Say that you want to serve a new object, class `0x300`.

1. Add the class constant and a method in `Dispatcher`. Add its case to the `route` switch.
2. Return the attributes through `instanceServices`, which handles the attribute services.
3. A setter must check the `WritePolicy` first, and emit `SECURITY_REFUSED` with the name of the setting.
4. Check the size of the data before you change anything.
5. Add the option to `EthipServer.Builder`, with a default that changes nothing.
6. Test with `Wire`: success, an unknown attribute, a short request, and a refused write.
7. Document it: [objects](../reference/objects.md) and [configuration](../reference/configuration.md).

To build the library or report a bug, read [CONTRIBUTING.md](../../CONTRIBUTING.md).
