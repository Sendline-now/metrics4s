# Compatibility

[← back to the README](README.md)

## Coming from 2.x

Recompile: `3.0.0` is not binary compatible with `2.x`. Metrics, their names and labels, dashboards and calls are the same,
and so are the imports of the instances.

* `metrics4s.Effect` is now `bridge4s.Effect`, from the new dependency [bridge4s](https://github.com/Sendline-now/bridge4s).
  An `Effect` of your own has two more abstract members, `bracketCase` and `tailRecM`.
* `ExitCase.errorOf` is gone. Match on `ExitCase.Errored(error)`.

What to change when moving from 1.x to `2.0.0` is in the [migration notes](MIGRATION.md).

## What the artifacts promise

* **`1.0.0` is the first stable release.** A minor or a patch release after it does not break the API.
  `versionScheme := "semver-spec"` says so to sbt and to Scala Steward. `0.1.0` and `0.2.0` made no such promise, and
  `1.0.0` breaks both; what to change is [below](#coming-from-020).
* **MiMa checks** binary compatibility against the previous release on every build, starting with the release after
  `1.0.0`, which has nothing stable before it to be checked against. Every deliberate break inside a major version is
  then an exclusion in `build.sbt` and an entry here, so nothing is waived silently.
* New members of `Effect`, `Dispatch` and the backend SPI carry default implementations wherever one exists, so an
  instance of your own keeps compiling across minor releases.
* Configuration types (`MetricsConfig`) are builders with a private constructor, not case classes, so adding an option
  is not a binary break.

## What it is built and tested against

| | Version |
| --- | --- |
| Scala | `3.9.0` (built on the LTS); the `it` module compiles on `3.10.1` against it |
| JDK, to run | 17 or newer: every module is compiled to Java 17 class files. `metrics4s-rapid` and `metrics4s-ox` need 21, because both run on virtual threads, and `metrics4s-kyo` needs 25, because Kyo ships Java 25 class files |
| JDK, to build | 25 or newer, checked when the build loads |
| Prometheus Java client | `1.10.0` |
| bridge4s | `1.0.1` |
| cats-effect | `3.7.2` |
| ZIO | `2.1.28` |
| Kyo | `1.0.0-RC7` |
| rapid | `2.10.0` |
| ox | `1.1.3` |
| http4s | `0.23.39` |
| tapir | `1.14.5` |
| sttp client | `4.2.0` |
| MongoDB driver | `5.17.0`, with `mongo4s` `8.0.0` against MongoDB `9.0.9` in the integration tests. Drivers `5.6.0` to `5.13.0` carry [JAVA-6313](https://jira.mongodb.org/browse/JAVA-6313) |
| Prometheus server | `v3.17.0` in the integration tests |
| Grafana | `13.4.1` in the integration tests; the dashboards use schema version 39 |

## Coming from 0.2.0

The series a service exports keep their names, types and labels, with two exceptions: a server no longer exports
`http_server_requests_total{status="failed"}`, which was always zero, and `mongo_command_failures_total` is there from
the first scrape. Code changes:

| 0.2.0 | 1.0.0 |
| --- | --- |
| `MetricsConfig.default.withPreCreateLimit(2048)`, raised so that the HTTP metrics would register | Nothing: the default is 10 000 series. A limit that is still set now counts series, so a histogram's is its combinations times its buckets plus three |
| `case MetricError.DomainTooLarge(metric, series, limit)` | `case MetricError.DomainTooLarge(metric, domains, seriesEach, series, limit)` |
| `definition.preCreated` | `definition.preCreation`, a `PreCreation` |
| A label field named `le` or `quantile`, refused when the metric registered | Does not compile; rename the field |
| `Gauge("cache_usage_ratio", ...)` | `Gauge.ratio("cache_usage_ratio", ...)` |
| `StatusClass.Failed` on a server metric, `status=~"5xx\|failed"` in its queries | `StatusClass.ServerError`, `status="5xx"` |
| `StatusClass` on a client metric | `ClientStatus`, with the same cases and `Failed` |
| `HttpClientRecorder.finish(started, operation, StatusClass.of(code))` | `finish(started, operation, ClientStatus.of(code))` |
| `MetricsRequestInterceptor(List(metrics.metric), ignored)` | `metrics.interceptor` |
| `new ExporterException(port, cause)`, `case e: ExporterException => e.port` | `ExporterException(host, port, cause)`; `e.port` as before, `e.host` beside it |
| `dashboard.render.fold(error => throw IllegalStateException(error.message), identity)` | `dashboard.render.fold(error => throw error.toThrowable, identity)` |
| The README table cut into the file by hand between two markers | `MetricsDoc.embedded(readme, definitions, begin, end)` |
| `monotonic` before and after, then `gauge.set(ended - started)` | `gauge.timed(fa)` |
| `inFlight.inc() *> fa.guarantee(inFlight.dec())` | `inFlight.track(fa)` |
| `testkit.series.keys.filter(_.startsWith("build_info{"))` | `testkit.info(build)` |
| A `MetricsBackend` of your own | Its `Series` implement `labelValues`, the label values of the series the metric has now; not needed since `2.0.0` |

A dashboard kept in the repository and compared in a test changes with these: regenerate it.

## Coming from commons

The metric names are unchanged, so dashboards and alerts keep working. Code changes:

| commons | metrics4s |
| --- | --- |
| `Counter.builder().name(...).labelNames("outcome").register(registry)` | `Counter("...", "...").labelled[Outcome]`, registered once with `Metrics[F].register` |
| `labelValues(outcome.value).inc()` | `inc(Outcome.Ok)` |
| `Histograms.seconds(...)` and `record(time)` | `Histogram.seconds(...)` and `observe(time)` |
| `histogram.timed(fa)` (`metrics-effect`) | `histogram.timed(fa)` |
| `CallbackGauge.resource(builder, source)` | `Metrics[F].observeAllF(source, timeout)(Observation(...))` |
| `CatsRuntimeMetrics.resource(registry)` | `metrics4s.runtime.cats.CatsRuntimeMetrics.resource()` with a `given Metrics[F]` |
| `ZioRuntimeMetrics.resource(registry)` | `metrics4s.runtime.zio.ZioRuntimeMetrics.scoped` |
| `KyoRuntimeMetrics.resource(registry)` | `metrics4s.runtime.kyo.KyoRuntimeMetrics.scoped` |
| `MetricsTestkit.snapshot(registry)` | `MetricsTestkit().series`, or the typed `value` and `histogram` |
| `PrometheusMetrics.start(port)` | `PrometheusExporter.allocated(port, registry)` plus `PrometheusMetrics.jvm(registry)` |
