# Defining metrics

[← back to the README](../README.md) · [all guides](README.md)

A definition is a name, a help text and, for most metrics, a unit. The compiler checks them where they are written:

```scala
object CacheMetrics:
  val hits      = Counter("cache_hits", "Lookups answered from the cache")
  val readBytes = Counter.bytes("cache_read_bytes", "Bytes read from the cache")
  val usage     = Gauge.ratio("cache_usage_ratio", "Used part of the cache")
  val loadTime  = Histogram.seconds("cache_load_seconds", "Time to load an entry", Buckets.Fast)
  val batchSize = Histogram.sizes("cache_batch_entries", "Entries loaded in one batch", Buckets.Sizes)
```

* [Constructors](#constructors)
* [Names](#names)
* [Units](#units)
* [Buckets](#buckets)
* [Info metrics](#info-metrics)
* [Comparing two versions](#comparing-two-versions)

## Constructors

| Constructor | Name must | Records | Exposed as |
| --- | --- | --- | --- |
| `Counter` | not end with `_seconds`, `_bytes` | `Long` | `<name>_total` |
| `Counter.seconds`, `Counter.bytes` | end with the unit | `FiniteDuration`, `ByteCount` | `<name>_total` |
| `Gauge` | not end with `_seconds`, `_bytes`, `_ratio` | `Double` | `<name>` |
| `Gauge.seconds`, `Gauge.bytes`, `Gauge.ratio` | end with the unit | `FiniteDuration`, `Long`, `Ratio` | `<name>` |
| `Histogram.seconds`, `Histogram.bytes` | end with the unit | `FiniteDuration`, `Long` | `_bucket`, `_sum`, `_count` |
| `Histogram.sizes` | not end with `_seconds`, `_bytes` | `Long` | `_bucket`, `_sum`, `_count` |
| `Info` | not end with `_seconds`, `_bytes`, `_ratio` | its labels | `<name>_info`, always `1` |

A definition has no labels until you add them with `.labelled[L]`. See [Labels and limits](labels.md).

## Names

The name and the help text are literals, and a wrong one does not compile. The error says why:

```
Invalid metric name "processor_items_total": it must not end with _total: every counter is exposed with _total added
```

The rules:

* A name is snake case: lowercase letters, digits and single underscores, starting with a letter.
* It does not end with a suffix the exposition format adds itself: `_total`, `_bucket`, `_count`, `_sum`, `_created`
  or `_info`.
* It ends with the unit when the constructor has one, and not with a unit when the constructor has none.
* The help text is not empty.

## Units

The unit is in the type, so nobody records milliseconds into a metric of seconds:

```scala
_ <- hits.inc()
_ <- readBytes.add(ByteCount(4096))
_ <- usage.set(Ratio(0.4))
_ <- loadTime.observe(3.millis)
_ <- batchSize.observe(120)
```

* **Seconds** take a `FiniteDuration`.
* **Bytes** take a `ByteCount` on a counter, which is never negative, and a `Long` on a gauge or a histogram.
* **A ratio** is a gauge between 0 and 1, and dashboards draw it as a percentage. It can only be `set`: adding to it
  fails with an `IllegalArgumentException`.

`Ratio(value)` and `ByteCount(value)` throw on a value out of range. `Ratio.from` and `ByteCount.from` give an
`Option` instead. For a measurement with no such bounds, use a plain `Gauge`.

## Buckets

```scala
val written  = Buckets(0.1, 0.5, 1)
val tenths   = Buckets.linear(0.1, 0.1, 10)      // 0.1, 0.2, ... 1.0
val doubling = Buckets.exponential(0.001, 2, 12) // 0.001, 0.002, ... 2.048
val computed = Buckets.from(configured)          // Either[MetricError, Buckets]
```

The first three take literals and are checked by the compiler. Bounds must be finite, positive and strictly
increasing. `Buckets.linear` and `Buckets.exponential` generate up to 100 bounds, without the noise of floating-point
sums. For computed values there are `Buckets.linearFrom` and `Buckets.exponentialFrom`, which give an `Either` like
`Buckets.from`.

Three sets are ready to use:

| Set | Bounds | For |
| --- | --- | --- |
| `Buckets.Fast` | 10, from 1 ms to 1 s | a cache, a local call |
| `Buckets.Normal` | 12, from 5 ms to 30 s | a request, a job |
| `Buckets.Sizes` | 11, from 1 to 2500 | `Histogram.sizes` |

Prometheus never reports a quantile above the last bound, so choose one above the slowest time you care about.

Histograms are always classic, not native. [DESIGN.md](../DESIGN.md#histograms-are-classic) says why.

## Info metrics

An info metric carries facts and not a number: the build's version, the stage, a configuration. Its value is always
`1`, and its labels are what a dashboard shows:

```scala
val build = Info("processor_build", "The build that runs").labelled[(version: Version, stage: Stage)]

Metrics[IO].register(build).flatMap(_.set((version = Version(BuildInfo.version), stage = Stage.Prod)))
```

`set` replaces the previous labels, so one copy of a service shows one series. A version cannot be listed in advance,
so its label is [`LabelValue.bounded`](labels.md#label-values). `Stat.info(build)(_.version)` shows it on a dashboard.

## Comparing two versions

`MetricSchema` tells you what a change of definitions does to the exported metrics:

```scala
MetricSchema.of(released*).diff(MetricSchema.of(current*))
```

Each `Change` has the metric's name, what it was `before` and what it is `after`. An added metric has no `before`, a
removed one has no `after`, and a renamed one shows up as both. The comparison covers the kind, the unit, the label
names in their order, the values of enumerated labels and the buckets. It leaves out help texts and pre-creation.
