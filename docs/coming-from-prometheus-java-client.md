# Coming from the Prometheus Java client

[← back to the README](../README.md) · [all guides](README.md)

`metrics4s` registers its metrics on the same official client, so nothing changes on the Prometheus side: the
registry, the exporter and the text format are the client's own. What changes is the code that declares and updates a
metric. Both can share one registry, so a service moves one metric at a time:

```scala
given Metrics[IO] = PrometheusMetrics[IO](registry) // the registry the application already serves
Metrics[IO].register(ShipmentMetrics.sent)
```

Metrics that the application or its libraries register on that registry directly stay on the page next to the new ones.

The part that needs care is the names. Dashboards and alerts read series by name, label and bucket, and a definition
translated from memory can change any of them. Read [Keeping the series](#keeping-the-series) before the first metric.

This page was checked against `prometheus-metrics-core` 1.10.0, and [the last part](#coming-from-simpleclient) against
`simpleclient` 0.16.0.

* [Side by side](#side-by-side)
* [Before you start](#before-you-start)
* [One metric at a time](#one-metric-at-a-time)
* [Keeping the series](#keeping-the-series)
* [Names that do not compile](#names-that-do-not-compile)
* [The calls](#the-calls)
* [What behaves differently](#what-behaves-differently)
* [Coming from simpleclient](#coming-from-simpleclient)
* [Tests](#tests)

## Side by side

The same metrics of an order processor in both. The two programs export the same series.

### The metrics

In `metrics4s` a definition is a plain value, and registering it is a separate step. The counter is named without
`_total`:

<table>
<tr><th width="50%">Prometheus client</th><th width="50%">metrics4s</th></tr>
<tr><td valign="top">

```scala prometheus
enum Result(val label: String):
  case Ok       extends Result("ok")
  case Rejected extends Result("rejected")

final class OrderMetrics(registry: PrometheusRegistry):
  val processed = Counter.builder()
    .name("orders_processed_total")
    .help("Processed orders")
    .labelNames("result")
    .register(registry)

  val duration = Histogram.builder()
    .name("order_processing_seconds")
    .help("Time to process one order")
    .unit(PrometheusUnit.SECONDS)
    .classicUpperBounds(0.01, 0.1, 1, 10)
    .register(registry)

  val inFlight = Gauge.builder()
    .name("orders_in_flight")
    .help("Orders being processed")
    .register(registry)

  Result.values.foreach { result =>
    processed.initLabelValues(result.label)
  }
```

</td><td valign="top">

```scala metrics4s
enum Result derives LabelValue:
  case Ok, Rejected

object OrderMetrics:
  val processed =
    Counter("orders_processed", "Processed orders")
      .labelled[(result: Result)]

  val duration = Histogram.seconds(
    "order_processing_seconds",
    "Time to process one order",
    Buckets(0.01, 0.1, 1, 10),
  )

  val inFlight =
    Gauge("orders_in_flight", "Orders being processed")

final case class OrderMetrics(
  processed: CounterOf[IO, Long, (result: Result)],
  duration: HistogramOf[IO, FiniteDuration, NoLabels],
  inFlight: GaugeOf[IO, Double, NoLabels],
)
```

</td></tr>
</table>

### Registering and serving

<table>
<tr><th width="50%">Prometheus client</th><th width="50%">metrics4s</th></tr>
<tr><td valign="top">

```scala prometheus
for
  metrics <- Resource.eval(IO(OrderMetrics(registry)))
  _       <- Resource.fromAutoCloseable(IO.blocking {
               HTTPServer.builder()
                 .port(port)
                 .registry(registry)
                 .buildAndStart()
             })
yield metrics
```

</td><td valign="top">

```scala metrics4s
for
  metrics <- Resource.eval(
               PrometheusMetrics[IO](registry)
                 .registerAs[OrderMetrics]((
                   processed = OrderMetrics.processed,
                   duration = OrderMetrics.duration,
                   inFlight = OrderMetrics.inFlight,
                 ))
             )
  _       <- PrometheusExporter
               .allocated[IO](port, registry)
               .toResource
yield metrics
```

</td></tr>
</table>

### Recording

<table>
<tr><th width="50%">Prometheus client</th><th width="50%">metrics4s</th></tr>
<tr><td valign="top">

```scala prometheus
IO(metrics.inFlight.inc()).bracket { _ =>
  IO(metrics.duration.startTimer()).flatMap { timer =>
    handle(order).guarantee(
      IO(timer.observeDuration()).void
    )
  }
}(_ => IO(metrics.inFlight.dec())).flatTap { result =>
  IO(metrics.processed.labelValues(result.label).inc())
}
```

</td><td valign="top">

```scala metrics4s
metrics.inFlight.track {
  metrics.duration.timed(handle(order))
}.flatTap { result =>
  metrics.processed.inc((result = result))
}
```

</td></tr>
</table>

[`PrometheusClientSideBySide.scala`](../it/src/test/scala/metrics4s/it/docs/PrometheusClientSideBySide.scala) has both
programs with their imports. [`ComingFromPrometheusItSpec`](../it/src/test/scala/metrics4s/it/ComingFromPrometheusItSpec.scala)
runs them, compares what they export, and checks that this page shows the same code.

## Before you start

Stay with the client, for all metrics or for some of them, if one of these is a requirement:

* **Java or Scala 2.** `metrics4s` needs Scala 3.9 or newer, and JDK 17 or newer.
* **`Summary`, `StateSet` or native histograms.** `metrics4s` has counters, gauges, classic histograms and info metrics.
* **A counter of fractions,** such as an amount of money. `Counter` counts whole numbers, and there are counters of
  seconds and of bytes.
* **Exemplars that you attach yourself,** with `incWithExemplar` or `observeWithExemplar`.
* **Dots or other Unicode characters in names.** The names here are snake case.
* **The fastest update.** On one thread the client is ahead by up to 5 ns. See [the benchmarks](../BENCHMARKS.md).

None of these has to stop the rest of the service. A metric that does not fit stays on the client, in the same
registry, for as long as you like.

## One metric at a time

1. Build `PrometheusMetrics` on the registry you serve today. If the application calls `register()` without an
   argument, that is `PrometheusRegistry.defaultRegistry`. Keep the exporter, servlet or Pushgateway as it is: it
   writes out the whole registry.
2. Save the current page: `curl -s http://localhost:9090/metrics > before.txt`.
3. Take one metric. Write its definition with the [same series](#keeping-the-series), and delete the old one in the
   same commit. The registry has one owner per metric. If the old one is still there, registration fails with
   `MetricError.AlreadyRegistered`, or with `MetricError.Rejected` when the help texts or the types differ.
4. Code that has not moved can update the new metric through `unsafe`, which is a plain call without an effect:

   ```scala
   def onSent(sent: CounterOf.Unsafe[Long, (carrier: Carrier)]): Runnable =
     () => sent.inc((carrier = Carrier.Dpd))
   ```

5. Compare the page with the saved one: the names, the labels and the `le` values. New lines with a zero are
   [expected](#what-behaves-differently).
6. When the last metric has moved, the exporter can become `PrometheusExporter`. It is the same `HTTPServer`, tied to a
   resource.

One mistake is not caught. The client accepts the same name twice if the label names differ and the help and the type
are the same. Then both sets of series are on the page under one name, and `sum(...)` counts both.

`PrometheusMetrics.jvm` registers the client's `JvmMetrics`. Calling both on one registry is safe: only the first call
does anything.

## Keeping the series

`ComingFromPrometheusItSpec` registers the metrics below in both libraries, and compares the page in the text format
and in OpenMetrics. It is the same, line by line.

| With the client | With `metrics4s` | Exported |
| --- | --- | --- |
| counter `api_requests_total` or `api_requests` | `Counter("api_requests", ...)` | `api_requests_total` |
| counter `api_sent`, `unit(BYTES)` | `Counter.bytes("api_sent_bytes", ...)` | `api_sent_bytes_total` |
| counter `api_busy_seconds_total` | `Counter.seconds("api_busy_seconds", ...)` | `api_busy_seconds_total` |
| gauge `api_heap_bytes` | `Gauge.bytes("api_heap_bytes", ...)` | `api_heap_bytes` |
| gauge `api_pool_ratio` | `Gauge.ratio("api_pool_ratio", ...)` | `api_pool_ratio` |
| histogram `api_request_seconds` | `Histogram.seconds("api_request_seconds", ...)` | `_bucket`, `_count`, `_sum` |
| info `api_build_info` | `Info("api_build", ...)` | `api_build_info` |

The client adds the unit to a name that does not end with it. Here you write the whole name.

**Buckets.** A client histogram without `classicUpperBounds` has eleven default buckets. No ready set is the same:
`Buckets.Normal` has one more, at 30 seconds. To keep the `le` values as they are:

```scala
val clientDefaults = Buckets(0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10)
```

**Milliseconds.** A histogram named `_milliseconds` keeps its name and its numbers as `Histogram.sizes`, which records
a `Long`. You pass milliseconds yourself, and `timed` is not available:

```scala
val latency = Histogram.sizes("partner_latency_milliseconds", "Latency of the partner's API", Buckets(10, 100, 1000))
```

**Timestamps.** A gauge such as `import_last_success_timestamp_seconds` is a `Gauge.seconds`, set to the time since the
epoch: `IO.realTime.flatMap(lastRun.set(_))`.

**Label values.** `derives LabelValue` writes the cases in snake case, so `Get` is `get`. If the dashboards have `GET`,
say so:

```scala
val upperCase: LabelValue[Method] = LabelValue.enumerated(Method.values)(_.toString.toUpperCase)
```

A value that cannot be listed, such as a version or a partner's id, needs a type of its own with
[`LabelValue.bounded`](labels.md#label-values).

**Label names.** The fields of a case class or a named tuple become snake case: `httpMethod` is `http_method`. A label
called `statusCode` can keep its name only when it is the metric's one label, with
`Labels.single("statusCode")`. With several labels, leave the metric on the client or rename the label. The order of
labels does not matter, the client sorts them.

**`constLabels`** have no counterpart. A label with one value gives the same series:

```scala
val byShop  = Counter("imports", "Finished imports").labelled[(region: Region)]
```

**`_created`.** By default the client does not write these series, and nothing changes. If you turned them on with
`io.prometheus.exporter.include_created_timestamps=true`, any exporter of the client still writes them for the new
metrics, `PrometheusExporter` included. `PrometheusScrape.text` does not read this setting and never writes them. Keep
your own writer if you need them on a route of your own.

**The unit.** If the old metric had `_seconds` in its name and no `unit(...)`, the OpenMetrics page gets one more
comment line, `# UNIT`. The series are the same.

**Settings from outside.** The client's properties file and `-Dio.prometheus...` settings apply to the new metrics too.
A line like `io.prometheus.metrics.api_request_seconds.histogram_classic_upper_bounds=...` is stronger than the buckets
in the definition.

If you turned on the experimental OpenMetrics 2 format with `io.prometheus.openmetrics2.enabled=true`, check
`io.prometheus.openmetrics2.suffixes` too. Without `suffixes=true` that format writes a counter's name as it was
registered. `metrics4s` registers it without `_total`, so the series would change its name.

## Names that do not compile

`metrics4s` checks every name, and there is no way around the check. These are names an application may well have:

| Name | Why it is refused |
| --- | --- |
| `jobsDone`, `app:jobs`, `cache__hits` | not snake case, or a double underscore |
| gauge `queue_count`, `price_sum`, `app_info`, `jobs_total` | the suffix belongs to another kind of metric |
| `Histogram.seconds("wait_time", ...)` | the name has to end with the unit |
| `Histogram.sizes("wait_seconds", ...)` | a unit in the name needs the constructor of that unit |

There are three ways to go:

* **Leave the metric on the client.** This is the right answer for one or two names with many dashboards behind them.
* **Rename the metric and keep the old name in Prometheus.** The scrape configuration can rename a series before it is
  stored, so the dashboards and the history stay in one piece:

  ```yaml
  metric_relabel_configs:
    - source_labels: [__name__]
      regex: queue_entries
      target_label: __name__
      replacement: queue_count
  ```

  For a histogram, rename `_bucket`, `_count` and `_sum`.
* **Rename the metric everywhere.** Export both for as long as your retention, and let the queries read
  `queue_entries or queue_count` until then.

A name with dots, such as `http.server.active`, needs a look at the stored series. The client writes dots as
underscores unless the scraper asks for UTF-8 names. If yours does, the stored name has dots, and moving to
`http_server_active` is a rename.

## The calls

| Prometheus client | `metrics4s` |
| --- | --- |
| `Counter.builder().name(n).help(h).register(registry)` | `Counter(n, h)`, then `metrics.register(definition)` |
| `.labelNames("a", "b")` | `.labelled[(a: A, b: B)]` |
| `counter.labelValues("x").inc()` | `counter.inc((a = A.X))` |
| `counter.inc(5)` | `counter.add(5)` |
| `gauge.set(1)`, `inc()`, `dec()` | the same |
| `histogram.observe(0.25)` | `histogram.observe(250.millis)` |
| `startTimer()` and `observeDuration()`, `time(...)` | `histogram.timed(fa)`, `gauge.timed(fa)` |
| `initLabelValues("x")` | nothing, enumerated labels start at zero |
| `CounterWithCallback`, `GaugeWithCallback` | `metrics.observe(definition)(...)` |
| a `MultiCollector` for one snapshot | `metrics.observeAll(read)(...)` |
| `info.setLabelValues("1.4.0")` | `info.set((version = Version("1.4.0")))` |
| `registry.unregister(counter)` | `counter.unregister`, or `metrics.allocated(definition)` |
| `HTTPServer.builder().port(p).registry(r).buildAndStart()` | `PrometheusExporter.allocated[IO](p, r)` |
| `JvmMetrics.builder().register(registry)` | `PrometheusMetrics.jvm[IO](registry)` |
| `counter.remove("x")`, `clear()`, `get()` | nothing; `gauge.replace(map)` drops old series of a gauge |

An update is an effect. `counter.inc()` on a line of its own does nothing until it is part of the program that runs.

## What behaves differently

* **Enumerated labels start at zero.** The client creates a series on first use, unless you call `initLabelValues`.
  After the move, `absent(...)` stops being true for these series, and an average over all series includes the zeros.
  To have it as before:

  ```scala
  val asBefore = ShipmentMetrics.sent.withoutPreCreation
  ```

* **`timed` does not record a canceled run.** A timer stopped in `guarantee` or `finally` does. If requests are cut by
  a timeout of your own, the histogram has fewer observations than before.
* **A label value that is not on the list fails the update** with a `NoSuchElementException`. In the client it is a new
  series.
* **There is a limit on series.** A metric has at most 100,000, and an update that needs one more is dropped and
  counted in `metrics4s_dropped_updates_total`. The client has no limit. See
  [The limit on series](labels.md#the-limit-on-series).
* **Histograms are classic only.** The client also keeps a native histogram by default. If your Prometheus scrapes
  native histograms from this service, queries without `_bucket` find nothing after the move.
* **A failed registration is a `MetricException` in the effect,** and not an `IllegalArgumentException` from a
  constructor. See [Errors](errors.md).
* **Exemplars from the current span still work,** because the update ends in the client. It looks for the span on the
  thread that runs the update, so in an effect the span has to be on that thread at that moment.
* **`Gauge.ratio` accepts only values from 0 to 1,** and only `set`.

## Coming from simpleclient

`simpleclient` 0.x is the old generation of the same client, with its own `CollectorRegistry`. Its metrics can join the
page of a `PrometheusRegistry` through the client's own bridge, `prometheus-metrics-simpleclient-bridge`:

```scala
SimpleclientCollector.builder().collectorRegistry(simpleclient).register(registry)
```

Then move the metrics one at a time, as above. Four things are different from a move from 1.x:

* **A name in both registries breaks the whole page.** The bridge does not tell the registry its names, so nothing is
  refused at registration. When both have a series with the same labels, the scrape fails with a
  `DuplicateLabelsException`, and Prometheus gets no metrics at all. Delete the old metric in the commit that adds the
  new one, and scrape the service once in a test.
* **The default buckets are not the same.** `simpleclient` has 14, with 0.075, 0.75 and 7.5 on top of the eleven
  above. To keep them, list all 14 in `Buckets(...)`.
* **`_created` series disappear.** `simpleclient` writes one next to every counter, histogram and summary. The 1.x
  client writes them only when [asked to](#keeping-the-series). This already happens with the bridge.
* **Some JVM metrics have new names,** such as `jvm_memory_bytes_max`, now `jvm_memory_max_bytes`. They change when
  you replace `DefaultExports` with `PrometheusMetrics.jvm`. The full list is in the client's
  [migration page](https://prometheus.github.io/client_java/migration/simpleclient/).

## Tests

Where a test of the client reads `counter.labelValues("ok").get()`, `MetricsTestkit` reads by definition:

```scala
MetricsTestkit.of(registry).value(After.OrderMetrics.processed, (result = After.Result.Ok))
```

`MetricsTestkit.of(registry).series` is the whole page as a map, with the metrics of both libraries. While you move, it
is a good guard: keep the old names in a test, and the test fails when one is gone. More in [Testing](testing.md).
