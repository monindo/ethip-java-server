# Configuration of ethip-server

Reference. See also [how to troubleshoot](../how-to/troubleshoot.md).

## Builder

| Method | Default | Meaning |
|---|---|---|
| `bindAddress(address)` | none, required | TCP and UDP address of the server |
| `identity(identity)` | none, required | the Identity object and ListIdentity |
| `policy(policy)` | `WritePolicy.denyAll()` | what peers can change |
| `limits(limits)` | `ServerLimits.defaults()` | bounds, see below |
| `allowPeers(network)` | all peers | allowed address blocks, can be repeated |
| `assembly(assembly)` | none | an Assembly instance, can be repeated |
| `tags(store)` | none | the tag server |
| `exclusiveOwner(configuration, output, input)` | none | an I/O connection that writes `output`, can be repeated |
| `inputOnly(configuration, heartbeatPoint, input)` | none | an I/O connection that reads `input`, can be repeated |
| `listenOnly(configuration, heartbeatPoint, input)` | none | an I/O connection to multicast data, can be repeated |
| `multicast(firstGroup)` | no multicast | allows multicast input data, one group for each input assembly |
| `ioListener(listener)` | none | receives the changes of I/O connections |
| `keyCheck(check)` | `KeyCheck.STRICT` | how an electronic key is compared with the identity, see below |
| `ignoreDataAfterTagWrite(ignore)` | false | accepts a Write Tag request that holds extra octets, see the warning below |
| `programName(name)` | the product name of the identity, cut to 40 characters | the program name that Logix clients read; only with tags |
| `networkInterface(values)` | see `NetworkInterface` | Ethernet Link attributes |
| `slot(number)` | 0 | the slot that a routed request must name |
| `writeHandler` | none | Decides each explicit write before the reply |
| `writeHandlerTimeout` | 10 s | With no decision in this time, the write is refused (100 ms to 60 s) |
| `callbackExecutor(executor)` | an executor that the server owns | runs `onReset`, `onTagWrite`, `onAssemblyWrite` |
| `diagnostics(listener)` | none | receives diagnostic events |
| `anomalyReports(enabled)` | false | logs a report line when a client does not follow the protocol, see [report a protocol anomaly](../how-to/report-a-protocol-anomaly.md) |

The server opens no socket before `start`. It opens UDP port 2222 only when an I/O connection is declared.

## Write Tag requests with extra octets

| Item | Value |
|---|---|
| Setting | `ignoreDataAfterTagWrite(true)` |
| Default | refused with status 0x15, nothing is written |
| Who needs it | pycomm3, a Python client library, to write tags |
| Observed with | pycomm3 1.2.16: it sends a second copy of the Write Tag request after the values. Reads work without the setting |
| Why the default refuses | the request holds more octets than the values that it declares, so it is malformed |

A `SECURITY_MALFORMED` diagnostic names the setting and the tag. With the setting, the server writes the declared
values only, and reports the ignored octets as `SECURITY_UNEXPECTED`.

**Warning.** The setting applies to all clients. Set it only when a client that you cannot correct sends such requests.
It does not change the write policy.

## Electronic keys

A controller can put an electronic key in its connection request. The key names the device that the controller
expects: vendor id, device type, product code and revision. The server compares it with `identity(...)`. A field that
is 0 accepts every value. A request without a key is not compared. The key applies to class 1 and class 3
connections.

| `keyCheck` value | Vendor id, device type, product code | Revision, compatibility bit clear | Revision, bit set |
|---|---|---|---|
| `STRICT` (default) | equal or 0 | major and minor equal or 0 | major equal, minor of the key not later |
| `ANY_REVISION` | equal or 0 | not compared | not compared |
| `IGNORE` | not compared | not compared | not compared |

