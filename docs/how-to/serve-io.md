# Serve I/O connections

How-to guide. Accept cyclic (class 1) connections, for example from a PLC. New to I/O? Do
[First I/O adapter](../tutorials/first-io-adapter.md) first.

## Before you start

- Use an isolated network. I/O data has no authentication and no encryption.
- Open UDP port 2222 and TCP port 44818 to the originators only.

## Steps

1. Create the assemblies. Give each one the size that the originator expects.

```java
AssemblyObject input = new AssemblyObject(100, 32);   // the originator reads it
AssemblyObject output = new AssemblyObject(150, 32);  // the originator writes it
AssemblyObject config = new AssemblyObject(151, 10);
```

2. Allow the writes. An exclusive owner writes the output assembly. Configuration data writes the configuration
   assembly.

```java
WritePolicy policy = WritePolicy.builder().allowAssembly(150).allowAssembly(151).build();
```

3. Declare the connections and add a listener.

```java
EthipServer server = EthipServer.builder()
        .anomalyReports(true)
        .bindAddress(new InetSocketAddress("192.0.2.20", 44818))
        .identity(identity)
        .policy(policy)
        .assembly(input).assembly(output).assembly(config)
        .exclusiveOwner(config, output, input)
        .inputOnly(config, 152, input)        // 152 is the heartbeat point
        .ioListener(listener)
        .build();
server.start();
```

4. Put your data in the input assembly with `input.data(data)`. The server sends it at the next interval.
5. React in the listener:
   - `runChanged`: apply the outputs only in run.
   - `outputChanged`: use the new output data.
   - `ended`: put your outputs in their safe state.

## Accept a controller that sends an electronic key

A controller usually sends an electronic key. The server accepts it when the key names the device of `identity(...)`.
If the server refuses it with 0x0114, 0x0115 or 0x0116:

1. Read the `SECURITY_REFUSED` diagnostic. It gives the key of the controller and your identity.
2. Set the identity to the device that the controller project names.
3. If only the revision differs and you cannot change it, call `keyCheck(KeyCheck.ANY_REVISION)`.

See [../reference/configuration.md](../reference/configuration.md#electronic-keys).

## Allow multicast

Call `multicast(InetAddress.getByName("239.192.1.0"))` when originators ask for multicast input data. Without the
call, the server refuses them. A listen-only connection needs it:

```java
builder.listenOnly(config, 153, input)
        .multicast(InetAddress.getByName("239.192.1.0"));
```

## When a connection does not open

Read the diagnostic event. It names the setting that changes the refusal. For the status codes, see
[../reference/supported-services.md](../reference/supported-services.md).
