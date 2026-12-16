# Alerts

[← back to the README](../README.md) · [all guides](README.md)

`AlertRule` in `metrics4s-grafana` writes Prometheus alerting rules from the definitions:

```scala
val rules: Either[GrafanaError, String] =
  for
    errors  <- AlertRule.shareAbove("HighErrors", ProcessorMetrics.processed, Ratio(0.05))(_ === Outcome.Error)
    latency <- AlertRule.quantileAbove("SlowJobs", ProcessorMetrics.processTime, 0.99, 1.second)
  yield AlertRule.render("processor", List(errors, latency), hold = 1.minute, severity = "warning")
```

Save the result as a rule file and list it under `rule_files` in the Prometheus configuration. It is JSON, which
Prometheus accepts as YAML. Check it with `promtool check rules rules.yml`.

* [The rules](#the-rules)
* [Rendering](#rendering)
* [What is refused](#what-is-refused)
* [Alerts worth having](#alerts-worth-having)

## The rules

| Rule | Fires when | Takes |
| --- | --- | --- |
| `shareAbove(name, counter, fraction)(condition)` | the matching part of the rate is above the fraction | a counter of `Long` |
| `quantileAbove(name, histogram, quantile, threshold)` | the quantile is above the threshold | a histogram of seconds |
| `rateAbove(name, counter, perSecond)` | the rate per second is above the number | a counter of `Long` |
| `gaugeAbove(name, gauge, threshold)` | the value is above the number | a plain `Gauge` |

* Rates are taken over five minutes.
* The first three are grouped by `job`. A gauge rule keeps the labels of its series.
* `shareAbove` and `quantileAbove` fire only while there is traffic.
* The condition of `shareAbove` is written like a dashboard filter, see
  [Grouping and filtering](dashboards.md#grouping-and-filtering).

`rule.expression` is the PromQL, if you keep your rule files in another tool.

## Rendering

`AlertRule.render(group, rules, hold, severity)` writes one group. `hold` becomes `for`, the time the condition must last
before the alert fires, and must be a positive number of whole seconds. `severity` becomes a label and is `warning` by
default.

## What is refused

`shareAbove` and `quantileAbove` give a `Left` with a [`GrafanaError`](errors.md#dashboards-and-alerts):

* `UnreachableThreshold` for a rule that could never fire: a share of 100% or more, or a quantile at or above the last
  bucket, which is the most Prometheus reports;
* `InvalidQuantile` for a quantile that is not between 0 and 1;
* the errors of a wrong condition, the same as on a panel.

Mistakes in plain arguments throw an `IllegalArgumentException`: a name that is not letters, digits and underscores, a
negative time or rate, an empty group, or two rules with one name.

## Alerts worth having

The library counts the data it had to leave out. Both series should stay at zero or absent:

* `metrics4s_callback_errors_total`: a [callback](scrape-time.md#when-a-callback-fails) fails.
* `metrics4s_dropped_updates_total`: a metric reached its [series limit](labels.md#the-limit-on-series).
