# API overview

Reference. The exported types. The Javadoc of each type gives the details.

## Package `com.monindo.protocol.ethip.server`

| Type | Role | Main members |
|---|---|---|
| `EthipServer` | the target | `builder`, `start`, `address`, `statistics`, `close` |
| `WritePolicy` | what peers can change | `denyAll`, `builder`, `allowTag`, `allowAssembly`, `allowReset` |
| `ServerLimits` | bounds | see [configuration](configuration.md#limits) |
| `AssemblyObject` | one assembly | `instance`, `size`, `data` |
| `IoListener` | events of I/O connections | `opened`, `runChanged`, `outputChanged`, `ended` |
| `IoListener.Connection` | one I/O connection | `peer`, `type`, `outputPoint`, `inputPoint`, `multicast` |
| `KeyCheck` | how an electronic key is compared | `STRICT`, `ANY_REVISION`, `IGNORE` |
| `IpNetwork` | an address block | `contains` |
| `NetworkInterface` | Ethernet Link values | `unspecified`, `speedMbps`, `flags`, `macAddress` |

## Package `com.monindo.protocol.ethip.server.logix`

| Type | Role | Main members |
|---|---|---|
| `TagStore` | the tags | `define`, `set`, `get`, `read`, `write`, `modify`, `find`, `tags`, `revision` |
| `StructureDefinition` | a structure | `STRING`, template id, name, handle, size, members |
| `StructureMember` | one member | `atomic`, `array`, `bool`, `structure` |
| `TagDescriptor` | a defined tag | name, instance id, symbol type, sizes |

## From ethip-common

`DeviceIdentity`, `CipType`, `TagValue`, `CipData`, `CipPath`, `TagName` and the diagnostic types.
