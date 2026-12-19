# Serve assemblies

How-to guide. Let clients read blocks of bytes, and write the ones that you allow. For cyclic exchange, see
[Serve I/O connections](serve-io.md).

## Create them

```java
AssemblyObject measurements = new AssemblyObject(100, 8);
AssemblyObject commands = new AssemblyObject(150, 8);
```

The instance numbers must differ. A size is at most 4 000 bytes.

## Allow a write

```java
WritePolicy policy = WritePolicy.builder().allowAssembly(150).build();
```

## Add them to the server

```java
EthipServer.Builder builder = EthipServer.builder()
        .anomalyReports(true)
        .bindAddress(bind)
        .identity(identity)
        .policy(policy)
        .assembly(measurements)
        .assembly(commands)
        .onAssemblyWrite(instance -> System.out.println("assembly written: " + instance));
```

## Put data and read it

```java
measurements.data(CipData.of(new byte[] {1, 2, 3, 4, 5, 6, 7, 8}));
CipData received = commands.data();
```

`onAssemblyWrite` runs on the callback thread after a write. Read the assembly there.

## What clients do

A client reads attribute 3 (the data) and attribute 4 (the size) of class 4, instance 100. It writes attribute 3
with `Set_Attribute_Single`. A write with a wrong size is refused, and so is a write of an assembly that the policy
does not allow.
