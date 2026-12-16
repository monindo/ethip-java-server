# Objects and attributes

Reference. All multi-byte values have the low byte first.

## Identity (class 0x01)

| Instance | Attribute | Type | Access |
|---|---|---|---|
| 0 | 1, revision of the object | 16-bit | read |
| 1 | 1, vendor id | 16-bit | read |
| 1 | 2, device type | 16-bit | read |
| 1 | 3, product code | 16-bit | read |
| 1 | 4, revision (major, minor) | 2 × 8-bit | read |
| 1 | 5, status | 16-bit | read |
| 1 | 6, serial number | 32-bit | read |
| 1 | 7, product name | 8-bit length, characters | read |

Services: Get_Attribute_Single, Get_Attributes_All, Get_Attribute_List, and Reset (0x05) on instance 1.

## Message Router (class 0x02)

Instance 1. Service: Multiple Service Packet (0x0A). A packet cannot hold a packet.

## Assembly (class 0x04)

| Attribute | Type | Access |
|---|---|---|
| 3, data | the bytes of the assembly | read; write with the right |
| 4, size | 16-bit | read |

One instance for each `AssemblyObject` that you add.

## TCP/IP Interface (class 0xF5)

Instance 1, read only.

| Attribute | Value |
|---|---|
| 1, status | 32-bit: configured |
| 2, configuration capability | 32-bit: 0 |
| 3, configuration control | 32-bit: 0 |
| 13, encapsulation inactivity timeout | 16-bit: seconds of `idleTimeout` |

## Ethernet Link (class 0xF6)

Instance 1, read only, from `networkInterface`.

| Attribute | Value |
|---|---|
| 1, speed | 32-bit, Mbit/s |
| 2, flags | 32-bit |
| 3, MAC address | 6 bytes |

## Program Name (class 0x64)

Instance 1, Get_Attributes_All, only with `tags`: a 16-bit length and the name.

## Tag objects

| Class | Object | Services |
|---|---|---|
| 0x6B | Symbol | Get_Instance_Attribute_List, tag services by instance |
| 0x6C | Template | Get_Attribute_List, Read |
| 0xAC | Change detection | Get_Attribute_List on instance 1 |
