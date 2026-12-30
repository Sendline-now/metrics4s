<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="logos/metrics4s-dark.svg">
    <img src="logos/metrics4s-light.svg" alt="metrics4s" height="96">
  </picture>
</p>

# metrics4s

Prometheus metrics for `Scala 3`, checked by the compiler. It works with `cats-effect`, `ZIO`, `Kyo`, `rapid` or `ox`, and
builds Grafana dashboards and alerts from the same definitions.

[![CI](https://github.com/sendline-now/metrics4s/actions/workflows/ci.yml/badge.svg)](https://github.com/sendline-now/metrics4s/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/now.sendline/metrics4s-core_3?color=blue)](https://central.sonatype.com/search?q=g:now.sendline%20metrics4s)
[![Docs](https://img.shields.io/badge/docs-oss.sendline.now-blue)](https://oss.sendline.now/metrics4s/)
[![Scala 3](https://img.shields.io/badge/Scala-3-blue)](https://www.scala-lang.org/)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://www.apache.org/licenses/LICENSE-2.0)

If metrics4s saves you time, a ⭐ on GitHub helps other Scala developers find it.

`metrics4s` wraps the official Prometheus Java client 1.x. The runtime and the backend are separate modules, each
brought in with one `given`. The core depends only on [bridge4s](https://github.com/Sendline-now/bridge4s), which has the
effects of the five runtimes.

## What you get

* **Names checked by the compiler.** A counter named `_total`, or a histogram of seconds whose name does not end in
  `_seconds`, does not compile.
* **Units as types.** A metric of seconds takes a `FiniteDuration`, and a ratio takes a `Ratio` between 0 and 1.
* **Typed labels.** A label is an enum, or another closed set of values. There is no `String` label to fill Prometheus
  with user ids.
* **Series from the start.** Every value of an enum has its series at zero as soon as the metric is registered, so
  `rate()` sees the first error.
* **A limit on every metric.** A metric that grows past its limit drops the new series and counts what it dropped.
* **Dashboards and alerts from the definitions.** A Grafana dashboard, alert rules and a table for your README read the
  same definitions as the service, so they cannot drift apart.
* **Five runtimes, one API.** You get your runtime's own effect and resource types, and metrics of the runtime itself.
* **Integrations.** http4s, Tapir, sttp and the MongoDB driver.
* **Tests on a real registry.** The testkit reads values back by definition, so a test cannot misspell a series.

## Quick start

Add a runtime module and the Prometheus backend. This example uses `cats-effect`:

```scala
libraryDependencies ++= Seq(
  "now.sendline" %% "metrics4s-cats"       % "3.1.0", // metrics4s-core and cats-effect
  "now.sendline" %% "metrics4s-prometheus" % "3.1.0", // the backend and the exporter
)
```

A complete application:

```scala
import cats.effect.{IO, IOApp, Resource}
import io.prometheus.metrics.model.registry.PrometheusRegistry

import metrics4s.Counter
import metrics4s.prometheus.{PrometheusExporter, PrometheusMetrics}

import metrics4s.runtime.cats.syntax.given
import metrics4s.runtime.cats.CatsInstances.given

object FirstMetric extends IOApp.Simple:
  def server(port: Int): Resource[IO, PrometheusExporter] =
    val registry = PrometheusRegistry()
    val metrics = PrometheusMetrics[IO](registry)
    for
      jobs <- Resource.eval(metrics.register(Counter("jobs", "Completed jobs")))
      _ <- Resource.eval(jobs.inc())
      exporter <- PrometheusExporter.allocated[IO]("127.0.0.1", port, registry).toResource
    yield exporter

  def run: IO[Unit] = server(9464).use(_ => IO.never)
```

Start it with `sbt run`, and in a second terminal run `curl -fsS http://127.0.0.1:9464/metrics`. The page has
`jobs_total 1.0`.

`metrics4s` needs Scala 3.9 or newer and JDK 17 or newer (JDK 21 for `metrics4s-rapid` and `metrics4s-ox`, JDK 25 for `metrics4s-kyo`).
[Getting started](docs/getting-started.md) shows a service with several metrics, and what to check before production.
Coming from 1.x, read the [migration guide](MIGRATION.md) first.

## A short tour

### Definitions

A definition is a plain value. The service, its tests and its dashboard all use the same one:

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

More in [Defining metrics](docs/defining-metrics.md) and [Labels and limits](docs/labels.md).

### Recording

```scala
for
  (processed, processTime, cacheSize) <-
    Metrics[IO].registerAll((ProcessorMetrics.processed, ProcessorMetrics.processTime, ProcessorMetrics.cacheSize))
  _ <- processTime.timed(handle(item)) // records how long handle(item) took
  _ <- processed.inc(Outcome.Ok)       // only an Outcome fits
  _ <- cacheSize.set(42)
yield ()
```

More in [Recording](docs/recording.md). A value can also be
[read when Prometheus asks for it](docs/scrape-time.md).

### Dashboards

```scala
val dashboard = Dashboard("processor", "Line / processor", "line", ServiceFilter.regex("([a-z]+-)?processor.*"))(
  Stats(Stat.podsUp, Stat.rate(ProcessorMetrics.processed), Stat.p95(ProcessorMetrics.processTime)),
  Row("Processing")(
    Panel.rate(ProcessorMetrics.processed).byAll,
    Panel.latency(ProcessorMetrics.processTime),
    Panel.gauge(ProcessorMetrics.cacheSize, Pods.Max),
  ),
  Rows.catsEffect,
  Rows.jvm,
)
```

`dashboard.render` gives the JSON to import into Grafana. More in [Dashboards](docs/dashboards.md).

### Alerts

```scala
AlertRule.shareAbove("HighErrors", ProcessorMetrics.processed, Ratio(0.05))(_ === Outcome.Error)
```

This is a Prometheus rule that fires when more than 5% of the items fail. More in [Alerts](docs/alerts.md).

### Tests

```scala
testkit.value(ProcessorMetrics.processed, Outcome.Ok) shouldBe Some(1.0)
testkit.value(ProcessorMetrics.processed, Outcome.Error) shouldBe Some(0.0)
```

More in [Testing](docs/testing.md).

## Choose a runtime

| Module | Effect | Resource | Import |
| --- | --- | --- | --- |
| `metrics4s-cats` | any `F` with `cats.effect.Sync` | `cats.effect.Resource` | `metrics4s.runtime.cats.CatsInstances.given` |
| `metrics4s-zio` | `zio.Task` | a scoped `ZIO` | `metrics4s.runtime.zio.ZioInstances.given` |
| `metrics4s-kyo` | `A < (Async & Abort[Throwable])` | a `Scope` effect | `metrics4s.runtime.kyo.KyoInstances.given` |
| `metrics4s-rapid` | `rapid.Task` | `use` | `metrics4s.runtime.rapid.RapidInstances.given` |
| `metrics4s-ox` | `Direct[A]`, which is `Ox ?=> A` | the `supervised` scope | `metrics4s.runtime.ox.OxInstances.given` |

To change runtime, swap the module and the import. The definitions and the calls stay the same. See
[Runtimes](docs/runtimes.md).

## Choose an integration

| Module | Measures |
| --- | --- |
| `metrics4s-http4s` | [http4s](https://github.com/http4s/http4s) servers and clients |
| `metrics4s-tapir` | [Tapir](https://github.com/softwaremill/tapir) servers |
| `metrics4s-sttp` | [sttp](https://github.com/softwaremill/sttp) client 4, every kind of backend |
| `metrics4s-mongo` | the MongoDB driver, also under [mongo4s](https://github.com/sendline-now/mongo4s): commands and the connection pool |

Each has a ready dashboard row. See [Integrations](docs/integrations.md).

## Documentation

| Guide | What it covers |
| --- | --- |
| [Getting started](docs/getting-started.md) | installing, a whole service, what to check before production |
| [Defining metrics](docs/defining-metrics.md) | constructors, names, units, buckets, info metrics, comparing two versions |
| [Labels and limits](docs/labels.md) | label names and values, series created up front, the limit on series |
| [Recording](docs/recording.md) | registering, updating, timing, `Measured`, replacing a gauge, scoped metrics |
| [Reading at scrape time](docs/scrape-time.md) | `observe`, `observeAll`, `observeAllF`, failing callbacks |
| [Prometheus](docs/prometheus.md) | the registry, the exporter, a `/metrics` route of your own, JVM metrics |
| [Runtimes](docs/runtimes.md) | the same service on all five, resources, runtime metrics |
| [Dashboards](docs/dashboards.md) | panels, stats, filters, shared rows, keeping the JSON in the repository |
| [Alerts](docs/alerts.md) | Prometheus alert rules from the definitions |
| [Integrations](docs/integrations.md) | http4s, Tapir, sttp, MongoDB |
| [Testing](docs/testing.md) | `MetricsTestkit`, checking a dashboard |
| [Errors](docs/errors.md) | `MetricError`, `GrafanaError`, what happens when recording fails |
| [Coming from the Prometheus Java client](docs/coming-from-prometheus-java-client.md) | both on one registry, keeping the series, the calls, what behaves differently |
| [Recipes](RECIPES.md) | a ZIO service, labels known at startup, errors as a label, a dashboard in the repository |

Other documents: [CHANGELOG.md](CHANGELOG.md), [MIGRATION.md](MIGRATION.md) (from 1.x to 2.x),
[COMPATIBILITY.md](COMPATIBILITY.md), [DESIGN.md](DESIGN.md), [BENCHMARKS.md](BENCHMARKS.md) and
[ROADMAP.md](ROADMAP.md).

## Modules

Published for `Scala 3.9 LTS` under `now.sendline`:

```
"now.sendline" %% "metrics4s-<module>" % "3.1.0"
```

| Module | Depends on | What |
| --- | --- | --- |
| `metrics4s-core` | bridge4s | Definitions, labels, instruments, callbacks, `Effect`/`Dispatch`/`Allocated`, the backend SPI |
| `metrics4s-prometheus` | core, Prometheus client 1.10 | The backend, the exporter, JVM metrics |
| `metrics4s-cats`, `-zio`, `-kyo` | core, the runtime | Instances, resource adapters, runtime metrics |
| `metrics4s-rapid` | core, rapid | Instances |
| `metrics4s-ox` | core, ox | Instances, the resource adapter |
| `metrics4s-grafana` | core | Dashboards, alert rules and README tables |
| `metrics4s-testkit` | prometheus, grafana | A registry per test, typed reads, dashboard coverage |
| `metrics4s-http` | core | The HTTP definitions the HTTP integrations share |
| `metrics4s-http4s` | http, cats, http4s 0.23 | Server and client middleware, a `/metrics` route |
| `metrics4s-tapir` | http, tapir-server | A `MetricsRequestInterceptor`, a `/metrics` endpoint |
| `metrics4s-sttp` | http, sttp client 4 | A listener backend, for every kind of backend |
| `metrics4s-mongo` | core, mongodb-driver-core | Command and connection-pool listeners |

```mermaid
flowchart LR
    app["your service"] --> core

    subgraph core["metrics4s-core"]
        D["Counter · Gauge · Histogram definitions"]
        L["LabelValue · Labels"]
        E["Effect · Dispatch · Allocated"]
    end

    RT["runtime<br/>cats-effect · ZIO · Kyo · rapid · ox"] -->|given Effect, Dispatch<br/>runtime metrics| core
    PB["metrics4s-prometheus<br/>client 1.x · exporter · JVM"] -->|given Metrics F| core
    TK["metrics4s-testkit"] --> PB
    GR["metrics4s-grafana<br/>dashboards · alerts · README tables"] --> core
    INT["integrations<br/>http4s · tapir · sttp · MongoDB"] --> core
```

## Compatibility

A minor or a patch release does not break the API, and [MiMa](https://github.com/lightbend/mima) checks binary
compatibility on every build. The integration tests run against Prometheus 3.17, Grafana 13.4 and MongoDB 9.0.

The full policy and the versions of every library are in **[COMPATIBILITY.md](COMPATIBILITY.md)**. What changed in each
release is in **[CHANGELOG.md](CHANGELOG.md)**. What is not covered yet is in **[ROADMAP.md](ROADMAP.md)**.

## Benchmarks

The time of one update from one thread, and of one scrape, next to the Prometheus Java client, Micrometer and
OpenTelemetry. Lower is better:

<!-- report:readme -->
| Operation | **metrics4s** | Prometheus client | Micrometer | OpenTelemetry |
| --- | ---: | ---: | ---: | ---: |
| Count with two labels | 10.2 ns | 7.78 ns | 21.2 ns | 14.0 ns |
| Observe a histogram | 25.2 ns | 20.2 ns | 65.1 ns | 20.8 ns |
| Record one HTTP request | 73.9 ns | 69.1 ns | 119 ns | 83.8 ns |
| Scrape 1,000 counters | 436 µs | 439 µs | 366 µs | 706 µs |
<!-- /report -->

A label whose values are all known is resolved once, at registration, so an update is an array read and allocates
nothing, where the other three allocate 32 to 168 bytes. Eight threads on the same series, the memory, the ways to
declare labels, the four runtimes and how it was measured are in [BENCHMARKS.md](BENCHMARKS.md).

## Design notes

Four decisions shape the library.

* **[Names follow the conventions or do not compile](DESIGN.md#names-follow-the-conventions-or-do-not-compile),** so
  nobody has to remember them.
* **[Labels are closed](DESIGN.md#labels-are-closed).** An open label is the most expensive mistake a metrics library
  can make easy.
* **[Definitions are values](DESIGN.md#definitions-are-values-instruments-belong-to-a-runtime)** with no effect and no
  registry. That is what lets dashboards and tests share them.
* **The registry is passed, never assumed,** so two copies of a service can run in one JVM.

The reasons behind each, and what was rejected: **[DESIGN.md](DESIGN.md)**.

## How it compares

- **[prometheus4cats](https://github.com/permutive-engineering/prometheus4cats)** is also a typed Prometheus API,
  for `cats-effect`. `metrics4s` checks Prometheus naming at compile time, makes the unit a type, runs on four
  runtimes, and builds Grafana dashboards from the same definitions.
- **[otel4s](https://github.com/typelevel/otel4s)** implements OpenTelemetry on `cats-effect`. If you are
  standardizing on OpenTelemetry, use it. `metrics4s` is Prometheus-native and nothing else.
- **[Kamon](https://github.com/kamon-io/Kamon)** instruments libraries for you and comes with its own APM. `metrics4s`
  is the metrics you define yourself, checked by the compiler.
- **ZIO's built-in metrics** are part of `ZIO` and export through
  [zio-metrics-connectors](https://github.com/zio/zio-metrics-connectors). `metrics4s` gives the same definitions to
  services on every runtime.

## Adopters

- [Sendline](https://sendline.now)

Using metrics4s in production? Open a pull request adding your company to this list.

## Contributing

Bug reports and PRs are welcome. [CONTRIBUTING.md](CONTRIBUTING.md) explains how to build and test the project, and where
common kinds of changes go. This project follows the [Contributor Covenant](CODE_OF_CONDUCT.md). Please report security
issues per [SECURITY.md](SECURITY.md) and not in a public issue.

## License

Apache 2.0, see [LICENSE](LICENSE).
