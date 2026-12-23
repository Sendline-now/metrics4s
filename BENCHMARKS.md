# Benchmarks

[← back to the README](README.md)

What `metrics4s` costs on the hot path of a service next to the Prometheus Java client, Micrometer and OpenTelemetry, what
a scrape costs, which way of declaring labels is the fastest, and what each runtime adds. Every number here is the time
or the memory of **one operation, so lower is better**.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="benchmarks/charts/record-dark.svg">
  <img src="benchmarks/charts/record-light.svg" width="480" alt="Counting a request with two labels takes metrics4s 10.2 ns, the Prometheus client 7.78 ns, Micrometer 21.2 ns and OpenTelemetry 14.0 ns. Recording one HTTP request takes metrics4s 73.9 ns, the Prometheus client 69.1 ns, Micrometer 119 ns and OpenTelemetry 83.8 ns">
</picture>

* **Counting a request with two labels takes 10 ns** with `metrics4s`, 8 ns with the Prometheus client, 14 ns with
  OpenTelemetry and 21 ns with Micrometer.
* **`metrics4s` allocates nothing on any update.** The others allocate 32 to 168 bytes on every update with labels, and
  up to 285 bytes on an HTTP request.
* **A whole HTTP request takes 74 ns**, so a millisecond of one core records more than 13,000 of them. The Prometheus
  client takes 69 ns, OpenTelemetry 84 ns and Micrometer 119 ns.
* **The Prometheus client is the fastest on one thread**, 2 to 5 ns ahead of `metrics4s`. A scrape costs both the same,
  because `metrics4s` keeps its series in the client's registry.

On this page:

