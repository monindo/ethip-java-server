# Observe the server

How-to guide. See what peers do and why the server refuses them.

## Listen to events

```java
EthipServer.Builder builder = EthipServer.builder()
        .anomalyReports(true)
        .bindAddress(bind)
        .identity(identity)
        .diagnostics(event -> {
            if (event.type().name().startsWith("SECURITY_")) {
                System.err.println(event.type() + " " + event.peer() + " " + event.detail());
            }
        });
```

Events that start with `SECURITY_` report refused, unexpected or malformed traffic. Many messages name the setting
that changes the refusal. Details are escaped and bounded, and hold no full message from the network.

Send the events to your logger. The library writes only one kind of line by itself: the anomaly reports of
`anomalyReports(true)`, to `System.Logger`. See [report a protocol anomaly](report-a-protocol-anomaly.md).

## Count

```java
long refused = server.statistics().count(DiagnosticEvent.Type.SECURITY_REFUSED);
```

Watch these:

| Event | Sign of |
|---|---|
| `SECURITY_REFUSED` | a write, a reset or a peer that the policy does not allow |
| `SECURITY_MALFORMED` | a broken or hostile client |
| `SECURITY_OVERLOAD` | a bound is reached |
| `SECURITY_RATE_LIMITED` | many discovery requests |
| `HANDLER_ERROR` | your own callback threw an exception |
