# Runtimes

[← back to the README](../README.md) · [all guides](README.md)

The definitions and the calls are the same on every runtime. What changes is the module, the `given` import and the way
a resource is opened. This is one small service on each. The imports are in
[`Runtimes.scala`](../it/src/test/scala/metrics4s/it/docs/Runtimes.scala).

`cats-effect`:

```scala
def service(registry: PrometheusRegistry): Resource[IO, Unit] =
  given Metrics[IO] = PrometheusMetrics[IO](registry)

  for
    _         <- PrometheusExporter.allocated[IO]("127.0.0.1", 9090, registry).toResource
    _         <- CatsRuntimeMetrics.resource[IO]()
    processed <- Resource.eval(Metrics[IO].register(ProcessorMetrics.processed))
    _         <- Resource.eval(processed.inc(Outcome.Ok))
  yield ()
```

`ZIO`:

```scala
def service(registry: PrometheusRegistry): ZIO[Scope, Throwable, Unit] =
  given Metrics[Task] = PrometheusMetrics[Task](registry)

  for
    _         <- PrometheusExporter.allocated[Task]("127.0.0.1", 9090, registry).toScoped
    _         <- ZioRuntimeMetrics.scoped
    processed <- Metrics[Task].register(ProcessorMetrics.processed)
    _         <- processed.inc(Outcome.Ok)
  yield ()
```

`Kyo`:

```scala
def service(registry: PrometheusRegistry): Unit < (Scope & Async & Abort[Throwable]) =
  given Metrics[KIO] = PrometheusMetrics[KIO](registry)

  for
    _         <- PrometheusExporter.allocated[KIO]("127.0.0.1", 9090, registry).toScope
    _         <- KyoRuntimeMetrics.scoped
    processed <- Metrics[KIO].register(ProcessorMetrics.processed)
    _         <- processed.inc(Outcome.Ok)
  yield ()
```

`rapid`:

```scala
def service(registry: PrometheusRegistry): Task[Unit] =
  given Metrics[Task] = PrometheusMetrics[Task](registry)

  PrometheusExporter.allocated[Task]("127.0.0.1", 9090, registry).use { _ =>
    Metrics[Task].register(ProcessorMetrics.processed).flatMap(_.inc(Outcome.Ok))
  }
```

`ox`, inside a `supervised` scope:

```scala
def service(registry: PrometheusRegistry)(using Ox): Unit =
  given Metrics[Direct] = PrometheusMetrics[Direct](registry)

  val _         = PrometheusExporter.allocated[Direct]("127.0.0.1", 9090, registry).toScope
  val processed = Metrics[Direct].register(ProcessorMetrics.processed)
  processed.inc(Outcome.Ok)
```

* [Instances](#instances)
* [Resources](#resources)
* [Runtime metrics](#runtime-metrics)
* [Notes on each runtime](#notes-on-each-runtime)
* [A runtime of your own](#a-runtime-of-your-own)

## Instances

| Runtime | Module | Effect | Import | JDK |
| --- | --- | --- | --- | --- |
| cats-effect | `metrics4s-cats` | any `F` with `Sync` | `metrics4s.runtime.cats.CatsInstances.given` | 17 |
| ZIO | `metrics4s-zio` | `zio.Task` | `metrics4s.runtime.zio.ZioInstances.given` | 17 |
| Kyo | `metrics4s-kyo` | `KIO`, which is `A < (Async & Abort[Throwable])` | `metrics4s.runtime.kyo.KyoInstances.given` | 25 |
| rapid | `metrics4s-rapid` | `rapid.Task` | `metrics4s.runtime.rapid.RapidInstances.given` | 21 |
| ox | `metrics4s-ox` | `Direct[A]`, which is `Ox ?=> A` | `metrics4s.runtime.ox.OxInstances.given` | 21 |

On cats-effect, `observeAllF` and the runtime metrics need `Async`. Everything else in the core needs only `Sync`.

## Resources

The exporter, scrape-time callbacks and scoped metrics all have something to release. Each is an `Allocated[F, A]`,
which the runtime turns into its own resource:

| Runtime | Adapter | Gives | Import |
| --- | --- | --- | --- |
| cats-effect | `allocated.toResource` | `Resource[F, A]` | `metrics4s.runtime.cats.syntax.given` |
| ZIO | `allocated.toScoped` | `ZIO[Scope, Throwable, A]` | `metrics4s.runtime.zio.syntax.given` |
| Kyo | `allocated.toScope` | `A < (Scope & Async & Abort[Throwable])` | `metrics4s.runtime.kyo.syntax.given` |
| rapid | `allocated.use(f)` | `Task[B]` | none |
| ox | `allocated.toScope` | the value, released when the scope ends | `metrics4s.runtime.ox.syntax.given` |

`use` works on every runtime. `Allocated` also has `map` and `flatMap`, and what they combine is released in reverse
order.

## Runtime metrics

Every module but those of rapid and ox exports metrics of the runtime itself, and [`Rows`](dashboards.md#shared-rows) has a dashboard
row for them.

| Runtime | Start them with | Families |
| --- | --- | --- |
| cats-effect | `CatsRuntimeMetrics.resource()` | `cats_effect_compute_threads*`, `cats_effect_fibers{state}`, `cats_effect_worker_*{worker}`, `cats_effect_timers_*{worker}`, `cats_effect_cpu_starvation_total`, `cats_effect_cpu_starvation_clock_drift_seconds` |
| ZIO | `ZioRuntimeMetrics.scoped` | `zio_executor_*{executor}` for the default and the blocking executor, `zio_fibers{state}`, `zio_fibers_started_total`, `zio_fibers_ended_total{outcome}` |
| Kyo | `KyoRuntimeMetrics.scoped` | `kyo_scheduler_*`, `kyo_worker_*{worker}` |
| rapid | none | rapid exposes no scheduler state |
| ox | none | ox runs on virtual threads and has no scheduler of its own |

## Notes on each runtime

* **cats-effect:** the clock drift is sampled by a fiber, with the interval of the starvation check. cats-effect 3.7.2
  counts a timer that fires on its own thread twice in `cats_effect_timers_executed_total`, and
  `cats_effect_timers_canceled_total` lags behind.
* **ZIO:** a `Supervisor` counts the fibers, so only the ones started after the metrics are registered are counted.
* **Kyo:** everything is read from one `Scheduler.status()` per scrape. Kyo does not wait for the finalizers of a
  cancelled fiber, so they may finish after the cancellation returns.
* **rapid:** cancelling interrupts a thread, so the library treats an `InterruptedException` as a cancellation.
* **ox:** a call runs where it is written. Under `-Wvalue-discard` drop a result with `val _ =`: the usual `: Unit` does
  not silence the compiler here. A callback of `observeAllF` runs in a scope of its own, on a thread of its own.

## A runtime of your own

`metrics4s.Effect` is `bridge4s.Effect`. A runtime is a `given Effect[F]` and, for `observeAllF`, a `given Dispatch[F]`. The five instances pass one shared
`EffectSuite`: exit cases, finalizer errors, brackets, resources, and a `Dispatch` that times out and cancels what it
gave up on. [CONTRIBUTING.md](../CONTRIBUTING.md#adding-a-runtime) explains how to add another.
