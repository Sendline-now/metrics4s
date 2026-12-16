# Reading at scrape time

[← back to the README](../README.md) · [all guides](README.md)

Some values are easier to read when Prometheus asks than to keep up to date: the size of a map, the state of a pool.
Pass a function, and it runs on every scrape:

```scala
Metrics[IO].observe(cacheSize)(_.report(cache.size.toDouble))

Metrics[IO].observeAll(scheduler.status())(                  // one read per scrape, several metrics
  Observation(workers)((status, out) => out.report(status.workers.toDouble)),
  Observation(load)((status, out) => out.report(status.load)),
)

Metrics[IO].observeAllF(queue.size, timeout = 1.second)(      // a value only available in F
  Observation(queueSize)((size, out) => out.report(size.toDouble))
)
```

| Call | Use it for |
| --- | --- |
| `observe` | one metric |
| `observeAll` | several metrics that come from one read, so that they agree |
| `observeAllF` | a value that is only available in the effect |

Counters and gauges can be read this way, histograms cannot. For a labelled metric, call `out.report(labels, value)`
once for each combination.

* [The callback's lifetime](#the-callbacks-lifetime)
* [What a callback must be](#what-a-callback-must-be)
* [When a callback fails](#when-a-callback-fails)

## The callback's lifetime

Each call gives an `Allocated[F, Unit]`. Nothing is registered until you open it, with `.toResource`, `.toScoped`,
`.toScope` or `.use`, depending on the runtime. Closing it unregisters the metrics. See
[Runtimes](runtimes.md#resources).

## What a callback must be

A callback runs on the thread that serves the scrape.

* **Thread-safe.** Two scrapes can run at once.
* **Fast.** A slow callback delays every other metric on the page. For data that is expensive to compute, refresh it in
  the background, report the last result, and export its age as another gauge. Otherwise nobody can tell a stale value
  from a fresh one.
* **Bounded.** `observeAllF` takes a timeout and cancels the effect when it runs out. `observe` and `observeAll` have
  none.

## When a callback fails

A callback that throws, or an effect that runs past its timeout, does not break the scrape. Its metrics are left out of
that scrape, and `metrics4s_callback_errors_total{metric="<first metric>"}` counts it. With `observeAll` and
`observeAllF` the metrics of one call are left out together, and the label is the first of them.

The counter is there at zero from the moment the callback is registered, so you can alert on it. It is read in the same
scrape as the callbacks it counts, so a scrape shows the failures up to the one before it.
