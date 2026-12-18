# Recording

[← back to the README](../README.md) · [all guides](README.md)

Registering a definition gives an instrument, and the instrument records in your effect:

```scala
for
  (processed, processTime, cacheSize) <-
    Metrics[IO].registerAll((ProcessorMetrics.processed, ProcessorMetrics.processTime, ProcessorMetrics.cacheSize))
  _ <- processTime.timed(handle(item)) // records how long handle(item) took
  _ <- processed.inc(Outcome.Ok)       // only an Outcome fits
  _ <- cacheSize.set(42)
yield ()
```

* [Registering](#registering)
* [Updating](#updating)
* [Timing an effect](#timing-an-effect)
* [Measuring an operation](#measuring-an-operation)
* [Replacing a whole gauge](#replacing-a-whole-gauge)
* [Outside the effect](#outside-the-effect)
* [Metrics that end with a scope](#metrics-that-end-with-a-scope)

## Registering

| Call | Gives |
| --- | --- |
| `register(definition)` | one instrument |
| `registerAll((a, b))` | a tuple of instruments |
| `registerAs[P]((x = a, y = b))` | a case class of instruments |
| `allocated(definition)`, `allocatedAll((a, b))` | the same, [unregistered when a scope ends](#metrics-that-end-with-a-scope) |

Registering several is all or nothing: if one fails, the ones already done are unregistered. A failure is a
`MetricException` raised in `F`, see [Errors](errors.md#registration-errors). Anything in the tuple that is not a
definition does not compile.

With `registerAs` the instruments travel by name and not by position:

```scala
final case class Processing(processed: CounterOf[IO, Long, Outcome], processTime: HistogramOf[IO, FiniteDuration, NoLabels])

Metrics[IO].registerAs[Processing]((processed = ProcessorMetrics.processed, processTime = ProcessorMetrics.processTime))
```

Each name must be a field of the class, in its order, and each field must have the type of the instrument its
definition registers as. Anything else does not compile.

The instrument types are `CounterOf[F, V, L]`, `GaugeOf[F, V, L]`, `HistogramOf[F, V, L]` and `InfoOf[F, L]`: the
effect, the recorded value and the labels.

## Updating

```scala
counter.inc(Outcome.Ok)                    // F[Unit]
counter.add(Outcome.Skipped, 5)
total.inc()                                // a metric without labels
gauge.set(Outcome.Ok, 42)
inFlight.inc(Outcome.Ok); inFlight.dec(Outcome.Ok)
inFlight.track(Outcome.Ok)(fa)             // one more while fa runs, one less once it ends, fails or is cancelled
lastRun.timed(fa)                          // a gauge of seconds keeps how long the last run took
gauge.replace(Map(Outcome.Ok -> 3))        // zero omitted pre-created keys and remove omitted lazy keys
histogram.observe(Outcome.Ok, 250.millis)
histogram.timed(Outcome.Ok)(fa)            // a success and a failure are recorded, a cancellation is not
histogram.timedBy(fa)(result => if result.isRight then Outcome.Ok else Outcome.Error)
counter.unsafe.inc(Outcome.Ok)             // Unit, for code outside F: driver listeners, interceptors
counter.unregister
```

`inc` exists on counters of `Long`. `inc`, `dec` and `track` exist on gauges of `Double`, and `timed` on gauges and
histograms of seconds.

For an enumerated label an update is an array read, with no lookup. What it costs next to the Prometheus client,
Micrometer and OpenTelemetry is in [BENCHMARKS.md](../BENCHMARKS.md).

## Timing an effect

| Call | Labels | Keeps |
| --- | --- | --- |
| `histogram.timed(labels)(fa)` | known before `fa` runs | the time of every run |
| `histogram.timedBy(fa)(labels)` | chosen from how `fa` ended | the time of every run |
| `gauge.timed(labels)(fa)` | known before `fa` runs | the time of the last run |

All three record a success and a failure, and not a cancelled run: the time until somebody gave up is not the time the
operation takes. An error of `fa` is re-raised as it was.

## Measuring an operation

`Measured` times an operation and counts it by outcome in one call. This is the RED pattern: rate, errors, duration.

```scala
val fetch = Measured(fetchTime, fetches, FetchOutcome.Failed)((labels, outcome) => (source = labels.source, outcome = outcome))

fetch.measure((source = Source.Kafka))(repository.find(id))(found => if found.isDefined then FetchOutcome.Found else FetchOutcome.Missing)
```

* The histogram carries the operation's labels. The counter carries those labels and the outcome, and the last
  argument of `Measured` builds the counter's labels from both.
* The outcome of a value comes from the function passed to `measure`.
* An error is counted as `FetchOutcome.Failed` here, and re-raised as it was, the same instance. The metric cannot turn
  a failure into a value.
* A cancellation records nothing.

## Replacing a whole gauge

`gauge.replace(values)` sets a labelled gauge to exactly the given map, for a snapshot that is recomputed as a whole.
What happens to a combination missing from the map depends on how its series was created:

| Series | Missing from the map |
| --- | --- |
| created up front | set to zero |
| created on first use | removed |

* A scrape can see a replacement half done.
* For series created on first use, two keys that render to the same labels fail the replacement.
* Do not use `replace` and `track` on the same gauge. They overwrite each other.
* Past [the series limit](labels.md#the-limit-on-series), keys that already have a series are kept first, and which of
  the new ones fit is not defined. With `Overflow.Reject` the replacement fails and removes nothing.

## Outside the effect

Every instrument has `unsafe`: its plain updates, returning `Unit`. It is for code that does not run in `F`, such as a
driver listener, an interceptor or a Java callback. `timed`, `track`, `replace` and `unregister` exist only in `F`.

## Metrics that end with a scope

`allocated` and `allocatedAll` register metrics for as long as a scope is open, and unregister them in reverse order
when it closes:

```scala
Metrics[IO].allocatedAll((ProcessorMetrics.processed, ProcessorMetrics.processTime)).toResource.use { (processed, processTime) =>
  processTime.timed(job) >> processed.inc(Outcome.Ok)
}
```

Metrics from `register`, `registerAll` and `registerAs` stay until you call `unregister` on each. Most services
register once at startup and never need it.

Nothing exports what an unregistered instrument records, so do not record past the scope. Do not clear a registry that
is in use either. [Runtimes](runtimes.md#resources) shows how each runtime opens a scope.
