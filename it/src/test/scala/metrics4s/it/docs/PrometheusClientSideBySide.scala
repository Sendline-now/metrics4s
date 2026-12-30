package metrics4s.it.docs.prometheusclient

import cats.effect.{IO, Resource}
import io.prometheus.metrics.model.registry.PrometheusRegistry

final case class Order(id: String, total: Int)

// format: off
object Before:
  import io.prometheus.metrics.core.metrics.*
  import io.prometheus.metrics.exporter.httpserver.HTTPServer
  import io.prometheus.metrics.model.snapshots.Unit as PrometheusUnit

  enum Result(val label: String):
    case Ok       extends Result("ok")
    case Rejected extends Result("rejected")

  final class OrderMetrics(registry: PrometheusRegistry):
    val processed = Counter.builder()
      .name("orders_processed_total")
      .help("Processed orders")
      .labelNames("result")
      .register(registry)

    val duration = Histogram.builder()
      .name("order_processing_seconds")
      .help("Time to process one order")
      .unit(PrometheusUnit.SECONDS)
      .classicUpperBounds(0.01, 0.1, 1, 10)
      .register(registry)

    val inFlight = Gauge.builder()
      .name("orders_in_flight")
      .help("Orders being processed")
      .register(registry)

    Result.values.foreach { result =>
      processed.initLabelValues(result.label)
    }

  def service(
      registry: PrometheusRegistry,
      port: Int,
  ): Resource[IO, OrderMetrics] =
    for
      metrics <- Resource.eval(IO(OrderMetrics(registry)))
      _       <- Resource.fromAutoCloseable(IO.blocking {
                   HTTPServer.builder()
                     .port(port)
                     .registry(registry)
                     .buildAndStart()
                 })
    yield metrics

  def process(metrics: OrderMetrics, order: Order)(
      handle: Order => IO[Result]
  ): IO[Result] =
    IO(metrics.inFlight.inc()).bracket { _ =>
      IO(metrics.duration.startTimer()).flatMap { timer =>
        handle(order).guarantee(
          IO(timer.observeDuration()).void
        )
      }
    }(_ => IO(metrics.inFlight.dec())).flatTap { result =>
      IO(metrics.processed.labelValues(result.label).inc())
    }
end Before

object After:
  import metrics4s.*
  import metrics4s.prometheus.*
  import metrics4s.runtime.cats.syntax.given
  import metrics4s.runtime.cats.CatsInstances.given
  import scala.concurrent.duration.FiniteDuration

  enum Result derives LabelValue:
    case Ok, Rejected

  object OrderMetrics:
    val processed =
      Counter("orders_processed", "Processed orders")
        .labelled[(result: Result)]

    val duration = Histogram.seconds(
      "order_processing_seconds",
      "Time to process one order",
      Buckets(0.01, 0.1, 1, 10),
    )

    val inFlight =
      Gauge("orders_in_flight", "Orders being processed")

  final case class OrderMetrics(
      processed: CounterOf[IO, Long, (result: Result)],
      duration: HistogramOf[IO, FiniteDuration, NoLabels],
      inFlight: GaugeOf[IO, Double, NoLabels],
  )

  def service(
      registry: PrometheusRegistry,
      port: Int,
  ): Resource[IO, OrderMetrics] =
    for
      metrics <- Resource.eval(
                   PrometheusMetrics[IO](registry)
                     .registerAs[OrderMetrics]((
                       processed = OrderMetrics.processed,
                       duration = OrderMetrics.duration,
                       inFlight = OrderMetrics.inFlight,
                     ))
                 )
      _       <- PrometheusExporter
                   .allocated[IO](port, registry)
                   .toResource
    yield metrics

  def process(metrics: OrderMetrics, order: Order)(
      handle: Order => IO[Result]
  ): IO[Result] =
    metrics.inFlight.track {
      metrics.duration.timed(handle(order))
    }.flatTap { result =>
      metrics.processed.inc((result = result))
    }
end After
// format: on