* [metrics4s next to the Prometheus client, Micrometer and OpenTelemetry](#metrics4s-next-to-the-prometheus-client-micrometer-and-opentelemetry)
* [Labels](#labels)
* [Choosing a runtime](#choosing-a-runtime)
* [Getting the most out of metrics4s](#getting-the-most-out-of-metrics4s)
* [How it was measured](#how-it-was-measured)

## metrics4s next to the Prometheus client, Micrometer and OpenTelemetry

There is no server here. The work is what a service does on every request, and what Prometheus asks of it on every
scrape. Each library records the same metrics, with the same names, label names, label values and buckets:

* `jobs`, a counter without labels;
* `requests`, a counter with the labels `method` and `outcome`;
* `request_duration_seconds`, a histogram with the same two labels and twelve buckets from 5 ms to 30 s
  (`Buckets.Normal`);
* `queue_depth`, a gauge without labels;
* one HTTP request, as a server integration records it: the in-flight gauge up and down, the request counted by route
  and status class, and its time observed by route. The service has 100 routes.

Each library is set up the way its documentation recommends:

* **`metrics4s`** registers the definitions with `PrometheusMetrics` and updates the `unsafe` side of each instrument,
  which is what every `F` wraps. The labels are enum cases in a named tuple. The HTTP request goes through the
  recorder of `HttpServerMetrics`, which every HTTP integration uses. What a runtime adds is in
  [Choosing a runtime](#choosing-a-runtime).
* **The Prometheus Java client** 1.10.0, the library `metrics4s` writes to, calls `labelValues(...)` on every update.
  Its histograms are classic histograms with the same bounds.
* **Micrometer** 1.18.1 with its Prometheus registry. Tags are given on every update through the `MeterProvider` of
  `Counter.builder(...).withRegistry(registry)`. The histogram is a `Timer` whose service level objectives are the same
  bounds. The gauge reads an `AtomicLong` that the code sets, because that is how a Micrometer gauge works.
* **OpenTelemetry** SDK 1.69.1 with its Prometheus exporter 1.69.1-alpha. Attributes are built with `Attributes.of` on
  every update. Histograms take the bounds as explicit bucket boundaries, the gauge is a synchronous `DoubleGauge`,
  and the in-flight count is an `UpDownCounter`.

To keep the comparison fair:

* **Every library gets its labels on the call**, as strings or, for `metrics4s`, as enum cases. None keeps a series in a
  field, except Micrometer's gauge. [Labels](#labels) shows what keeping a series in a field saves.
* **Exemplars are off everywhere.** There are no traces to link to. The Prometheus client runs with
  `io.prometheus.metrics.exemplars_enabled=false`, OpenTelemetry with `ExemplarFilter.alwaysOff()`, and Micrometer has
  none by default. Otherwise the Prometheus client, and so `metrics4s`, would look up the current OpenTelemetry span on
  every update, because the OpenTelemetry API is on the classpath of this benchmark.
* **Each benchmark first checks every library.** It records every operation once, scrapes the library's own registry
  and fails if a series is missing, has other labels or has no value.

### One thread

Time:

<!-- report:record-time -->
| Operation | **metrics4s** | Prometheus client | Micrometer | OpenTelemetry |
| --- | ---: | ---: | ---: | ---: |
| Count, no labels | 6.82 ns | 5.61 ns | 6.78 ns | 5.60 ns |
| Count with two labels | 10.2 ns | 7.78 ns | 21.2 ns | 14.0 ns |
| Observe a histogram with two labels | 25.2 ns | 20.2 ns | 65.1 ns | 20.8 ns |
| Set a gauge | 4.46 ns | 4.36 ns | 5.33 ns | 4.55 ns |
| Record one HTTP request | 73.9 ns | 69.1 ns | 119 ns | 83.8 ns |
<!-- /report -->

Memory allocated in the JVM:

<!-- report:record-memory -->
| Operation | **metrics4s** | Prometheus client | Micrometer | OpenTelemetry |
| --- | ---: | ---: | ---: | ---: |
| Count, no labels | 0 B | 0 B | 0 B | 0 B |
| Count with two labels | 0 B | 48 B | 168 B | 32 B |
| Observe a histogram with two labels | 0 B | 48 B | 136 B | 32 B |
| Set a gauge | 0 B | 0 B | 0 B | 0 B |
| Record one HTTP request | 0 B | 96 B | 285 B | 88 B |
<!-- /report -->

### Eight threads on the same series

Eight threads update the same series at once, as on the busiest endpoint of a service. The time is that of one update
on one thread.

Time:

<!-- report:contention-time -->
| Operation | **metrics4s** | Prometheus client | Micrometer | OpenTelemetry |
| --- | ---: | ---: | ---: | ---: |
| Count with two labels | 12.6 ns | 12.3 ns | 41.2 ns | 16.9 ns |
| Observe a histogram with two labels | 72.2 ns | 69.2 ns | 434 ns | 60.2 ns |
<!-- /report -->

Memory allocated in the JVM:

<!-- report:contention-memory -->
| Operation | **metrics4s** | Prometheus client | Micrometer | OpenTelemetry |
| --- | ---: | ---: | ---: | ---: |
| Count with two labels | 0 B | 48 B | 168 B | 32 B |
| Observe a histogram with two labels | 0 B | 48 B | 136 B | 32 B |
<!-- /report -->

### Scraping

A scrape writes every series in the Prometheus text format. Two registries: 1,000 counter series (200 routes and five
status classes) and 200 histograms (200 routes, twelve buckets each, 15 lines per histogram). "Text" is the size of
what Prometheus receives.

<!-- report:scrape -->
| Library | 1,000 counters: time | 1,000 counters: memory | 1,000 counters: text | 200 histograms: time | 200 histograms: memory | 200 histograms: text |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| **metrics4s** | 436 µs | 930 KB | 64.5 KB | 691 µs | 1.32 MB | 225 KB |
| Prometheus client | 439 µs | 929 KB | 64.5 KB | 694 µs | 1.32 MB | 225 KB |
| Micrometer | 366 µs | 378 KB | 64.5 KB | 723 µs | 1.44 MB | 238 KB |
| OpenTelemetry | 706 µs | 1.98 MB | 104 KB | 980 µs | 2.24 MB | 342 KB |
<!-- /report -->

* **`metrics4s` keeps its series in the Prometheus client's registry**, so a scrape is the client's own work. Its row and
  the Prometheus client's row measure the same code; read a difference between them as noise.
* **All four write the text with the Prometheus client's writer.** The difference is in how each one first collects its
  values into snapshots.
* **The text is not the same size.** OpenTelemetry adds `otel_scope_name` and the other scope labels to every series,
  and a `target_info` series. Micrometer adds a `_max` gauge to every timer.

### What to take from it

* **An update of an enum label is an array read.** For a label whose values are all known, `metrics4s` creates every
  series once, at registration, into an array indexed by the combination of the label values. The Prometheus client
  builds a varargs array and looks the series up in a concurrent map on every call. Micrometer and OpenTelemetry look
  their tags and attributes up in a map too. Counting with two labels, `metrics4s` is 4 ns faster than OpenTelemetry and
  11 ns faster than Micrometer, and 2.4 ns slower than the Prometheus client. What it saves is the memory: none against
  48 bytes per call.
* **A whole HTTP request is two hash lookups and four updates.** The recorder finds the route by its template, then the
  series it prepared for that route. It takes 74 ns, 5 ns more than the Prometheus client by hand, 10 ns less than
  OpenTelemetry and 45 ns less than Micrometer.
* **Eight threads on one series** cost `metrics4s`, the Prometheus client and OpenTelemetry about the same, 12 to 17 ns
  for a count and 60 to 72 ns for a histogram, three times what one thread pays for a histogram. Micrometer slows down
  the most: 41 ns for a count, and 434 ns for a histogram, six to seven times as long as the others.
* **Where `metrics4s` does not win:** the Prometheus client is 1 to 5 ns faster on every update with labels on one
  thread. OpenTelemetry is 4 ns faster on a histogram on one thread and 12 ns faster with eight threads. On a scrape
  `metrics4s` and the Prometheus client are the same code, and Micrometer writes 1,000 counters 16% faster than both,
  with less than half the memory.

## Labels

How the labels are declared decides what an update costs. The same counter, updated from one thread:

<!-- report:labels -->
| Labels | Time | Memory |
| --- | ---: | ---: |
| One label from an enum | 6.97 ns | 0 B |
| Two labels from enums, in a named tuple | 7.85 ns | 24 B |
| The same two labels in a case class | 6.93 ns | 0 B |
| The same two labels with pre-creation turned off | 17.5 ns | 64 B |
| One label listed at startup, 100 values | 11.6 ns | 16 B |
| One bounded label | 7.02 ns | 16 B |
| For reference: a Prometheus client series kept in a field | 5.65 ns | 0 B |
<!-- /report -->

* **One label from an enum** and **two labels from enums** are an index into the array of pre-created series. Derive
  `LabelValue` for the enum, or list its cases with `LabelValue.enumerated`. See [Labels](docs/labels.md).
* **A named tuple and a case class** are two ways to write the same labels. They cost about the same, 7 to 8 ns. Here
  the named tuple allocated 24 bytes that the JIT did not remove, while in the comparison above the same update
  allocates nothing.
* **Pre-creation turned off** keeps the same enums but finds the series in a map keyed by the rendered values. It is
  what `PreCreation.Never` gives, and `PreCreation.WithinLimit` once the domain is larger than `preCreateLimit`.
* **A label listed at startup**, such as tenants read from the configuration, has no ordinal. `metrics4s` finds its
  position in a hash map, then reads the array.
* **A bounded label** renders its value to a string and looks the series up by it, as the Prometheus client does.
* **The last row is a floor, not an option.** It is a series of the Prometheus client kept in a field and incremented,
  with no label handling at all.

A gauge with a bounded label and 1,000 series, updated all at once:

<!-- report:snapshot -->
| Update | Time | Memory |
| --- | ---: | ---: |
| `replace` with a map of 1,000 values | 84.2 µs | 210 KB |
| `set` for each of the 1,000 values | 17.4 µs | 24.0 KB |
<!-- /report -->

`replace` also removes the series that are no longer in the map, which a loop of `set` does not. That costs it five
times the time and nine times the memory of the loop: 84 µs against 17 µs for 1,000 values, once per read of the
source.

## Choosing a runtime

The API is the same on all four, so this is a choice between effect systems, not between features. Each runtime runs
1,000 calls chained with `flatMap` in one run, and the time and the memory are those of one call:

* **The effect alone** is `F.delay(1)`. It is what the runtime costs without any metrics.
* **Count with two labels** is `counter.inc((method = ..., outcome = ...))`.
* **Time the effect into a histogram** is `histogram.timed(labels)(F.delay(1))`: two reads of the clock and one
  observation around the effect.

The difference between a row and the first row is what `metrics4s` adds on that runtime.

Time:

<!-- report:runtimes-time -->
| Per call | cats-effect | ZIO | rapid | Kyo |
| --- | ---: | ---: | ---: | ---: |
| The effect alone | 38.4 ns | 14.6 ns | 7.66 ns | 89.8 ns |
| Count with two labels | 43.8 ns | 23.0 ns | 16.2 ns | 95.8 ns |
| Time the effect into a histogram | 176 ns | 202 ns | 123 ns | 549 ns |
<!-- /report -->

Memory allocated in the JVM:

<!-- report:runtimes-memory -->
| Per call | cats-effect | ZIO | rapid | Kyo |
| --- | ---: | ---: | ---: | ---: |
| The effect alone | 73 B | 160 B | 73 B | 126 B |
| Count with two labels | 121 B | 208 B | 121 B | 174 B |
| Time the effect into a histogram | 601 B | 1.28 KB | 714 B | 1.13 KB |
<!-- /report -->

* **A count adds 5 to 9 ns to the effect on every runtime.** The rest of the row is the runtime: rapid is the cheapest at
  8 ns for the effect alone, then ZIO at 15 ns, cats-effect at 38 ns and Kyo at 90 ns.
* **`timed` adds 115 to 190 ns on rapid, cats-effect and ZIO, and 460 ns on Kyo.** Most of it is two reads of the
  runtime's clock and the step that catches a failure. Before 2.1.1, `timed` went through a finalizer, and on Kyo that
  opened a scope on every call: 23 µs and 17 KB. It now records through `attempt`, as `timedBy` does.
* Next to a request that takes milliseconds, none of these differences matters.

### metrics4s and ZIO's own metrics

ZIO has metrics in its core. Here `Metric.counter("requests").tagged(...)` counts with the same two labels, given on
every call, and `Metric.timer` with the same bounds times the effect through `trackDuration`:

<!-- report:zio-metrics -->
| Per call | **metrics4s**: time | ZIO metrics: time | **metrics4s**: memory | ZIO metrics: memory |
| --- | ---: | ---: | ---: | ---: |
| The effect alone | 14.6 ns | 11.8 ns | 160 B | 144 B |
| Count with two labels | 23.0 ns | 123 ns | 208 B | 736 B |
| Time the effect into a histogram | 202 ns | 325 ns | 1.28 KB | 1.64 KB |
<!-- /report -->

Counting with `metrics4s` costs a fifth of ZIO's own counter, 23 against 123 ns and 208 against 736 bytes, because
ZIO builds the tagged metric key on every call. Timing costs 202 against 325 ns.

ZIO's metrics reach Prometheus through `zio-metrics-connectors`, which publishes them on an interval. Their scrape is
not compared here.

### timed and timing by hand

On cats-effect, the alternative to `timed` is to write it out with the Prometheus client:
`IO.delay(1).timed.flatMap((elapsed, value) => IO.delay(histogram.labelValues(...).observe(...)).as(value))`, and
`IO.delay(counter.labelValues(...).inc())` to count:

<!-- report:cats-by-hand -->
| Per call | **metrics4s**: time | Prometheus client by hand: time | **metrics4s**: memory | Prometheus client by hand: memory |
| --- | ---: | ---: | ---: | ---: |
| The effect alone | 38.4 ns | 34.6 ns | 73 B | 73 B |
| Count with two labels | 43.8 ns | 44.0 ns | 121 B | 137 B |
| Time the effect into a histogram | 176 ns | 175 ns | 601 B | 609 B |
<!-- /report -->

`timed` also records an effect that fails, and leaves out one that is canceled. That costs nothing measurable: 176
against 175 ns, and slightly less memory than the version by hand.

These are calls one at a time, on one fiber. They say nothing about how a runtime schedules thousands of fibers.

## Getting the most out of metrics4s

* **Give a label a closed set of values.** Derive `LabelValue` for an enum, or list the values at startup with
  `LabelValue.enumerated`. Every series is then created at registration, and an update looks nothing up.
* **Leave pre-creation on.** It is on by default for domains of up to 10,000 series (`MetricsConfig.preCreateLimit`).
  `PreCreation.WithinLimit` keeps it for as long as the domain fits.
* **Use a bounded label only for values you cannot list.** It costs what the Prometheus client costs, plus rendering
  the value.
* **Use the HTTP recorders** of `metrics4s-http4s`, `metrics4s-tapir` and `metrics4s-sttp` rather than four updates by
  hand. When the routes fit within the pre-creation limit, they prepare the series of every route at registration.
* **Use `replace` for a gauge whose series come and go**, such as a size per tenant read on a schedule.

## How it was measured

Measured with [JMH](https://github.com/openjdk/jmh) on December 18, 2026. The code is in
[benchmarks](benchmarks/src/main/scala/metrics4s/benchmarks): `RecordBenchmark` and `ScrapeBenchmark` for the
libraries, `LabelsBenchmark` for the labels and `RuntimeBenchmark` for the runtimes.

* Each number is the mean of 3 JVMs with 5 iterations each, after a warmup, in JMH's average time mode. The memory
  comes from its `gc` profiler.
* JMH's 99.9% error is 2% of the score on the median for the updates and the runtimes, and under 1% for the scrapes.
  The largest are on the histograms: up to 16% for `metrics4s` and OpenTelemetry, 12% for the Prometheus client. Read a
  difference of a few nanoseconds there as none.
* The Runtime suite ran on 2.1.1. The other suites ran on 2.1.0, whose recording code is the same.
* One thread, except in the eight-thread table. The JVM has a 1 GB heap and G1, and sees 16 processors.
* The memory is what one operation allocates in the JVM (`gc.alloc.rate.norm`), in decimal units:
  1 KB is 1,000 bytes.
* The JVM runs in a container without a network, on CPUs of its own.

| | |
| --- | --- |
| Machine | Intel Core i7-13700KF, 64 GB, Windows 11 with WSL 2: Ubuntu 24.04, 16 CPUs for the JVM, Docker 29.10.2 |
| JVM | Temurin 25.0.5.1+2, G1, a 1 GB heap |
| Libraries | `metrics4s` 2.1.1, Prometheus Java client 1.10.0, Micrometer 1.18.1, OpenTelemetry SDK 1.69.1 and its Prometheus exporter 1.69.1-alpha |
| Runtimes | cats-effect 3.7.1, ZIO 2.1.27, rapid 2.10.0, Kyo 1.0.0-RC7 |

### Reproducing the run

It needs Linux, JDK 25, sbt, Docker and Python 3. The [runner](benchmarks/run-linux.sh) builds the classpath with sbt
and runs JMH in an `ubuntu:24.04` container.

```bash
SMOKE=1 bash benchmarks/run-linux.sh                           # a few minutes: checks the setup
bash benchmarks/run-linux.sh                                   # everything, about 45 minutes
SUITES="Record Scrape" bash benchmarks/run-linux.sh            # only these suites
python3 benchmarks/report.py target/jmh-<date> --write BENCHMARKS.md --write README.md
```

The [report](benchmarks/report.py) fills the tables of this page and of the README, and draws the chart. By default the
JVM takes CPUs 0–15; on a smaller machine set `JVM_CPUS`.
