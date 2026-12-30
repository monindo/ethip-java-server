# Changelog

The changes in each released version of this library, the most recent first. Each version also has a release page on
GitHub, with how to get the files and how to verify them.

## 0.2.2 - 2026-12-30

- The code of the library did not change since 0.2.1. This release keeps the same version as the other ethip libraries.
- Documentation: the README no longer says what was not tested. The compatibility page holds the test facts.

## 0.2.1 - 2026-12-28

- Changed behaviour: a read of a BOOL member answers the type code `0x0nC1`, where n is the bit number. For example, bit
  3 answers `0x03C1`. Before, the answer was `0x00C1` for every bit.
- Changed behaviour: a write of a BOOL member can give `0x0nC1` or `0x00C1`. Another bit number gets the extended status
  `0x2107`. Before, the server accepted `0x00C1` only.
- To read a BOOL member at bit 1 to 7 with ethip-client, use ethip-client 0.2.1. Version 0.2.0 cannot decode the new type
  code.
- Security: the server closes a connection as soon as a client announces a message above the limit. Before, it first
  made a buffer of that size.
- Documentation: the page of the supported services describes the type codes of a BOOL member.
- The "Protocol anomaly" issue form no longer asks for the report of `ethip probe`. That report now holds the
  addresses, names and values of a device.
- No type or method was added or removed.

## 0.2.0 - 2026-12-25

- Security: a client that resets its TCP connection at once no longer stops the server. Before, this could close every
  socket of the server. All earlier versions have this fault.
- Security: the rate limit of UDP discovery now applies before the server makes the reply. A flood of requests uses
  fewer resources.
- New: the server opens an I/O connection whose path has no configuration instance. It reads this as instance 0. The
  write policy applies as before.
- Fix: the calls of an `IoListener` for one connection come one at a time and in order. `ended` is the last call.
- Fix: when too many calls wait, a call of the `IoListener` comes later, with the state at that time. Before, it was
  lost. A connection that ends before its `opened` call could wait gives no call.
- Fix: in a Multiple Service Packet, a malformed service gets its own error. The other services get their answers.
- Fix: in a Multiple Service Packet, a large read leaves room for a reply to each service after it. This reply can be
  the error "reply too large": the client can then read that value alone.
- Fix: `close()` no longer waits for a callback that calls `statistics()`.
- Changed behaviour: a finite number that is too large for a REAL, such as `1e39`, is refused with
  `IllegalArgumentException`. Before, the client received infinity.
- No type or method was added or removed.

## 0.1.3 - 2026-12-22

- Security: new builder option `writeHandler`. Your application decides each explicit write before the server stores
  it. No handler is set by default. The handler can only refuse what `WritePolicy` allows.
- Security: the server refuses the write when the handler does not answer in time. The new option
  `writeHandlerTimeout` sets this time, 10 seconds by default.
- While a write waits, the server holds the next messages of that TCP connection. Above
  `requestsInFlightPerSession` held messages, it closes the connection.
- New guide "Decide each write".
- New method `TagStore.programs()`: the programs that hold tags, with their instance ids.
- Fix: a tag definition that the tag store refuses no longer takes its template ids.
- Security: the diagnostic events for a refused write or packet interval now name the client address.
- The library moved from Maven Central to the Maven repository `https://maven.monindo.com`. The Maven coordinates are
  the same. Maven Central does not get this version.
- The README links to the Javadoc and the SBOM on `https://maven.monindo.com`. It tells how to verify a signature.
- The "Protocol anomaly" issue form has a new optional field for the report of `ethip probe`.

## 0.1.2 - 2026-12-19

- New builder option `EthipServer.Builder.anomalyReports(boolean)`, default false. With it, each request that the
  server refuses as malformed gives an anomaly report: on TCP, on UDP and in class 1 datagrams. The server answers or
  closes as before.
- A report is one `WARNING` line on the `System.Logger` named `com.monindo.protocol.ethip.anomaly`, with a link to the
  new "Protocol anomaly" issue form. The `SECURITY_MALFORMED` event gives the id of the report. The new guide "Report a
  protocol anomaly" tells how to send it.
- Security: a report removes IP addresses, tag names, attribute values, structure values and I/O data. Numbers stay. A
  report about an exception inside the server asks for private disclosure. The server writes at most 10 reports in one
  minute.
- Security: three more malformed requests give a `SECURITY_MALFORMED` diagnostic event: a request path that does not
  decode, a path longer than the request, and service data that is too short. The error reply does not change.
- The API documentation is complete: the defaults, ranges, failures and threads of each public type. Its examples run
  as tests, and it links to the API documentation of ethip-common.
- `CHANGELOG.md` lists the changes of each version. The README links to it.
- Security: the build for Maven Central no longer runs on GitHub. GitHub keeps no build provenance attestation for the
  jars of this version.

## 0.1.1 - 2026-12-16

- No change to the code or the tests.
- Maven Central has the library as `com.monindo.protocol:ethip-server:0.1.1`. Its pom now gives the project page and a
  developer contact.
- A GitHub workflow builds and tests the release tag for Maven Central. GitHub keeps a build provenance attestation for
  each jar.
- The README has a new "Add the dependency" section, for Maven and Gradle. The first-server tutorial takes the library
  from Maven Central, not from a local build.
- Security: every file on Maven Central has a signature from the release key `9B8950E0AE271249B236D7537F608781D4225E28`.

## 0.1.0 - 2026-12-16

- First public release.
- A Logix-style tag server with structures and large arrays, controller and program scope.
- Discovery, the standard objects and assemblies.
- Class 3 connections and class 1 I/O connections, unicast and multicast, with electronic keys.
- Diagnostic events that name the setting when the server refuses a request.
- Security: the server refuses tag writes, assembly writes, exclusive owner connections, configuration data and the
  Identity Reset service until your application allows them by name. Every table and queue has a limit. UDP discovery
  replies are limited in rate.
