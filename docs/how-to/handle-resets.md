# Handle resets

How-to guide. Let a client restart your application with the Identity Reset service.

## Allow it

A reset is refused by default. Allow it only if a restart is safe for your equipment.

```java
WritePolicy policy = WritePolicy.builder().allowReset().build();
```

## Act on it

The server answers success and calls your code. It does not restart anything by itself.

```java
EthipServer.Builder builder = EthipServer.builder()
        .anomalyReports(true)
        .bindAddress(bind)
        .identity(identity)
        .policy(policy)
        .onReset(() -> System.out.println("reset asked"));
```

Do the restart in `onReset`, after the reply left the server. Only reset type 0 is accepted. Another type gets
status `0x03`.

## When it is refused

The server answers status `0x0F` and reports `SECURITY_REFUSED` with the name of the setting.
