# Labels and limits

[← back to the README](../README.md) · [all guides](README.md)

Labels are added with `.labelled[L]`, and their values come from a closed set:

```scala
enum Source derives LabelValue:
  case Kafka, Rabbit

final case class ByOutcome(outcome: Outcome, source: Source) derives Labels

val bySource = Counter("processor_source_items", "Items by outcome and source").labelled[ByOutcome]
val skipped  = Counter("processor_skipped", "Skipped items by reason").labelled[(reason: SkipReason)]
```

* [Label names](#label-names)
* [Label values](#label-values)
* [Series created up front](#series-created-up-front)
* [The limit on series](#the-limit-on-series)

## Label names

* **Several labels** are the fields of a case class that `derives Labels`, or of a named tuple, which needs nothing at
  all. A label's name is the field's name in snake case.
* **A single label** can also be the value itself, with its name given once:
  `given Labels[Outcome] = Labels.single("outcome")`. The name is never guessed from the type.

The compiler refuses a field named `le`, `quantile` or `__anything`, and two fields that come to the same name.
Registration checks the names again.

## Label values

| You have | Write |
| --- | --- |
| an enum whose cases take no parameters | `derives LabelValue`; `NotFound` becomes `not_found` |
| an enum that carries its own string, or a list known at startup | `LabelValue.enumerated(values)(render)` |
| a value that is fixed but cannot be listed, such as a version | `LabelValue.bounded(render)` |
| a `Boolean` | nothing, it is `true` or `false` |

An enum with its own strings:

```scala
enum Priority(val value: String):
  case Low  extends Priority("low-priority")
  case High extends Priority("high-priority")

object Priority:
  given LabelValue[Priority] = LabelValue.enumerated(Priority.values)(_.value)
```

[Labels known only at startup](../RECIPES.md#labels-known-only-at-startup) does the same for tenants read from the
configuration.

* **There is no `LabelValue[String]`.** An id, a path or an error message would be a new series forever.
* **A value outside an enumerated list fails the update** with a `NoSuchElementException`. Map unknown values to one of
  your own, such as `other`, before recording.
* **`LabelValue.bounded` is a promise, not a check.** It renders whatever it is given. Only the
  [limit on series](#the-limit-on-series) stops a mistake.
* Registration fails when two values of an enumerated label render the same.

Label values are visible to anyone who can scrape the service. Keep personal data and secrets out of them.

## Series created up front

When every label is enumerated, registration creates every combination at zero. A metric without labels is created at
zero too. Panels have data right after a release, and `rate()` sees the first error as a change from zero. Labels with
a bounded value get their series on first use.

This costs series. A counter or a gauge spends one on each combination. A histogram spends its buckets, `+Inf`, `_sum`
and `_count`, which is 15 with `Buckets.Normal`. One metric may create 10 000 series this way. A metric over the limit
fails registration, and the error shows the sum:

```
http_server_request_seconds: 700 route x 15 series each = 10500 series, more than the 10000 a metric creates up front
```

Raise the limit with `MetricsConfig.default.withPreCreateLimit(50000)`, or choose another mode for the definition with
`.withPreCreation`:

| `PreCreation` | Within the limit | Over the limit |
| --- | --- | --- |
| `Always`, the default | created at zero | registration fails |
| `WithinLimit` | created at zero | created on first use |
| `Never`, also `.withoutPreCreation` | created on first use | created on first use |

`WithinLimit` suits a list that grows with the service, such as routes or tenants.

## The limit on series

A second limit caps how many series a metric may have at all: 100 000 by default. It protects the service and
Prometheus from a bounded label that turns out not to be bounded.

```scala
val config = MetricsConfig.default
  .withSeriesLimit(50000)                      // for every metric
  .withSeriesLimit(calls, 200)                 // for this one
  .withOverflowLabels(calls, Partner("other")) // where its updates go past the limit
```

Pass it as the second argument: `PrometheusMetrics[IO](registry, config)`.

What happens to an update that needs a new series past the limit:

| Choice | Effect |
| --- | --- |
| `Overflow.Drop`, the default | the update is dropped and counted |
| `.withOverflow(Overflow.Reject)` | the update fails with an `IllegalStateException` |
| `.withOverflowLabels(metric, labels)` | the update goes to the labels you set aside; their series is created at registration and counts towards the limit |

Series that already exist keep working in all three.

* **Alert on `metrics4s_dropped_updates_total{metric}`.** It appears with the first dropped update.
  `metrics.droppedUpdates` is the same count in code, for all metrics of one `Metrics` instance together.
* The limit counts series the same way, so a histogram with `Buckets.Normal` and a limit of 200 has room for 13
  combinations. A limit below one combination fails registration.
* Both limits apply to series created up front. A metric over the lower of the two behaves as its `PreCreation` says.
* A limit and overflow labels belong to the metric's name, so they hold for a relabelled definition too. Overflow
  labels with other label names fail registration.
* Only counters and histograms can have overflow labels.
* Info metrics and [scrape-time callbacks](scrape-time.md) are not limited.

[Errors](errors.md#registration-errors) lists the error for each case.
