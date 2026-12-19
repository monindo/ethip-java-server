# Serve tags

How-to guide. New to the library? Do [First server](../tutorials/first-server.md) first. For blocks of bytes, see
[Serve assemblies](serve-assemblies.md).

## Define tags

```java
TagStore tags = new TagStore();
tags.define("Counter", CipType.DINT);
tags.define("Samples", CipType.DINT, 300);
tags.define("Name", StructureDefinition.STRING, 0);
tags.set("Counter", TagValue.of(CipType.DINT, 42));
```

For an array of BOOL, define an array of DWORD: one element holds 32 bits.

## Define program tags

> **Not official, but existing practice.** See [the limits of program tags](../explanation/logix-tag-server.md#program-tags).

Give the full name `Program:<program>.<tag>`. The program exists as soon as it has one tag.

```java
tags.define("Program:Main.Count", CipType.DINT);
tags.set("Program:Main.Count", TagValue.of(CipType.DINT, 7));
```

To allow a write, give the same full name, for example `allowTag("Program:Main.Count")`. The name `Count` does not
allow it.

## Define a structure

```java
StructureDefinition pump = new StructureDefinition(0x101, "Pump", 0x1234, 8, List.of(
        StructureMember.bool("Running", 0, 0),
        StructureMember.atomic("Speed", CipType.DINT, 4)));
tags.define("Pump", pump, 0);
```

The arguments are the template id, the name, the structure handle, the size in octets and the members.

## Allow writes

The server refuses every change by default. Allow each right by name.

```java
WritePolicy policy = WritePolicy.builder()
        .allowTag("Counter")
        .allowAssembly(150)
        .build();
```

## Start the server

```java
EthipServer server = EthipServer.builder()
        .anomalyReports(true)
        .bindAddress(new InetSocketAddress("192.0.2.20", 44818))
        .identity(identity)
        .assembly(new AssemblyObject(100, 32))
        .assembly(new AssemblyObject(150, 32))
        .tags(tags)
        .policy(policy)
        .onTagWrite(name -> System.out.println("written: " + name))
        .allowPeers(new IpNetwork(InetAddress.getByName("192.0.2.0"), 24))
        .build();
server.start();
```

Bind the address of the interface that faces your devices. Without `allowPeers`, every host that reaches that
address can connect.

## Stop the server

```java
server.close();
```
