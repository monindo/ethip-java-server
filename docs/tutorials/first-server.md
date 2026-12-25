# First server: a simulated device

Tutorial. In about 20 minutes you build a device that other programs can read, and you allow one write.

## What you learn

- What an EtherNet/IP *target* does.
- How a device says who it is.
- How to serve named variables (*tags*) and blocks of bytes (*assemblies*).
- Why the server refuses every write until you allow it.

You do not need to know EtherNet/IP. For the full story, read
[EtherNet/IP and CIP](../explanation/ethernet-ip-and-cip.md) afterwards.

## Before you start

You need JDK 21 or later and Maven 3.9 or later. Add the Maven repository of Monindo to the `pom.xml` of your
project:

```xml
<repositories>
    <repository>
        <id>monindo</id>
        <url>https://maven.monindo.com</url>
    </repository>
</repositories>
```

Then add the dependency:

```xml
<dependency>
    <groupId>com.monindo.protocol</groupId>
    <artifactId>ethip-server</artifactId>
    <version>0.2.0</version>
</dependency>
```

This tutorial binds `127.0.0.1`. Only programs on your computer can reach the server.

## Step 1: give the device an identity

A client asks every device who it is. You must answer.

```java
DeviceIdentity identity = new DeviceIdentity(0xFFFF, 12, 1, 1, 0, 0, 1234, "My device", 3);
```

The values are, in order:

| Value | Here | Meaning |
|---|---|---|
| vendor id | `0xFFFF` | your maker number from ODVA; `0xFFFF` is a placeholder for tests |
| device type | 12 | the profile; 12 is a communications adapter |
| product code | 1 | your number for this product |
| revision | 1, 0 | major and minor version of the product |
| status | 0 | a bit field |
| serial number | 1234 | unique for each unit of your product |
| product name | `My device` | text for people |
| state | 3 | the device is operational |

## Step 2: define tags

A **tag** is a named variable. Clients read it by name.

```java
TagStore tags = new TagStore();
tags.define("Counter", CipType.DINT);
tags.define("Setpoint", CipType.DINT);
tags.define("Samples", CipType.DINT, 300);
tags.define("Flags", CipType.DWORD);
tags.set("Counter", TagValue.of(CipType.DINT, 42));
```

`DINT` is a signed 32-bit integer. `Samples` is an array of 300 of them.

Add a **structure**, a group of members with one name:

```java
StructureDefinition pump = new StructureDefinition(0x101, "Pump", 0x1234, 8, List.of(
        StructureMember.bool("Running", 0, 0),
        StructureMember.atomic("Speed", CipType.DINT, 4)));
tags.define("Pump", pump, 0);
```

The arguments are the template id, the name, the handle, the size in bytes and the members. `Speed` starts at
byte 4.

## Step 3: add assemblies

An **assembly** is a block of bytes. Devices use them to group inputs and outputs.

```java
AssemblyObject input = new AssemblyObject(100, 32);
AssemblyObject output = new AssemblyObject(150, 32);
```

The first number is the *instance*, the second is the size.

## Step 4: allow one write

The server refuses every change by default. Say by name what clients can change.

```java
WritePolicy policy = WritePolicy.builder()
        .allowTag("Counter")
        .build();
```

## Step 5: start the server

Choose where to listen:

```java
InetSocketAddress bind = new InetSocketAddress("127.0.0.1", 44818);
```

Port 44818 is the port of EtherNet/IP. Then build and start:

```java
EthipServer server = EthipServer.builder()
        .anomalyReports(true)
        .bindAddress(bind)
        .identity(identity)
        .assembly(input)
        .assembly(output)
        .tags(tags)
        .policy(policy)
        .onTagWrite(name -> System.out.println("written: " + name))
        .diagnostics(event -> System.out.println(event.type() + " " + event.detail()))
        .build();
server.start();
```

The server runs on its own threads. Keep your program alive, for example with `Thread.currentThread().join()`.

`anomalyReports(true)` asks the server to log a report line when a client does not follow the protocol. You can
paste the line into an issue: see [report a protocol anomaly](../how-to/report-a-protocol-anomaly.md).

## Step 6: talk to it

Use any EtherNet/IP client. With ethip-client, do its first tutorial against `127.0.0.1`. You should see:

- the identity `My device`;
- `Counter = 42`;
- the write to `Counter` accepted, and the line `written: Counter`;
- a failure for a tag that does not exist.

A write to `Setpoint` is refused, and you see a line like:

```text
SECURITY_REFUSED write refused: Setpoint; WritePolicy.Builder.allowTag or allowAllTags allows it
```

The message names the setting that changes the refusal.

## Step 7: change a value from your program

```java
tags.set("Counter", TagValue.of(CipType.DINT, 100));
TagValue current = tags.get("Counter");
```

Clients see the new value at once. `TagStore` is safe for use by many threads.

## Step 8: stop

```java
server.close();
```

## Check what you know

1. Who is the target?
2. What can a client change after step 4?
3. Why did the write to `Setpoint` fail?

Answers: your server; the tag `Counter` only; the policy does not allow it.

## Next steps

- [First I/O adapter](first-io-adapter.md): exchange data many times a second.
- [EtherNet/IP and CIP](../explanation/ethernet-ip-and-cip.md): what arrives on the network.
- [Restrict access](../how-to/restrict-access.md) before you bind another address.
