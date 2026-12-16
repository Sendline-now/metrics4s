# Errors

[← back to the README](../README.md) · [all guides](README.md)

A metric that cannot be registered fails with a `MetricException` raised in your effect. Its `error` is a `MetricError`,
which you can match on:

```scala
Metrics[IO].register(ProcessorMetrics.processed).attempt.map {
  case Right(_)                     => "registered"
  case Left(error: MetricException) =>
    error.error match
      case MetricError.AlreadyRegistered(metric) => s"${metric.value} is taken: is the registry shared with another copy of the app?"
      case other                                 => other.message
  case Left(other)                  => other.toString
}
```

Most services do not catch it. Registration happens at startup, and a service that cannot register its metrics should
not start.

* [Registration errors](#registration-errors)
* [When recording fails](#when-recording-fails)
* [When the measured effect fails](#when-the-measured-effect-fails)
* [The exporter](#the-exporter)
* [Dashboards and alerts](#dashboards-and-alerts)

## Registration errors

| Case | Means |
| --- | --- |
| `AlreadyRegistered` | the registry already has a metric with this name |
| `DomainTooLarge` | the metric would create more series up front than `withPreCreateLimit` allows |
| `SeriesLimitTooLow` | the metric does not fit its `withSeriesLimit` |
| `OverflowLabelsMismatch` | the overflow labels set for this name have other label names |
| `DuplicateLabelValue` | two values of an enumerated label render the same |
| `InvalidLabelName`, `DuplicateLabelName` | a label name Prometheus does not accept, or one used twice |
| `InvalidBuckets` | the bounds given to `Buckets.from` and its siblings; it comes as a `Left` and not as an exception |
| `Rejected` | the backend refused the metric, with its reason |
| `BackendFailure` | the backend threw something else, kept as the `cause` |

`message` explains each in a sentence. For a limit it shows the sum and names the setting to raise. See
[Labels and limits](labels.md#series-created-up-front).

## When recording fails

An update of a registered metric almost never fails. These are the exceptions, each raised in `F` or thrown by
`unsafe`:

| You did | You get |
| --- | --- |
| recorded a label value outside its enumerated list | `NoSuchElementException` |
| added to a gauge of ratio | `IllegalArgumentException` |
| replaced a gauge whose series are created on first use with two keys that render the same | `IllegalArgumentException` |
| needed a new series past the limit, with `Overflow.Reject` | `IllegalStateException` |

With the default `Overflow.Drop`, an update past the limit is
[dropped and counted](labels.md#the-limit-on-series) instead.

## When the measured effect fails

What the timing calls do with the effect they wrap:

| Call | It succeeds | It fails | It is cancelled |
| --- | --- | --- | --- |
| `timed`, `timedBy` | records the time | records the time | records nothing |
| `Measured` | records the time and the outcome | records the time and `failed` | records nothing |
| `track` | one more, then one less | one more, then one less | one more, then one less |
| the HTTP integrations | count the status class | count `5xx` on a server, `failed` on a client | only leave the in-flight gauge |

* **Your error always wins.** It is re-raised as the same instance. If recording fails as well, that second error is
  added to yours as suppressed.
* **If the effect succeeds and recording fails,** the call fails with the recording's error.

[Callbacks read at scrape time](scrape-time.md#when-a-callback-fails) never fail a scrape. Their failures are counted.

## The exporter

`PrometheusExporter.allocated` fails with an `ExporterException` when it cannot listen. It has the `host`, the `port`
and the bind failure as its cause.

## Dashboards and alerts

`Dashboard.render` and `AlertRule` give an `Either` with a `GrafanaError`. It has a `message`, and `toThrowable` for a
build that should stop on it.

| Case | Means |
| --- | --- |
| `InvalidUid` | the `uid` is not 1 to 40 letters, digits, hyphens or underscores |
| `EmptyPanel` | a panel without a query |
| `UnknownLabel` | `.byLabel` or a filter names a label the metric does not have |
| `NotOneLabel` | a filter compares all labels at once and not one field |
| `UnknownLabelValue` | a filter compares with a value outside the label's list |
| `InvalidQuantile` | the quantile is not between 0 and 1 |
| `InvalidThresholds` | threshold values that are not finite and increasing |
| `UnfilteredQuery`, `FixedRateWindow` | a [query of your own](dashboards.md#queries-of-your-own) without the filter, or with a fixed window |
| `UnreachableThreshold` | an [alert](alerts.md#what-is-refused) that could never fire |
| `MissingMarkers` | `MetricsDoc.embedded` found no markers for the table |
