# mm7-interface

Send MMS messages to an operator's MMSC over the 3GPP **MM7** interface (SOAP over HTTP, TS 23.140),
and receive the delivery reports, read replies and incoming messages it sends back.

You can use it as a **command-line tool** or as a **Java library**.

## Requirements

- Java 17 or newer (a JDK, to build)

Maven is not required: the included `./mvnw` script downloads it.

## Build

```sh
./mvnw verify          # compile, run the tests and build target/mm7-interface.jar
```

The jar needs the `target/lib/` folder next to it. Copy both if you move it.

## Command line

```sh
cp config.example.properties config.properties    # then fill in mmsc-url, vasp-id, …
export MM7_MMSC_PASSWORD='secret'                 # keep the password out of the file

# Send a text with a picture
java -jar target/mm7-interface.jar submit --to 447700900123 \
    --subject "Hello" --text "A message from me" --attach samples/sample4.jpg

# See exactly what would be sent, without sending it
java -jar target/mm7-interface.jar submit --to 447700900123 --text "Hi" --dry-run

# Receive delivery reports and read replies (point the MMSC at http://<this host>:3812/)
java -jar target/mm7-interface.jar listen --port 3812
```

Run `java -jar target/mm7-interface.jar --help` for all options. Add `--verbose` to log the SOAP traffic.

`submit` exits with `0` if the MMSC accepted the message, `1` if it was rejected or could not be reached,
and `2` for a usage error.

### Settings

Settings are read from `config.properties` in the current folder, or from the file given with `--config`.
[`config.example.properties`](config.example.properties) lists every setting. `config.properties` is git-ignored.

Any setting can be overridden with an environment variable: `MM7_` followed by the key in upper case with `-`
replaced by `_`. For example, `MM7_MMSC_PASSWORD` overrides `mmsc-password`, and `MM7_MMSC_URL` overrides
`mmsc-url`.

| Setting | Meaning |
|---|---|
| `mmsc-url` | MM7 endpoint of the MMSC (required to send) |
| `mmsc-username`, `mmsc-password` | HTTP basic authentication |
| `vasp-id`, `vas-id` | Your VASP/VAS identifiers, as given by the operator |
| `sender-address` | Number or e-mail address the message comes from |
| `access-number` | Operator-specific `AccessNumber` element (not in the 3GPP schema) |
| `service-code`, `charged-party`, `charged-party-id` | Billing fields |
| `delivery-report`, `read-reply` | Ask for delivery reports and read replies (default `true`) |
| `mm7-namespace`, `mm7-version` | MM7 schema version (default REL-6-MM7-1-0 / 6.3.0) |
| `timeout-seconds` | Connect and request timeout (default 30) |
| `recipient`, `subject` | Defaults for `submit` when `--to` / `--subject` are not given |
| `listen-port` | Default port for `listen` (default 3812) |

## Library

```java
Mm7Client client = new Mm7Client(Mm7Config.builder(URI.create("https://mmsc.example.com/mm7"))
        .credentials("bulkmms", System.getenv("MM7_MMSC_PASSWORD"))
        .vaspId("4000")
        .senderAddress("4000")
        .build());

SubmitResult result = client.submit(MmsMessage.builder()
        .to("447700900123")
        .subject("Hello")
        .text("A message from me")
        .attach(Attachment.fromFile(Path.of("picture.jpg")))
        .build());

if (result.isSuccess()) {
    System.out.println("Accepted, message ID " + result.messageId());
} else {
    System.out.println("Rejected: " + result.statusCode() + " " + result.statusText());
}
```

`Mm7Config.fromProperties(properties)` builds a config from the same keys the command line uses.
A client is thread-safe: create one per MMSC and reuse it. `submit` throws `Mm7Exception` if the MMSC cannot be
reached or does not answer with valid MM7. An MM7 error status is not an exception: check `isSuccess()`.

To receive reports:

```java
try (Mm7Listener listener = Mm7Listener.start(new InetSocketAddress(3812), request -> {
    // request.type() is e.g. "DeliveryReportReq"; request.fields() holds "MessageID", "MMStatus", …
})) {
    ...
}
```

Each request is acknowledged with status 1000 after the handler returns. If the handler throws, the MMSC gets a
fault with status 3000, so it can retry.

## How messages are sent

The client builds a `SubmitReq` in the configured MM7 namespace, with a `TransactionID` header. The text and media
go into a single `multipart/mixed` attachment, which the `<Content href="cid:…">` element points to. The whole
request is posted as `multipart/related` (SOAP with attachments). Content types are worked out from file
extensions (`.jpg` → `image/jpeg`, `.mp3` → `audio/mpeg`, `.3gp` → `video/3gpp`, …).

The `samples/` folder has a few media files for trying it out.

## License

[Apache License 2.0](LICENSE)
