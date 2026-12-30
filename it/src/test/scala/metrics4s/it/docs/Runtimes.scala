package metrics4s.it.docs.runtimes

import io.prometheus.metrics.model.registry.PrometheusRegistry

import metrics4s.Metrics
import metrics4s.it.docs.quickstart.{Outcome, ProcessorMetrics}
import metrics4s.prometheus.{PrometheusExporter, PrometheusMetrics}

object CatsService:
  import cats.effect.{IO, Resource}
  import metrics4s.runtime.cats.CatsRuntimeMetrics

  import metrics4s.runtime.cats.syntax.given
  import metrics4s.runtime.cats.CatsInstances.given

  def service(registry: PrometheusRegistry): Resource[IO, Unit] =
    given Metrics[IO] = PrometheusMetrics[IO](registry)

    for
      _         <- PrometheusExporter.allocated[IO]("127.0.0.1", 9090, registry).toResource
      _         <- CatsRuntimeMetrics.resource[IO]()
      processed <- Resource.eval(Metrics[IO].register(ProcessorMetrics.processed))
      _         <- Resource.eval(processed.inc(Outcome.Ok))
    yield ()

object ZioService:
  import zio.{Scope, Task, ZIO}
  import metrics4s.runtime.zio.ZioRuntimeMetrics

  import metrics4s.runtime.zio.syntax.given
  import metrics4s.runtime.zio.ZioInstances.given

  def service(registry: PrometheusRegistry): ZIO[Scope, Throwable, Unit] =
    given Metrics[Task] = PrometheusMetrics[Task](registry)

    for
      _         <- PrometheusExporter.allocated[Task]("127.0.0.1", 9090, registry).toScoped
      _         <- ZioRuntimeMetrics.scoped
      processed <- Metrics[Task].register(ProcessorMetrics.processed)
      _         <- processed.inc(Outcome.Ok)
    yield ()

object KyoService:
  import kyo.*
  import metrics4s.runtime.kyo.{KIO, KyoRuntimeMetrics}

  import metrics4s.runtime.kyo.syntax.given
  import metrics4s.runtime.kyo.KyoInstances.given

  def service(registry: PrometheusRegistry): Unit < (Scope & Async & Abort[Throwable]) =
    given Metrics[KIO] = PrometheusMetrics[KIO](registry)

    for
      _         <- PrometheusExporter.allocated[KIO]("127.0.0.1", 9090, registry).toScope
      _         <- KyoRuntimeMetrics.scoped
      processed <- Metrics[KIO].register(ProcessorMetrics.processed)
      _         <- processed.inc(Outcome.Ok)
    yield ()

object RapidService:
  import rapid.Task

  import metrics4s.runtime.rapid.RapidInstances.given

  def service(registry: PrometheusRegistry): Task[Unit] =
    given Metrics[Task] = PrometheusMetrics[Task](registry)

    PrometheusExporter.allocated[Task]("127.0.0.1", 9090, registry).use { _ =>
      Metrics[Task].register(ProcessorMetrics.processed).flatMap(_.inc(Outcome.Ok))
    }

object OxService:
  import ox.Ox
  import metrics4s.runtime.ox.Direct

  import metrics4s.runtime.ox.syntax.given
  import metrics4s.runtime.ox.OxInstances.given

  def service(registry: PrometheusRegistry)(using Ox): Unit =
    given Metrics[Direct] = PrometheusMetrics[Direct](registry)

    val _         = PrometheusExporter.allocated[Direct]("127.0.0.1", 9090, registry).toScope
    val processed = Metrics[Direct].register(ProcessorMetrics.processed)
    processed.inc(Outcome.Ok)
