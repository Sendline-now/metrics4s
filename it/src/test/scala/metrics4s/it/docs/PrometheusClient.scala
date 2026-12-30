package metrics4s.it.docs.prometheusclient

import scala.concurrent.duration.FiniteDuration

import cats.effect.IO
import io.prometheus.client.CollectorRegistry
import io.prometheus.metrics.model.registry.PrometheusRegistry
import io.prometheus.metrics.core.metrics.Gauge as PrometheusGauge
import io.prometheus.metrics.simpleclient.bridge.SimpleclientCollector

import metrics4s.*
import metrics4s.testkit.MetricsTestkit
import metrics4s.prometheus.PrometheusMetrics

import metrics4s.runtime.cats.CatsInstances.given

enum Carrier derives LabelValue:
  case Omniva, Dpd

object ShipmentMetrics:
  val sent = Counter("shipments_sent", "Shipments by carrier").labelled[(carrier: Carrier)]

object SharedRegistry:
  val waiting: PrometheusGauge = PrometheusGauge.builder().name("shipments_waiting").help("Shipments waiting for a courier").build()

  def shared(registry: PrometheusRegistry): IO[CounterOf[IO, Long, (carrier: Carrier)]] =
    given Metrics[IO] = PrometheusMetrics[IO](registry) // the registry the application already serves
    Metrics[IO].register(ShipmentMetrics.sent)

object Bridge:
  def join(simpleclient: CollectorRegistry, registry: PrometheusRegistry): SimpleclientCollector =
    SimpleclientCollector.builder().collectorRegistry(simpleclient).register(registry)

object OldCode:
  def onSent(sent: CounterOf.Unsafe[Long, (carrier: Carrier)]): Runnable =
    () => sent.inc((carrier = Carrier.Dpd))

enum Method derives LabelValue:
  case Get, Post

object Method:
  val upperCase: LabelValue[Method] = LabelValue.enumerated(Method.values)(_.toString.toUpperCase)

enum Region derives LabelValue:
  case EuNorth

object KeptNames:
  val clientDefaults = Buckets(0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10)

  val lastRun = Gauge.seconds("import_last_success_timestamp_seconds", "When the last import ended")
  val latency = Histogram.sizes("partner_latency_milliseconds", "Latency of the partner's API", Buckets(10, 100, 1000))
  val byShop  = Counter("imports", "Finished imports").labelled[(region: Region)]

  val asBefore = ShipmentMetrics.sent.withoutPreCreation

  def record(lastRun: GaugeOf[IO, FiniteDuration, NoLabels], latency: HistogramOf[IO, Long, NoLabels]): IO[Unit] =
    IO.realTime.flatMap(lastRun.set(_)) >> latency.observe(120)

object Tests:
  def processed(registry: PrometheusRegistry): Option[Double] =
    MetricsTestkit.of(registry).value(After.OrderMetrics.processed, (result = After.Result.Ok))
