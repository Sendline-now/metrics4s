# Dashboards

[← back to the README](../README.md) · [all guides](README.md)

`metrics4s-grafana` builds a Grafana dashboard from the definitions. The names, labels and units come from them, so a
panel cannot read a metric that was renamed:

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

dashboard.render     // Either[GrafanaError, String]
dashboard.writeTo(Paths.get("metrics"))
```

* [The dashboard](#the-dashboard)
* [Panels](#panels)
* [Stats](#stats)
* [Grouping and filtering](#grouping-and-filtering)
* [Shared rows](#shared-rows)
* [Queries of your own](#queries-of-your-own)
* [Outside Kubernetes](#outside-kubernetes)
* [Keeping it in the repository](#keeping-it-in-the-repository)
* [A table of metrics](#a-table-of-metrics)

## The dashboard

The arguments are the `uid`, the title, the group and the services. The group becomes a tag, and the dashboards of one
group link to each other. The service filter is a regular expression over the `service` label.

`render` gives the JSON or a `GrafanaError`. `writeTo(directory)` writes `<uid>.json` there, replaces an existing file,
and returns its path. A `uid` is 1 to 40 letters, digits, hyphens or underscores.

The generator takes care of:

* a `datasource` variable and no `__inputs`, so the file imports into any Grafana;
* `namespace`, `service` and `pod` variables read from `up`, and every query filtered by all three;
* `$__rate_interval` in every rate, and `sum by (le)` in every quantile;
* a fixed `uid`, unique panel ids, and a grid with nothing overlapping.

## Panels

| Panel | Draws |
| --- | --- |
| `Panel.rate(counter)` | the rate per second |
| `Panel.latency(histogram)` | p50, p95 and p99 |
| `Panel.quantile(histogram, 0.95)` | one quantile |
| `Panel.average(histogram)` | the sum divided by the count |
| `Panel.gauge(gauge, across)` | the value: of each pod by default, or `Pods.Sum` or `Pods.Max` over them |
| `Panel.share(counter)(condition)` | the part of the counter's rate that matches, as a percentage |
| `Panel.custom(title, unit, description)(targets)` | [queries of your own](#queries-of-your-own) |

The title comes from the help text, and the unit from the definition. `.titled`, `.described` and `.withUnit` change
them.

**The axis starts at zero, unless the values can go below it.** A plain gauge, a gauge of seconds and a custom panel
can be negative, so their axis follows the values. A small move of a value that is never negative then looks like a
spike. Add `.fromZero` to such a panel:

```scala
Row("Processing")(
  Panel.rate(ProcessorMetrics.processed).where(_ =!= Outcome.Ok).byAll.titled("Not processed, /s"),
  Panel.share(ProcessorMetrics.processed)(_ === Outcome.Error),
  Panel.quantile(ProcessorMetrics.processTime, 0.95),
  Panel.gauge(ProcessorMetrics.cacheSize).fromZero,
)
```

Do not add it where a value can be negative: that value falls below the edge of the panel.

## Stats

A stat is one number at the top of the dashboard:

| Stat | Shows |
| --- | --- |
| `Stat.podsUp` | how many pods answer the scrape; red below one |
| `Stat.rate(counter)` | the rate per second |
| `Stat.quantile(histogram, 0.95)`, or `Stat.p95(histogram)` | one quantile |
| `Stat.gauge(gauge, across)` | the value, summed over the pods by default |
| `Stat.share(counter)(condition)` | the part of the rate that matches |
| `Stat.info(info)(_.version)` | a label of an [info metric](defining-metrics.md#info-metrics); `Stat.infoBy(info, "version")` takes its name |
| `Stat.custom(title, unit, description)(target)` | a query of your own |

`.withThresholds(Color.Green, 0.01 -> Color.Orange, 0.05 -> Color.Red)` colours a stat by its value: green below 1%,
orange from 1%, red from 5%. The values must be finite and increasing, or `render` fails. Without thresholds a stat is
green. [A recipe](../RECIPES.md#stats-that-show-when-something-is-wrong) has complete ones.

## Grouping and filtering

* **`.by(_.outcome)`** draws a line for each value of a label. A label that does not exist does not compile. `.byAll`
  groups by every label, and `.byLabel("outcome")` takes the name as a string. Stats are not grouped.
* **`.where(_.outcome =!= Outcome.Ok)`** keeps the series whose label matches. The operators are `===`, `=!=`,
  `.in(a, b)` and `.notIn(a, b)`. They compare one label with values of its type, and anything else does not compile.
* For a metric with a single label there is no field to name: `.where(_ =!= Outcome.Ok)`.

Values are rendered by the label's own `LabelValue`, so a renamed enum case cannot silently match nothing. Stats take
the same filters: `Stat.rate(processed).where(_.source === Source.Kafka)` is the rate of one source.

On a dashboard a missing series stays empty, and a share or an average with no traffic is `NaN`. Neither is 0%.

## Shared rows

| Row | Reads |
| --- | --- |
| `Rows.jvm` | [`PrometheusMetrics.jvm`](prometheus.md#jvm-metrics) |
| `Rows.catsEffect`, `Rows.zio`, `Rows.kyo` | the [runtime metrics](runtimes.md#runtime-metrics) |
| `Rows.httpServer`, `Rows.httpClient`, `Rows.sttp`, `Rows.mongo` | the [integrations](integrations.md) |

A row draws nothing until the service exports the metrics it reads.

## Queries of your own

```scala
Panel
  .custom("Items per cache entry, /s", "ops", "Processed items for every entry in the cache.")(
    Target(
      s"sum(${Query.rate("processor_items_total")}) / sum(${Query.selector("processor_cache_entries")})",
      Set("processor_items_total", "processor_cache_entries"),
    )
  )
  .fromZero
```

* `Query.selector(series, matchers*)` and `Query.rate(series, matchers*)` write the filter by namespace, service and
  pod. The second argument of `Target` names the series the query reads, for the drift checks below.
* `render` fails on a query that lacks the filter or uses a fixed rate window. These are checks of the text, not of the
  PromQL, so run a complicated query against a real Prometheus before you rely on it.

## Outside Kubernetes

The default dashboard expects the `namespace`, `service` and `pod` labels of a Kubernetes scrape. For a plain
Prometheus, switch the scope:

```scala
Dashboard("processor", "Line / processor", "line", ServiceFilter.regex("processor"))(row, Row("Cache")(custom)).withScope(DashboardScope.JobInstance)
```

Variables, filters, grouping and legends then use `job` and `instance`, and the service filter selects jobs.

## Keeping it in the repository

Commit the rendered JSON next to the code, and compare it in a test. A metric changed without its dashboard then fails
the build. [A recipe](../RECIPES.md#a-dashboard-kept-in-the-repository) has the tests.

* `dashboard.missingSeries(definitions)` lists the series that the dashboard's own panels and stats read and none of the
  definitions serves. The shared rows are left out, because the library checks them itself.
* `testkit.missingSeries(dashboard)` compares the whole dashboard with a registry, shared rows included. See
  [Testing](testing.md#checking-a-dashboard).
* Both throw on a dashboard that does not render. `checkedMissingSeries` gives an `Either` instead.

## A table of metrics

`MetricsDoc.markdown(definitions*)` writes a `Metric | Type | Labels | What` table, with the values of enumerated
labels listed.

`MetricsDoc.embedded(document, definitions)` puts the table into a document, between `<!-- metrics4s:table -->` and
`<!-- /metrics4s:table -->` or markers of your own, and leaves the rest alone. A document that is up to date comes back
unchanged, which makes the test for it one line.
