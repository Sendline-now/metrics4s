# Testing

[← back to the README](../README.md) · [all guides](README.md)

`MetricsTestkit` from `metrics4s-testkit` is a real Prometheus registry with typed reads. There is no mock that could
disagree with production:

```scala
val testkit = MetricsTestkit()
given Metrics[IO] = testkit.metrics[IO]

for
  counter <- Metrics[IO].register(ProcessorMetrics.processed)
  _       <- counter.inc(Outcome.Ok)
yield
  testkit.value(ProcessorMetrics.processed, Outcome.Ok) shouldBe Some(1.0)
  testkit.value(ProcessorMetrics.processed, Outcome.Error) shouldBe Some(0.0)
```

Every `MetricsTestkit()` has a registry of its own, so tests do not see each other's metrics.

* [Reading by definition](#reading-by-definition)
* [Reading the page](#reading-the-page)
* [Checking a dashboard](#checking-a-dashboard)

## Reading by definition

These take the definition, so a test cannot misspell a series or forget `_total`:

| Call | Gives |
| --- | --- |
| `value(definition, labels)` | the value of a counter or a gauge |
| `histogram(definition, labels)` | its `count`, `sum` and cumulative `buckets` |
| `info(definition)` | the labels an info metric has now |
| `labelValues(definition)` | the label values of every series the metric has |

Leave the labels out for a metric without any. A series that does not exist is `None`, which is itself something to
test: a series created up front is `Some(0.0)`.

## Reading the page

| Call | Gives |
| --- | --- |
| `text` | the page as Prometheus reads it |
| `series` | the page as a map, keyed `name{a="x",b="y"}` the way a dashboard reads it |
| `families` | the names of the registered metrics |
| `registry` | the `PrometheusRegistry`, to pass to an exporter or a route |

Two more for special cases: `MetricsTestkit.of(registry)` reads a registry you already have, and `testkit.metrics[IO](config)`
takes a [`MetricsConfig`](labels.md#the-limit-on-series), to test your limits.

## Checking a dashboard

`testkit.missingSeries(dashboard)` lists every series the dashboard reads and the registry does not export. Register what
the service registers first: its metrics, the runtime metrics and `PrometheusMetrics.jvm`. A metric whose series are
created on first use has to be updated once before it counts.

It throws on a dashboard that does not render. `testkit.checkedMissingSeries(dashboard)` gives an `Either` instead.

`dashboard.missingSeries(definitions)` needs no registry, but checks only the dashboard's own panels.
[A dashboard kept in the repository](../RECIPES.md#a-dashboard-kept-in-the-repository) has both in a test.
