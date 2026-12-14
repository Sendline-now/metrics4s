# Moving from 1.x to 2.0.0

Recompile all modules together. Keep the old metric definitions
available during review and compare `MetricSchema.of(oldDefinitions*).diff(MetricSchema.of(newDefinitions*))`.
An addition has no `before`, a removal has no `after`, and a rename appears as both. The entries retain kind, unit,
ordered label names and domains, and the finite classic bucket bounds. Help text and registration policy are excluded.

## Before rolling out

1. Check target dashboards, recording rules, alerts and retention for renamed series. A unit change deserves a new
   name. An added label changes the grouping in queries. Avoid aggregating different bucket layouts across versions.
2. For sttp, replace `http_client_request_seconds` with `http_client_response_handling_seconds` including
   `_count`, `_sum` and `_bucket`. Use `SttpMetrics.allocated` or `SttpMetrics.register` and `Rows.sttp`,
   and `SttpMetrics.definitions` where `HttpClientMetrics.definitions` described an sttp client.
   The listener ends at response handling. This includes a slow body when the response decoder consumes it.
   An escaped lazy stream can outlive the measurement. The http4s client still measures time to headers.
   Both integrations use the same request and in-flight family names. Use separate registries if installing both.
3. Change byte counters to `counter.add(ByteCount(bytes))` and ratio gauges to `gauge.set(Ratio(value))`.
   The constructors reject negative counts and values outside [0, 1] respectively. Use `.from` for an Option.
   Ratio gauges reject additive updates. For an unbounded measurement choose a regular Double gauge.
4. Check registration limits and exclude user IDs, raw paths and error messages from labels. A rendered label value
   can be public to anyone with scrape access. Redact sensitive input before recording.
5. Regenerate dashboards kept in the repository. A panel of a plain or seconds gauge and a custom panel no longer
   start at zero, because their values can be negative. All other panels and the shared rows still do.
   Since `2.1.0`, `.fromZero` brings the zero back where the values are never negative.
6. HTTP metrics whose routes or operations exceed the startup allowance used to fail registration. They now register
   and create each series on first use, so their panels have no zeros until then.

## Registration, limits and replacement

`metrics.allocated(definition)` and `metrics.allocatedAll((a, b))` return an `Allocated` handle. Use `.use` or a
runtime adapter. Release unregisters in reverse order. The same scope is available on HTTP, Tapir, sttp and MongoDB
recorders. Manual `register`, `registerAll` and `registerAs` keep successful registrations until unregistered.
A failed product constructor rolls back its new registrations. Do not record after release or clear a live registry.

The default startup allowance is 10,000 series per definition. The separate active budget is 100,000 per recorded
counter, gauge or histogram. A histogram spends its finite bounds plus three for each label combination. At least
one combination must fit. Info and scrape-time callbacks have separate lifetimes and are outside this budget.
Use `MetricsConfig.default.withSeriesLimit(5000).withSeriesLimit(duration, 20000)`. An override follows the metric
name across relabelling. To skip pre-creation of a large finite domain, use `PreCreation.WithinLimit`.

| Policy | On registration | Missing keys in a successful gauge replacement |
| --- | --- | --- |
| Always with a finite domain | Create all or fail if either limit is exceeded | Reset to zero |
| WithinLimit with a finite domain | Create all if both limits fit, otherwise create lazily | Reset if pre-created, otherwise remove |
| Never or a non-enumerable domain | Create on first use | Remove |

Concurrent dynamic gauge `set` and `replace` serialize. A scrape can see an intermediate snapshot. Avoid mixing
`track` with snapshot replacement for the same gauge. Dynamic keys that render to the same labels are rejected
in a single replacement.

* `Overflow.Drop` skips new series at capacity. Alert on `metrics4s_dropped_updates_total{metric}`, which
  appears with the first dropped update, or read the cumulative `metrics.droppedUpdates` of the Metrics instance.
  Existing keys still work. For oversized replacements the retained keys take precedence and map iteration decides
  which new keys fit.
* `withOverflow(Overflow.Reject)` raises an exception. An oversized replacement fails before removing old keys.
* `withOverflowLabels(counter, other)` reserves one combination within the budget and routes excess updates to it.
  It applies by metric name. A metric registered with other label names fails with
  `MetricError.OverflowLabelsMismatch`. Only counters and histograms support this.
* A limit that is in the way of registration fails with `MetricError.SeriesLimitTooLow` for `withSeriesLimit` and with
  `MetricError.DomainTooLarge` for `withPreCreateLimit`. An exhaustive match on `MetricError` needs the new cases.
* A backend of your own no longer has to implement `Series.labelValues`. It can implement `droppedUpdates` to export
  the drops.

## Failures

| Operation | Success | Application failure | Recording failure | Cancellation |
| --- | --- | --- | --- | --- |
| timedBy and Measured | Record and return value | Record and rethrow original | Raise on success, suppress on original failure | No completed measurement when canceled before the result |
| timed | Record elapsed time | Record and rethrow | Finalizer failure propagates on success and is suppressed on failure | Skip recording |
| track | Increment then decrement | Decrement on exit | Acquisition failure skips work | Decrement on exit |
| HTTP | Finish once at the integration boundary | Server error or failed client request | Registration and backend errors can propagate | Before completion, decrement without adding an outcome |
| Prometheus callback | Report the snapshot | Omit a failing batch | Inspect metrics4s_callback_errors_total on the next scrape | Use a timeout for effectful reads |

Callbacks run on the scrape path. Use `observeAllF` with a timeout and bound concurrency at the data source.
For expensive data, refresh a snapshot periodically and export its age. A stale value and a true zero are distinct.

## Dashboards and alert rules

Choose Kubernetes or `DashboardScope.JobInstance` with `dashboard.withScope`. The latter uses job and instance
selectors, variables, grouping and legends. Use `Query.selector` and `Query.rate` to scope custom targets.
The built-in checks are conservative string checks. Execute custom PromQL against Prometheus in CI.
`checkedReads` and `checkedMissingSeries` propagate validation errors. The convenience methods throw on invalid input.
Dashboard UIDs accept 1–40 ASCII letters, digits, dashes or underscores. Writing a valid UID replaces its JSON file.
`AlertRule` returns `GrafanaError.UnreachableThreshold` for a rule that could never fire: a share of 100% or more, or a
latency at or above the highest bucket, which is the most a quantile can report.

The following example uses the processor definitions from the integration suite.

```scala
import scala.concurrent.duration.given
import metrics4s.Ratio
import metrics4s.grafana.*
import metrics4s.it.{Outcome, ProcessorMetrics}

val rules = for
  errors <- AlertRule.shareAbove("HighErrors", ProcessorMetrics.processed, Ratio(0.05))(_.outcome === Outcome.Error)
  latency <- AlertRule.quantileAbove("SlowJobs", ProcessorMetrics.processTime, 0.99, 1.second)
yield AlertRule.render("processor", List(errors, latency), 1.minute, "warning")
```

Save the resulting JSON as a Prometheus rule file. Prometheus accepts it as YAML. Validate with
`promtool check rules rules.yml`. Share and latency rules use a five-minute rate window, group by job and require
positive traffic. Gauge rules retain their labels. On dashboards, a missing series stays absent and a 0/0 share or
mean returns NaN. Keep the no-data display distinct from 0%.
