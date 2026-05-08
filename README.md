# Parallel File Downloader

A Kotlin CLI/library that downloads a file from an HTTP server in parallel chunks
using HTTP `Range` requests. Built around coroutines, a work-stealing channel,
and OkHttp.

---


## Features

- **Parallel chunk download** over a `Channel`-based work queue. N workers pull
  the next available range from a shared queue, so a slow chunk does not block
  the others.
- **Auto-planning** of chunk size and worker count based on `Content-Length`
  (`DownloadPlanner`), with manual override via CLI args.
- **Cooperative coroutine cancellation** — `HttpClient.getRange` is a
  `Flow<ByteArray>` whose producer is paired with a watchdog coroutine. When the
  collector cancels (sibling-worker failure, SIGINT), the watchdog calls
  `okhttp3.Call.cancel()`, which closes the underlying socket; the blocking
  `SocketInputStream.read()` then throws within milliseconds. No need to wait
  for the per-call timeout.
- **Per-attempt timeout** wired to OkHttp's `Call.timeout()` — upper bound for
  stalled servers when no parent cancel is pending.
- **SIGINT (Ctrl+C) shutdown** via a JVM shutdown hook that cancels the root
  coroutine job; the same cancel-call-socket chain unblocks workers, so the
  CLI exits within ~100 ms with code 130 instead of holding open connections
  until OkHttp's timeout fires.
- **Retry policy** with exponential backoff. Propagates `CancellationException`
  (including `TimeoutCancellationException`, which extends it) to respect
  structured concurrency — no wasted retries during in-flight cancel.
- **Length-bounded writes** — chunks are buffered fully in memory before being
  written to the file via positional `FileChannel.write()`, so concurrent
  writers to disjoint ranges never need a global lock.
- **Curl-style progress UI** rendered to stderr with carriage-return updates,
  plus a final summary (avg speed, chunks, workers, elapsed time).
- **Plain-language error messages** — `friendlyError` maps `UnknownHostException`,
  `ConnectException`, `SocketTimeoutException`, `SSLException`, `EOFException`,
  and `unexpected end of stream` IOException to one-line, jargon-free text.
  No raw Java class names in user output. Stack traces only with `-v`.
- **`-v` / `--verbose`** flag emits structured events (HEAD, retries, chunk
  lifecycle) on their own lines, plus a full stack trace on failure.
- **Clean JVM exit** — explicitly closes OkHttp's dispatcher and connection
  pool so non-daemon threads do not keep the process alive past `main`.

---

## Quick start

### 1. Run a local HTTP server

```bash
mkdir -p /tmp/serve
dd if=/dev/urandom of=/tmp/serve/test.bin bs=1M count=50

docker run --rm -p 8080:80 \
  -v /tmp/serve:/usr/local/apache2/htdocs/ \
  httpd:latest
```

### 2. Run the downloader

```bash
# defaults (parallelism and chunk size auto-planned)
mvn -q exec:java -Dexec.args="http://localhost:8080/test.bin /tmp/out.bin"

# explicit parallelism (8 workers) and chunk size (1 MiB), with verbose event logging
mvn -q exec:java -Dexec.args="-v -w 8 -c 1048576 http://localhost:8080/test.bin /tmp/out.bin"
```

### 3. Verify the result

```bash
cmp /tmp/serve/test.bin /tmp/out.bin && echo "OK: byte-identical"
```

### CLI usage

```
downloader [-v|--verbose] [-w|--workers <N>] [-c|--chunk-size <bytes>] <url> <destination>
```

| Argument                      | Kind       | Required | Default   |
|-------------------------------|------------|----------|-----------|
| `<url>`                       | positional | yes      | —         |
| `<destination>`               | positional | yes      | —         |
| `-w`, `--workers <N>`         | option     | no       | auto-plan |
| `-c`, `--chunk-size <bytes>`  | option     | no       | auto-plan |
| `-v`, `--verbose`             | flag       | no       | off       |

Flags and options may appear in any order, before or after the positional
arguments. `-w` / `-c` each require a value as the next token (`-w 8`,
`-c 1048576`). Auto-planning picks reasonable values from `Content-Length`
so small files don't over-fragment and large files saturate available
bandwidth.

#### Exit codes

| Code  | Meaning                                                    |
|-------|------------------------------------------------------------|
| `0`   | Download completed successfully                            |
| `1`   | CLI argument parse error (prints the offending message)    |
| `2`   | Download failed (HTTP, I/O, TLS, etc. — see error message) |
| `130` | Cancelled via `SIGINT` (Ctrl+C); exits within ~100 ms      |

## Main commands

| Goal                       | Command                                |
|----------------------------|----------------------------------------|
| Compile only               | `mvn -q -DskipTests compile`           |
| Run all tests              | `mvn -q test`                          |
| Run a single test class    | `mvn -q test -Dtest=ChunkSplitterTest` |
| Lint check (ktlint)        | `mvn -q verify`                        |
| Auto-format Kotlin sources | `mvn -q exec:exec@ktlint-format`       |
| Run the CLI                | `mvn -q exec:java -Dexec.args="..."`   |
| Clean build artifacts      | `mvn -q clean`                         |
| Full clean rebuild + tests | `mvn -q clean test`                    |

`mvn verify` runs ktlint via `exec-maven-plugin` (id `ktlint-check`) bound to
the `verify` phase, so CI fails on style violations.

---


### Architecture

`Cli` parses args and constructs a `Downloader` with an `OkHttpHttpClient` and
a `Listener` (curl-style progress renderer). `Downloader.download(task)` issues a HEAD, splits the
content length into `ByteRange`s, fills an unbounded `Channel<ByteRange>`,
launches N worker coroutines on `Dispatchers.IO`, and runs a 100 ms ticker
that emits progress events. Each worker pulls ranges from the channel and
hands them to `ChunkDownloader`, which collects `http.getRange(...)` (a
`Flow<ByteArray>`) into a sized `ByteArray` and calls `sink.writeAt(...)`,
all wrapped in `RetryPolicy.execute { ... }`. `ChunkFileSink` writes via
`FileChannel.write(buffer, position)` — positional writes are thread-safe,
so disjoint chunks don't need a lock.

`OkHttpHttpClient.getRange` returns a `channelFlow` whose body launches a
sibling watchdog coroutine that suspends in `awaitCancellation()` and then
calls `Call.cancel()` from its `finally` block. When the collector cancels,
the watchdog runs immediately, closes the socket, and the body's blocking
`stream.read` throws — converted to a `CancellationException` via
`coroutineContext.ensureActive()` so `RetryPolicy` and structured concurrency
see the right cause. `Cli.main` registers a JVM shutdown hook that does
`rootJob.cancel(...)` followed by `runBlocking { rootJob.join() }`, so SIGINT
flows through the same path; the main thread skips `exitProcess` on the
SIGINT branch because `Runtime.exit` blocks indefinitely once a shutdown
sequence has begun.

---

## Tests

Run with `mvn -q test`.


---

## Contact

- Telegram: [@mikhailfadin](https://t.me/mikhailfadin)
- Email: <fadin.edu@gmail.com>
