# Compatibility

Reference. The third-party clients and scanners that ethip-java-server 0.1.0 was tested against, on 2026-12-14.

## Test conditions

- Each client runs unmodified, in a container, on an isolated network. The server runs in another container.
- The clients and scanners are software implementations. No physical controller was tested.
- A library that is not a complete program runs through a small test program that uses its public API.
- A test is one complete exchange, for example a discovery, a read, or an open and a close. A test is not counted when
  the client does not offer the function.
- The test used the development code of version 0.1.0.
  Program-scope tags came after this test. They are not in these results.
- For the tests, the server allows writes. By default, it refuses every write.

Result of the run: 76 tests. 67 pass. 9 meet a known deviation or limit of the client, which the notes describe.

## Explicit messaging

| Client | Tests passed | Discovery | Attributes | Class 3 | Logix tags |
|---|---|---|---|---|---|
| pycomm3 1.2.16 (1) | 9 of 10 | Yes | Yes | – | Partial |
| pylogix 1.1.7 | 6 of 6 | Yes | – | – | Yes |
| libplctag 2.7.2 (2) | 6 of 9 | – | No | – | Yes |
| node-ethernet-ip 2.0.0 (3) | 5 of 7 | Yes | – | – | Partial |
| go-ethernet-ip (loki-os, 535f797) (4) | 6 of 8 | Yes | Yes | – | Partial |
| eip-rs (rseip) 0.3.1 | 10 of 10 | Yes | Yes | – | Yes |
| etherip (ORNL) 1.0 (4) | 9 of 10 | Yes | Yes | – | Partial |
| EIPScanner 1.3.0 | 4 of 4 | Yes | Yes | – | – |
| EEIP.NET 1.6.0 | 3 of 3 | – | Yes | – | – |

1. To write tags, set [`ignoreDataAfterTagWrite`](configuration.md): this client sends extra octets after the values.
2. Attribute requests fail: this client announces a route path and sends none.
3. Some tag reads fail in this client, also against other servers. This client always writes with the type of the tag, so the check of a wrong type cannot pass.
4. Some tag reads fail in this client, also against other servers.

## Cyclic I/O (class 1)

| Scanner | Tests passed | Unicast | Multicast | Large |
|---|---|---|---|---|
| EIPScanner 1.3.0 | 2 of 2 | Yes | – | Yes |
| EEIP.NET 1.6.0 | 3 of 3 | Yes | Yes | Yes |
| go-ethernetip (otfabric) 0.19.0 | 3 of 3 | Yes | Yes | Yes |
| enip (cB-Sigma) 0.2.1 (1) | 1 of 1 | Yes | – | – |

1. This scanner sends no Forward_Close. The I/O runs, and the server ends the connection when its timeout expires.

| Value | Meaning |
|---|---|
| Tests passed | The tests that pass, out of the tests counted |
| Yes | Every tested operation works |
| Partial | Some tested operations work. The note gives the cause |
| No | The tested operations fail. The note gives the cause |
| – | The client does not offer it, or it was not tested |

These projects are independent of this one. The versions are the tested ones.
