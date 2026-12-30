# Getting started

[← back to the README](../README.md) · [all guides](README.md)

This guide installs `metrics4s`, walks through a small service, and lists what to check before production.

* [Install](#install)
* [A whole service](#a-whole-service)
* [Before production](#before-production)
* [Where things live](#where-things-live)
* [Next](#next)

## Install

Pick one runtime module and add the Prometheus backend. The other two are optional:

```scala
libraryDependencies ++= Seq(
  "now.sendline" %% "metrics4s-cats"       % "3.1.0", // or metrics4s-zio, metrics4s-kyo, metrics4s-rapid, metrics4s-ox
  "now.sendline" %% "metrics4s-prometheus" % "3.1.0", // the backend, the exporter and JVM metrics
  "now.sendline" %% "metrics4s-grafana"    % "3.1.0", // optional: dashboards, alerts and tables from the definitions
  "now.sendline" %% "metrics4s-testkit"    % "3.1.0" % Test, // optional: read metrics back in tests
)
```

A runtime module brings `metrics4s-core`. The [module table](../README.md#modules) lists every artifact.

Requirements: Scala 3.9 or newer, and JDK 17 or newer. `metrics4s-rapid` and `metrics4s-ox` need JDK 21, `metrics4s-kyo` needs
JDK 25, like the libraries they wrap.

## A whole service

The [quick start](../README.md#quick-start) exports one counter. A service usually has a few metrics, so it keeps
their definitions in one object:

```scala
enum Outcome derives LabelValue:
  case Ok, Skipped, Error

object Outcome:
  given Labels[Outcome] = Labels.single("outcome")

object ProcessorMetrics:
  val processed   = Counter("processor_items", "Processed items by outcome").labelled[Outcome]
  val processTime = Histogram.seconds("processor_process_seconds", "Processing of one item", Buckets.Normal)
  val cacheSize   = Gauge("processor_cache_entries", "Entries in the cache")
```

A definition is a plain value. It needs no runtime and no registry, so the service, its tests and its dashboard can
all use the same one.

Code that records takes the registered metrics, called instruments:

```scala
final class Processor(
    processed: CounterOf[IO, Long, Outcome],
    processTime: HistogramOf[IO, FiniteDuration, NoLabels],
):
  def handle(item: String): IO[Unit] =
    processTime.timed(IO.println(item)) >> processed.inc(Outcome.Ok)
```

The application creates a registry, starts the exporter and registers the definitions:

```scala
object Main extends IOApp.Simple:
  def run: IO[Unit] =
    val registry      = PrometheusRegistry()
    given Metrics[IO] = PrometheusMetrics[IO](registry)

    val processor =
      for
        _                                   <- PrometheusExporter.allocated[IO]("127.0.0.1", 9090, registry).toResource
        _                                   <- Resource.eval(PrometheusMetrics.jvm[IO](registry))
        _                                   <- CatsRuntimeMetrics.resource[IO]()
        (processed, processTime, cacheSize) <- Resource.eval(
                                                 Metrics[IO].registerAll((ProcessorMetrics.processed, ProcessorMetrics.processTime, ProcessorMetrics.cacheSize))
                                               )
        _                                   <- Resource.eval(cacheSize.set(0))
      yield Processor(processed, processTime)

    processor.use(_.handle("first item") >> IO.never)
```

What each part does:

* `PrometheusMetrics[IO](registry)` is the `Metrics[IO]` that registers definitions. The definitions and the
  `Processor` do not know which backend it is.
* `PrometheusExporter.allocated` serves `http://127.0.0.1:9090/metrics` until the resource is released.
* `PrometheusMetrics.jvm` adds memory, GC, thread and process metrics.
* `CatsRuntimeMetrics.resource` adds metrics of the `cats-effect` runtime.
* `registerAll` registers the definitions together. If one fails, the others are unregistered.

After the first item the page shows `processor_items_total{outcome="ok"}` at one. The series for `skipped` and `error`
are there too, at zero, because the library knows every value of `Outcome`. The complete file with its imports is
[`QuickStart.scala`](../it/src/test/scala/metrics4s/it/docs/QuickStart.scala).

## Before production

The compiler cannot check these three things:

* **Give every copy of the app its own registry.** `PrometheusRegistry.defaultRegistry` is shared by the whole JVM.
  When a test run starts the app twice, the second copy finds its names taken and fails to register. Create a
  `PrometheusRegistry()` and pass the same one to the exporter.
* **Choose the listening address.** `"127.0.0.1"` is reachable only from the same machine. For a remote Prometheus use
  a private interface, and let only the collector reach it. The overload of `PrometheusExporter.allocated` without a
  host may listen on every interface.
* **Label only from closed sets:** an enum, a list known at startup, or a value the deployment fixes, such as the
  build's version. A user id, a path or an error message adds a series for every value it ever takes, and anyone who
  can scrape the service can read it. See [Labels and limits](labels.md).

## Where things live

| Package | What is in it |
| --- | --- |
| `metrics4s` | `Counter`, `Gauge`, `Histogram`, `Info`, `Buckets`, `LabelValue`, `Labels`, `Metrics`, `MetricsConfig`, `Measured`, `Allocated`, `MetricError`, `MetricSchema`, `Ratio`, `ByteCount` |
| `metrics4s.prometheus` | `PrometheusMetrics`, `PrometheusExporter`, `PrometheusScrape` |
| `metrics4s.runtime.cats`, `.zio`, `.kyo`, `.rapid`, `.ox` | the runtime's instances, its resource syntax and its runtime metrics |
| `metrics4s.grafana` | `Dashboard`, `Row`, `Panel`, `Stat`, `Rows`, `AlertRule`, `MetricsDoc` |
| `metrics4s.http` | `HttpServerMetrics`, `HttpClientMetrics`, `StatusClass`, `ClientStatus`, `Route`, `Operation` |
| `metrics4s.http4s`, `.tapir`, `.sttpclient`, `.mongo` | the integrations |
| `metrics4s.testkit` | `MetricsTestkit` |

## Next

* [Defining metrics](defining-metrics.md) and [Labels and limits](labels.md): what a metric can be.
* [Recording](recording.md): updating, timing and counting.
* [Runtimes](runtimes.md): the same service on `ZIO`, `Kyo`, `rapid` and `ox`.
* [Dashboards](dashboards.md) and [Testing](testing.md): what else the definitions give you.
