# ethip-java-server

[![Maven](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fmaven.monindo.com%2Fcom%2Fmonindo%2Fprotocol%2Fethip-server%2Fmaven-metadata.xml&label=maven.monindo.com)](https://maven.monindo.com/com/monindo/protocol/ethip-server/maven-metadata.xml)
[![Javadoc](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fmaven.monindo.com%2Fcom%2Fmonindo%2Fprotocol%2Fethip-server%2Fmaven-metadata.xml&label=Javadoc&color=blue)](https://maven.monindo.com/com/monindo/protocol/ethip-server/0.2.0/javadoc/index.html)
[![SBOM](https://img.shields.io/badge/SBOM-CycloneDX-blue)](https://maven.monindo.com/com/monindo/protocol/ethip-server/0.2.0/ethip-server-0.2.0-cyclonedx.json)
[![Licence](https://img.shields.io/github/license/monindo/ethip-java-server)](LICENSE)
[![Java 21](https://img.shields.io/badge/Java-21%2B-orange)](https://openjdk.org/projects/jdk/21/)

A Java library to make your application an EtherNet/IP device. It serves Logix-style tags, assemblies and cyclic I/O
to EtherNet/IP clients and scanners. It is part of the [Monindo protocol libraries](#monindo-protocol-libraries).

`com.monindo.protocol:ethip-server` · Java 21 or later · AGPL-3.0-only · no runtime dependency outside the JDK and
ethip-java-common

**Tested against 11 independent EtherNet/IP clients and scanners:** 67 of 76 tests pass, and the other 9 meet a known
deviation or limit of the client. See the [compatibility matrix](docs/reference/compatibility.md).

## Good at

- A tag server with structures and large arrays, for simulators, gateways and test benches.
- Discovery, standard objects, class 3 and class 1 I/O connections.
- Safe defaults: clients cannot write, reset or open an exclusive owner connection until you allow it.
- Bounded resources: every table and queue has a limit. A peer that reaches one affects only its own connection.
- A small footprint: no runtime dependency outside the JDK and ethip-java-common.

## Good to know

- Version 0.x: the API can change before 1.0.
- Not yet tried with physical controllers. Test with your controller before you rely on it.
- Not available yet: class 0 connections, PCCC and CIP Security.
- Program-scope tags are served, but they are not official. See
  [their limits](docs/explanation/logix-tag-server.md#program-tags).
- I/O is cyclic: a change-of-state request is served cyclically. There is no redundant owner and no routing to I/O.
  Electronic keys use format 4.
- Some clients send extra octets in a tag write. A [setting](docs/reference/configuration.md) accepts them.
- Every service and its limits: [Supported services](docs/reference/supported-services.md).

## Add the dependency

The library is in the Maven repository of Monindo. Add the repository to the `pom.xml` of your project:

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

With Gradle:

```kotlin
repositories {
    mavenCentral()
    maven("https://maven.monindo.com")
}

dependencies {
    implementation("com.monindo.protocol:ethip-server:0.2.0")
}
```

The server brings ethip-common with it.

## Quick start

```java
TagStore tags = new TagStore();
tags.define("Counter", CipType.DINT);
EthipServer server = EthipServer.builder()
        .anomalyReports(true)
        .bindAddress(new InetSocketAddress("192.0.2.20", 44818))
        .identity(new DeviceIdentity(vendorId, 12, 1, 1, 0, 0, serialNumber, "My device", 3))
        .tags(tags)
        .build();
server.start();
```

Clients can read the tag. A write is refused until a `WritePolicy` allows it.
[First server](docs/tutorials/first-server.md) explains each line. With `anomalyReports(true)`, a client that does not
follow the protocol gives a log line that you can paste into an issue: see
[report a protocol anomaly](docs/how-to/report-a-protocol-anomaly.md).

## Documentation

| You want to | Read |
|---|---|
| Start from zero | [First server](docs/tutorials/first-server.md) |
| Serve tags and allow writes | [Tags](docs/how-to/serve-tags.md) |
| Accept cyclic I/O | [I/O](docs/how-to/serve-io.md) |
| Limit who can connect and what they can do | [Restrict access](docs/how-to/restrict-access.md) |
| Solve a problem | [Troubleshooting](docs/how-to/troubleshoot.md) |
| Check a device or library | [Compatibility](docs/reference/compatibility.md) |
| See every public class and method | [Javadoc](https://maven.monindo.com/com/monindo/protocol/ethip-server/0.2.0/javadoc/index.html) |
| See every page | [Documentation](docs/README.md) |
| See what changed in each version | [Changelog](CHANGELOG.md) |

## Tested with

The server was tested in containers on an isolated network, against unmodified third-party projects.
No physical controller was tested.

- Clients: pycomm3 1.2.16, pylogix 1.1.7, libplctag 2.7.2, node-ethernet-ip 2.0.0, go-ethernet-ip (loki-os), eip-rs
  (rseip) 0.3.1, etherip (ORNL) 1.0, EIPScanner 1.3.0 and EEIP.NET 1.6.0.
- I/O scanners: EIPScanner 1.3.0, EEIP.NET 1.6.0, go-ethernetip (otfabric) 0.19.0 and enip (cB-Sigma) 0.2.1.

The results are in the [compatibility matrix](docs/reference/compatibility.md).

## Build

To build the library from the sources, you need JDK 21 or later and Maven 3.9 or later. Clone `ethip-java-common`,
`ethip-java-client` and `ethip-java-server` into the same parent directory. Build them in that order. In each
repository, run:

```bash
mvn -B install
```

## Security

EtherNet/IP has no authentication and no encryption, and this library does not implement CIP Security. The server
refuses every write, reset and exclusive owner until the application allows it, and every table and queue has a bound.
Put your devices in a protected network zone, and do not expose ports 44818 and 2222 to an office network or to the
Internet. The project does not claim IEC 62443 compliance or certification.

To report a vulnerability, read [SECURITY.md](SECURITY.md). To report a bug or ask for a feature, read
[CONTRIBUTING.md](CONTRIBUTING.md).

## SBOM and signatures

Each release in the Maven repository has an SBOM, in the CycloneDX format. It lists the library and its dependencies,
with their versions and licences. Read the
[SBOM of the latest release](https://maven.monindo.com/com/monindo/protocol/ethip-server/0.2.0/ethip-server-0.2.0-cyclonedx.json).

Monindo signs each file of a release with its release key. The signature of a file is the file with `.asc` added to
its name, in the same folder. The release key:

- User ID: `Monindo <dev@monindo.com>`
- Fingerprint: `9B89 50E0 AE27 1249 B236  D753 7F60 8781 D422 5E28`

To verify the jar of the latest release, download the jar and its signature, get the key from a key server, then
verify the signature:

```bash
URL=https://maven.monindo.com/com/monindo/protocol/ethip-server/0.2.0
curl -fsSLO "$URL/ethip-server-0.2.0.jar"
curl -fsSLO "$URL/ethip-server-0.2.0.jar.asc"
gpg --keyserver hkps://keys.openpgp.org --recv-keys 9B8950E0AE271249B236D7537F608781D4225E28
gpg --verify ethip-server-0.2.0.jar.asc ethip-server-0.2.0.jar
```

gpg must print `Good signature from "Monindo <dev@monindo.com>"`. If it warns that the key is not certified, make
sure that the fingerprint that it prints is the fingerprint above.

## Monindo protocol libraries

Monindo publishes open-source Java libraries and command-line tools for building and industrial automation protocols.
They share one design: Java 21 or later, no third-party runtime dependency in the core libraries, network writes
refused by a server until the application allows them, and tests against independent third-party implementations.

| Protocol | Shared layer | Client | Server | Command line | Other |
|---|---|---|---|---|---|
| BACnet | [bacnet-java-common](https://github.com/monindo/bacnet-java-common) | [bacnet-java-client](https://github.com/monindo/bacnet-java-client) | [bacnet-java-server](https://github.com/monindo/bacnet-java-server) | [bacnet-cli](https://github.com/monindo/bacnet-cli) (`bacnet`) | |
| EtherNet/IP and CIP | [ethip-java-common](https://github.com/monindo/ethip-java-common) | [ethip-java-client](https://github.com/monindo/ethip-java-client) | [ethip-java-server](https://github.com/monindo/ethip-java-server) | [ethip-cli](https://github.com/monindo/ethip-cli) (`ethip`) | |
| Modbus | [modbus-java-common](https://github.com/monindo/modbus-java-common) | [modbus-java-client](https://github.com/monindo/modbus-java-client) | [modbus-java-server](https://github.com/monindo/modbus-java-server) | [modbus-cli](https://github.com/monindo/modbus-cli) (`modbus`) | [modbus-java-serial](https://github.com/monindo/modbus-java-serial) (serial ports) |
| S7comm | [s7comm-java-common](https://github.com/monindo/s7comm-java-common) | [s7comm-java-client](https://github.com/monindo/s7comm-java-client) | [s7comm-java-server](https://github.com/monindo/s7comm-java-server) | [s7comm-cli](https://github.com/monindo/s7comm-cli) (`s7`) | |

## Licence

AGPL-3.0-only. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

EtherNet/IP and CIP are trademarks of ODVA, Inc. This project is not affiliated with or endorsed by ODVA and claims
no conformance.
