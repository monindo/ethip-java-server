# How to report a protocol anomaly

How-to guide. A protocol anomaly is a message from a client that the server cannot decode: a broken encapsulation
header, items that do not decode, a request path or service data that stops early, or a class 1 datagram of the wrong
size. Either the client or the server is at fault. Use this guide to log these anomalies and to send one to the
maintainers, so that they can find the cause and correct the server when it is at fault.

## Turn on the reports

Set `anomalyReports(true)` on the builder:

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

The server then writes one line for each anomaly to the `System.Logger` named `com.monindo.protocol.ethip.anomaly`,
at level `WARNING`. The server sends nothing to the network or to the maintainers.

## Route the lines to your log

By default, `System.Logger` writes to `java.util.logging`. If your application uses another logging framework,
install its `System.Logger` bridge. Do not filter out level `WARNING` of the logger
`com.monindo.protocol.ethip.anomaly`.

## Find the line of an anomaly

Each line starts with `EtherNet/IP anomaly report <id>`. One line holds the whole report.

The `SECURITY_MALFORMED` diagnostic event of the anomaly has the same id: its detail ends with `(report <id>)`.
Search the log for the id to find the line.

## Read the line before you send it

The line holds one message, the versions of the library and of Java, the name of the operating system, and the
settings `ignoreDataAfterTagWrite` and `keyCheck`. When the client opened a connection before, the line also holds the
vendor id that the client gave in that connection request.

The server removes from the message:

- the IP addresses: it writes `192.0.2.<n>` in their place,
- the tag names and the other symbols: it writes `x` in place of each character,
- the process data of I/O connections, the attribute values, the structure values and the data of PCCC commands: it
  writes zeros in their place.

Numbers stay in the message, such as class, instance and attribute ids, values of elementary tags, connection
parameters and serial numbers. If one of them must stay private, do not send the line. Do not change the line: the
maintainers check it against its hash.

The [report format](https://github.com/monindo/ethip-java-common/blob/main/docs/reference/anomaly-reports.md) lists
every field.

## Open the issue

1. Search the issues of the server for the signature in the issue title, for example
   `path/SECURITY_MALFORMED/get-attribute-single/91c0`. If an issue has it, add your line there as a comment.
2. Otherwise, open the link in the line. It opens the issue form with its title filled in.
3. Paste the whole line into the field "Anomaly report".
4. Give the name and the version of the client software or device that sent the message.
5. Tell what the client did, and how often the anomaly occurs.
6. Submit the issue.

## Report a possible security issue

Some lines say `possible security issue in the library` and have no issue link. Do not open a public issue for
these lines. Send the line by e-mail, as the [security policy](../../SECURITY.md) tells.

## How often a line appears

- The server writes one line for an anomaly of one vendor.
- It writes the same anomaly again at most once an hour, with the number of occurrences.
- It writes at most 10 lines in a minute.
- It writes no line for a message longer than 8192 octets.

## What the server does not report

- A message that names a session or a connection that does not exist.
- A request that the policy refuses, or a bound that a client reaches: these are not anomalies of the protocol.
