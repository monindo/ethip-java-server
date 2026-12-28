# Services of ethip-server

Reference. See also [objects](objects.md) and [status codes](status-codes.md).

## Encapsulation

NOP, ListServices, ListIdentity, ListInterfaces, RegisterSession, UnRegisterSession, SendRRData, SendUnitData.
ListIdentity also works over UDP.

## Objects

| Object | Class | Services and attributes |
|---|---|---|
| Identity | 0x01 | Get_Attribute_Single, Get_Attributes_All, Get_Attribute_List (attributes 1 to 7), Reset |
| Message Router | 0x02 | Multiple Service Packet |
| Assembly | 0x04 | read attributes 3 (data) and 4 (size); Set_Attribute_Single of attribute 3 |
| Connection Manager | 0x06 | Forward_Open, Large_Forward_Open, Forward_Close (class 3 and class 1), Unconnected_Send |
| TCP/IP Interface | 0xF5 | read attributes 1, 2, 3 and 13 |
| Ethernet Link | 0xF6 | read attributes 1, 2 and 3 |
| Symbol | 0x6B | tag list, access to a tag by instance; for the controller scope and for each program (not official) |
| Program Name | 0x64 | Get_Attributes_All on instance 1: the program name; only with tags |
| Template | 0x6C | attributes and definition of structures |
| Change detection | 0xAC | attributes that change when the tag list changes |

The TCP/IP and Ethernet Link attributes are read-only.

## Tag services

Read Tag, Read Tag Fragmented, Write Tag, Write Tag Fragmented, Read Modify Write Tag.

A `BOOL` member of a structure is one bit of an octet:

- A read answers the type code 0x0nC1, where n is the bit number, and one octet: 0 or 1.
- A write gives the type code 0x0nC1 or 0x00C1, and one octet. A non-zero octet sets the bit.
- A write with another bit number gets the extended status 0x2107.

## I/O connections (class 1, UDP port 2222)

Exclusive owner, input-only and listen-only, cyclic, unicast or multicast input, with configuration data. The
application declares each one. See [../how-to/serve-io.md](../how-to/serve-io.md). A change-of-state request is
served cyclically.

The server answers a refused Forward_Open with general status 0x01 and one of these extended statuses:

| Status | Reason |
|---|---|
| 0x0100 | a connection with the same identifiers is open |
| 0x0103 | the transport class or trigger is not supported |
| 0x0106 | another exclusive owner holds the output assembly |
| 0x0108 | the connection type is not accepted, for example multicast without `multicast` |
| 0x0111 | the packet interval or the timeout multiplier is out of range |
| 0x0112 | the input interval differs from the one of the multicast data in use |
| 0x0113 | the connection table is full |
| 0x0114 | the electronic key names another vendor or product, see [configuration.md](configuration.md#electronic-keys) |
| 0x0115 | the electronic key names another device type |
| 0x0116 | the electronic key names another revision |
| 0x0117 | the connection path names no declared connection |
| 0x0119 | listen-only without a connection that sends the multicast data |
| 0x0127 | wrong size from originator to server |
| 0x0128 | wrong size from server to originator |
| 0x0129 | wrong size of the configuration data |
| 0x0315 | the electronic key has a format that is not read |

When the policy does not allow the output or the configuration assembly, the general status is 0x0F.

## Not implemented

Class 0 connections, redundant owners, I/O through a route, CIP Sync, PCCC,
CIP Security.

## Behaviour that differs from some devices

- A message with a non-zero options field is answered and reported in diagnostics.
- A request whose service code has the reply bit gets no reply.