| Item | Value |
|---|---|
| Setting | `keyCheck(KeyCheck.ANY_REVISION)` or `keyCheck(KeyCheck.IGNORE)` |
| Default | a key that does not match is refused: general status 0x01 with 0x0114, 0x0115 or 0x0116 |
| Who needs `ANY_REVISION` | a controller whose project holds another revision than the one of your identity |
| Who needs `IGNORE` | a controller whose project names another product, when you cannot change the project or the identity |
| Observed with | no controller was tested; test tools that send a key to this server match the table |
| Why the default refuses | the originator says that it expects another device, and its data can have another meaning |

The better correction is to make `identity(...)` and the controller project name the same device.

A refusal is a `SECURITY_REFUSED` diagnostic, for example:

```text
electronic key: wrong revision; keyCheck(KeyCheck.ANY_REVISION) accepts it; key 1/12/5 2.5c, device 1/12/5 1.3
```

The values are vendor id, device type, product code and revision. A `c` after the revision is the compatibility bit.
When a key is accepted only because of the setting, the server reports `SECURITY_UNEXPECTED`.

**Warning.** `keyCheck` applies to all originators. With `IGNORE`, a controller that was set up for another device can
write the outputs, when the write policy allows the assembly.

Only key format 4 is read. Another format is refused with 0x0315, and no setting accepts it.

## Drops and the setting that changes them

The diagnostic event names the setting.

| What the server drops or refuses | Setting |
|---|---|
| A tag write that the policy does not allow | `WritePolicy.Builder.allowTag` or `allowAllTags` |
| An assembly write that the policy does not allow | `WritePolicy.Builder.allowAssembly` |
| An exclusive owner or configuration data for an assembly that the policy does not allow | `WritePolicy.Builder.allowAssembly` |
| A connection whose electronic key names another device or revision | `EthipServer.Builder.keyCheck` or `identity` |
| A multicast I/O connection | `EthipServer.Builder.multicast` |
| An I/O connection beyond the bound | `ServerLimits.ioConnections` |
| A packet interval below the bound | `ServerLimits.minimumRpi` |
| A Reset that the policy does not allow | `WritePolicy.Builder.allowReset` |
| A Write Tag request with extra octets | `ignoreDataAfterTagWrite` |
| A connection or datagram from a peer outside the allowed blocks | `allowPeers` |
| A connection or session beyond the bound | `ServerLimits.sessions`, `sessionsPerPeer` |
| A class 3 connection beyond the bound | `ServerLimits.class3Connections` |
| A UDP identity reply beyond the rate | `ServerLimits.udpIdentityRepliesPerSecond`, `udpIdentityRepliesPerPeer` |
| A session that sends a message longer than the bound | `ServerLimits.encapsulationDataOctets` |
| A session that does not complete a message in time | `ServerLimits.partialMessageTimeout` |

## Limits

| `ServerLimits` component | Default |
|---|---|
| `sessions` | 64 |
| `sessionsPerPeer` | 8 |
| `class3Connections` | 32 |
| `requestsInFlightPerSession` | 1 |
| `requestsInFlight` | 128 |
| `encapsulationDataOctets` | 8 192 (maximum 65 511) |
| `udpIdentityRepliesPerSecond` | 20 |
| `udpIdentityRepliesPerPeer` | 5 |
| `idleTimeout` | 120 s |
| `partialMessageTimeout` | 10 s |
| `ioConnections` | 16 |
| `minimumRpi` | 5 ms (the longest accepted interval is 10 s) |
| `ioDataOctets` | 1 400, the largest assembly that an I/O connection carries |

A session beyond the bound gets encapsulation status 0x0002. A connection beyond the bound gets extended status
0x0113. UDP requests beyond the rate get no reply.

## Write policy

| `WritePolicy.Builder` method | Right |
|---|---|
| `allowReset()` | the Identity Reset service; the application acts in `onReset` |
| `allowTag(name)` | writes to one tag and its members |
| `allowAllTags()` | writes to every tag |
| `allowAssembly(instance)` | writes of one assembly: Set_Attribute_Single, exclusive owner, configuration data |
