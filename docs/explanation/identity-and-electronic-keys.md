# Identity and electronic keys

Explanation. How a device says who it is, and how a controller checks it.

## The identity

| Field | Set by | Meaning |
|---|---|---|
| vendor id | ODVA | who made the device |
| device type | the CIP profile | what kind of device |
| product code | the maker | which product |
| revision | the maker | major: not compatible; minor: compatible changes |
| serial number | the maker | which unit |
| product name | the maker | text for people |

An **EDS file** (Electronic Data Sheet) of a product holds the same values. Engineering tools read it to know the
connection points and sizes of a device. The server does not read or write EDS files.

## Electronic keys

A controller project names a device. When it opens a connection, it can put an **electronic key** in the request: the
vendor id, the device type, the product code and the revision that it expects. A field with 0 accepts every value.

The server compares the key with `identity(...)`. By default, it refuses a key that does not match. This protects the
equipment: the controller was set up for another product, and its output data can mean something else.

## The compatibility bit

A revision can carry a *compatible* bit. It asks the device to accept when it can stand in for that revision: same
major, and a minor that is not older. See [configuration](../reference/configuration.md#electronic-keys) for the exact
rules of each `KeyCheck` value.

## Choose your values

- Use your own vendor id. Do not copy the identity of a product of another maker.
- Raise the major revision when you change the meaning of an assembly. Raise the minor revision for a compatible
  change.
- When a key is refused, fix the identity or the project. Use `keyCheck` only when you can do neither.

A key is a check against mistakes. It is not security: anyone can copy it.
