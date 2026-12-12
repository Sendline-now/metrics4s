package metrics4s.it.docs.recipes.route

import cats.effect.IO
import org.http4s.HttpRoutes
import io.prometheus.metrics.model.registry.PrometheusRegistry

import metrics4s.http4s.Http4sExporter
import metrics4s.prometheus.PrometheusScrape

def metricsRoutes(registry: PrometheusRegistry): HttpRoutes[IO] =
  Http4sExporter.routes[IO](PrometheusScrape.text(registry))
