# First I/O adapter

Tutorial. In about 20 minutes your server exchanges cyclic data with a controller or an I/O scanner.

## What you learn

- What an I/O connection is and who opens it.
- What a connection point is.
- What run and idle mean, and what to do when the connection ends.

Do [First server](first-server.md) first.

## Explicit messages and I/O

So far, a client asked and your server answered. With **I/O**, also called *class 1*, the two sides agree once, then
both send data on their own, many times a second, over UDP port 2222.

The other side opens the connection. It is the *originator* or *scanner*. Your server is the *adapter*.

## Before you start

- Use an isolated network. I/O data has no authentication and no encryption.
- Open UDP port 2222 and TCP port 44818 to the originator only.
- Use a second computer for the scanner: one computer cannot use port 2222 twice.

## Step 1: create the assemblies

The originator writes the **output** assembly and reads the **input** assembly. A configuration assembly holds
settings that the originator sends when it connects.

```java
AssemblyObject input = new AssemblyObject(100, 32);   // the originator reads it
AssemblyObject output = new AssemblyObject(150, 32);  // the originator writes it
AssemblyObject config = new AssemblyObject(151, 10);
```

The sizes must be the ones that the originator expects, in bytes.

## Step 2: allow the writes

An exclusive owner writes the output assembly many times a second. That is a write.

```java
WritePolicy policy = WritePolicy.builder().allowAssembly(150).allowAssembly(151).build();
```

## Step 3: react to the connection

```java
IoListener listener = new IoListener() {
    @Override
    public void runChanged(Connection connection, boolean run) {
        System.out.println(run ? "run" : "idle");
    }

    @Override
    public void outputChanged(Connection connection, CipData data) {
        System.out.println("outputs " + data.hex());
    }

    @Override
    public void ended(Connection connection, String reason) {
        System.out.println("ended: " + reason + " - outputs to the safe state");
    }
};
```

`outputChanged` runs when the data changes. `ended` runs when the connection stops for any reason.

## Step 4: declare the connections

```java
InetSocketAddress bind = new InetSocketAddress("192.0.2.20", 44818);
```

```java
EthipServer.Builder builder = EthipServer.builder()
        .anomalyReports(true)
        .bindAddress(bind)
        .identity(identity)
        .policy(policy)
        .assembly(input).assembly(output).assembly(config)
        .exclusiveOwner(config, output, input)
        .inputOnly(config, 152, input)        // 152 is the heartbeat point
        .ioListener(listener);
EthipServer server = builder.build();
server.start();
```

`bind` is the address of your network interface. `identity` is the device identity of the
[first tutorial](first-server.md). A *connection point* is the number that the originator puts in its request. An
assembly point carries data. A *heartbeat point* carries no data: it only says that the originator is alive.

## Step 5: send inputs

```java
byte[] values = new byte[32];
values[0] = 7;
input.data(CipData.of(values));
```

The server sends the new block at the next interval.

## Step 6: connect the scanner

Configure your controller or scanner with:

| Setting | Value |
|---|---|
| Address of the adapter | the address of `bind` |
| Output point, size | 150, 32 bytes |
| Input point, size | 100, 32 bytes |
| Configuration instance, size | 151, 10 bytes |
| Run/idle header on the outputs | yes |

With ethip-client, do its first I/O tutorial. You see `run` when the scanner switches to run, then the outputs.

## Step 7: cut the connection

Stop the scanner. After the timeout, you see:

```text
ended: timed out - outputs to the safe state
```

The server keeps the last data in the output assembly. Only you know which state is safe for your equipment: set it
in `ended`.

## Check what you know

1. Who opens the I/O connection?
2. What does the server do with the outputs in idle?
3. What must you do in `ended`?

Answers: the originator; it does not copy them to the output assembly; put your equipment in its safe state.

## Next steps

- [I/O connections](../explanation/io.md): timeouts, multicast and ownership.
- [Serve I/O](../how-to/serve-io.md): electronic keys and multicast.
