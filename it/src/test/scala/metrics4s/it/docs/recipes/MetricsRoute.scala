package metrics4s.it.docs.recipes.route

import cats.effect.IO
import org.http4s.HttpRoutes
import sttp.tapir.server.ServerEndpoint
import io.prometheus.metrics.model.registry.PrometheusRegistry

import metrics4s.http4s.Http4sExporter
import metrics4s.tapir.TapirExporter
import metrics4s.prometheus.PrometheusScrape

import metrics4s.runtime.cats.CatsInstances.given

def metricsRoutes(registry: PrometheusRegistry): HttpRoutes[IO] =
  Http4sExporter.routes[IO](PrometheusScrape.text(registry))

def metricsEndpoint(registry: PrometheusRegistry): ServerEndpoint[Any, IO] =
  TapirExporter.endpoint[IO](PrometheusScrape.text(registry))
