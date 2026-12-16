# The tag server

Explanation. How `TagStore` looks to a client that speaks to a Logix controller.

## Why it looks like a controller

Many programs read Logix controllers by tag name. The server answers the same services, so that such a program can
read your device. It is not a controller: it runs no program. Your application puts the values.

## Tags and types

A tag has a name, a type and, for an array, a size. A `BOOL` array is a `DWORD` array: each element holds 32 bits.
`StructureDefinition.STRING` is the usual string type, with a length and 82 characters.

The store holds at most 10 000 tags and 16 MiB.

## Program tags

A tag is in the controller scope, or in the scope of one program. Some clients browse the programs of a controller.
The server answers them:

- The controller tag list holds one entry `Program:<name>` for each program.
- The tag list with the symbol `Program:<name>` in front gives the tags of that program.
- The symbol `Program:<name>`, then the tag name, addresses a program tag.

`allowAllTags` also allows writes to all program tags.

**Limits.** Program tags are not official. Rockwell does not document how to list them, and its data access manual
says that they cannot be accessed directly. The server does what other client libraries expect:

- No reply of a real controller was compared with the replies of the server. A client that works with the server can
  fail with a controller, and the reverse.
- The type word of a `Program:<name>` entry is a choice of this server (`0x1068`).
- A program is only a name for a group of tags. It runs nothing and has no object of its own.
- A program without a tag is not in the list.
- Instance ids are per scope. An instance path without the program symbol names a controller tag.
- Program names and tag names are case-sensitive.

## What clients see

| Client action | Service | Object |
|---|---|---|
| list the tags | Get_Instance_Attribute_List | Symbol (`0x6B`) |
| read a structure layout | Get_Attribute_List, Read | Template (`0x6C`) |
| read or write a tag | Read Tag, Write Tag, fragmented forms | the symbol path |
| change bits | Read Modify Write Tag | the symbol path |
| detect a change of the tag list | Get_Attribute_List | Change detection (`0xAC`) |

Members and elements are addressed by path, for example `Pump.Speed` or `Samples[5]`.

## Templates and handles

Each structure has a **template id**, a **handle** and members with offsets. A read of a structure returns the handle
and the bytes. A write must give the same handle. So a client with an old layout is refused. Change the handle when
you change the layout.

## The revision

`TagStore.revision` grows with each tag that you define. Clients read it through the change counters, and read the
tag list again when it changes. Define all tags before you start the server if you can.

## Large values

A value that does not fit in one reply gets status *partial transfer*. The client asks for the rest with fragment
services. A client write in fragments applies each fragment as it arrives.

## Writes

A write checks, in turn: that the tag exists, that the policy allows it, that the type matches, and that the data
fits in the tag. Then the server changes the value and calls `onTagWrite` with the name of the tag.

`set` and `write` of `TagStore` do not check the policy. They are your application, not a peer.
