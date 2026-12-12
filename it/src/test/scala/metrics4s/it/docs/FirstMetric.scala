package metrics4s.it.docs.quickstart

import cats.effect.{IO, IOApp, Resource}
import io.prometheus.metrics.model.registry.PrometheusRegistry

import metrics4s.Counter
import metrics4s.prometheus.{PrometheusExporter, PrometheusMetrics}

import metrics4s.runtime.cats.syntax.given
import metrics4s.runtime.cats.CatsInstances.given

object FirstMetric extends IOApp.Simple:
  def server(port: Int): Resource[IO, PrometheusExporter] =
    val registry = PrometheusRegistry()
    val metrics  = PrometheusMetrics[IO](registry)
    for
      jobs     <- Resource.eval(metrics.register(Counter("jobs", "Completed jobs")))
      _        <- Resource.eval(jobs.inc())
      exporter <- PrometheusExporter.allocated[IO]("127.0.0.1", port, registry).toResource
    yield exporter

  def run: IO[Unit] = server(9464).use(_ => IO.never)
