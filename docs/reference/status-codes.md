# Status codes

Reference. The codes that the server answers.

## Encapsulation status

| Code | When |
|---|---|
| 0x0001 | unknown command; a second RegisterSession |
| 0x0002 | too many sessions |
| 0x0003 | data that does not decode |
| 0x0064 | wrong or missing session handle |
| 0x0069 | protocol version other than 1 |

## CIP general status

| Code | Name | When |
|---|---|---|
| 0x00 | success | |
| 0x01 | connection failure | a Forward_Open or route failed: read the extended status |
| 0x03 | invalid parameter value | for example a reset type other than 0 |
| 0x04 | path segment error | the path does not decode |
| 0x05 | path destination unknown | no such object, instance or tag |
| 0x06 | partial transfer | more data follows |
| 0x08 | service not supported | the object does not offer the service |
| 0x0A | attribute list error | one attribute of a list failed |
| 0x0E | attribute not settable | a read-only attribute |
| 0x0F | privilege violation | the policy does not allow it |
| 0x11 | reply data too large | the reply does not fit |
| 0x13 | not enough data | the request is too short |
| 0x14 | attribute not supported | no such attribute |
| 0x15 | too much data | the request is too long |
| 0x1E | embedded service error | one request of a Multiple Service Packet failed |
| 0x26 | path size invalid | the path size is longer than the request |

Tag services can answer 0xFF with an extended status. 0x2107 says that the type of the value differs from the tag.

## Extended status of a connection (general status 0x01)

| Code | Reason |
|---|---|
| 0x0100 | a connection with the same identifiers is open |
| 0x0103 | the transport class or trigger is not supported |
| 0x0106 | another exclusive owner holds the output assembly |
| 0x0107 | the connection to close does not exist |
| 0x0108 | the connection type is not accepted, for example multicast without `multicast` |
| 0x0109 | the connection size is out of range |
| 0x0111 | the packet interval or the timeout multiplier is out of range |
| 0x0112 | the input interval differs from the one of the multicast data in use |
| 0x0113 | the connection table is full |
| 0x0114 | the electronic key names another vendor or product |
| 0x0115 | the electronic key names another device type |
| 0x0116 | the electronic key names another revision |
| 0x0117 | the connection path names no declared connection |
| 0x0119 | listen-only without a connection that sends the multicast data |
| 0x0127 | wrong size from originator to server |
| 0x0128 | wrong size from server to originator |
| 0x0129 | wrong size of the configuration data |
| 0x0312 | the route names another slot |
| 0x0315 | the electronic key has a format that is not read |

See [electronic keys](configuration.md#electronic-keys).
