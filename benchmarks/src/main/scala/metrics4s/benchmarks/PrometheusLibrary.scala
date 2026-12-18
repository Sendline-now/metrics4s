package metrics4s.benchmarks

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

import io.prometheus.metrics.config.EscapingScheme
import io.prometheus.metrics.model.registry.PrometheusRegistry
import io.prometheus.metrics.model.snapshots.Unit as PrometheusUnit
import io.prometheus.metrics.core.metrics.{Counter, Gauge, Histogram}
import io.prometheus.metrics.expositionformats.PrometheusTextFormatWriter

object PrometheusClient:
  def histogram(registry: PrometheusRegistry, name: String, help: String, labels: String*): Histogram =
    Histogram
      .builder()
      .name(name)
      .help(help)
      .unit(PrometheusUnit.SECONDS)
      .labelNames(labels*)
      .classicOnly()
      .classicUpperBounds(Fixture.bounds*)
      .register(registry)

  def text(writer: PrometheusTextFormatWriter, registry: PrometheusRegistry): String =
    val out = ByteArrayOutputStream()
    writer.write(out, registry.scrape(), EscapingScheme.UNDERSCORE_ESCAPING)
    out.toString(StandardCharsets.UTF_8)

final class PrometheusRecording extends Recording:
  private val registry = PrometheusRegistry()
  private val writer   = PrometheusTextFormatWriter.create()

  private val jobs     = Counter.builder().name("jobs").help("Jobs processed").register(registry)
  private val requests = Counter.builder().name("requests").help("Requests handled").labelNames("method", "outcome").register(registry)
  private val duration = PrometheusClient.histogram(registry, "request_duration_seconds", "Time to handle a request", "method", "outcome")
  private val depth    = Gauge.builder().name("queue_depth").help("Jobs waiting in the queue").register(registry)
  private val inFlight = Gauge.builder().name("http_server_in_flight").help("HTTP requests being handled").register(registry)
  private val handled  = Counter.builder().name("http_server_requests").help("Handled HTTP requests").labelNames("route", "status").register(registry)
  private val timing   = PrometheusClient.histogram(registry, "http_server_request_seconds", "Time from the request to the response headers", "route")

  private val method  = Fixture.method
  private val outcome = Fixture.outcome
  private val route   = Fixture.route
  private val status  = Fixture.status

  def countWithoutLabels(): Unit = jobs.inc()
  def countWithTwoLabels(): Unit = requests.labelValues(method, outcome).inc()
  def observeHistogram(): Unit   = duration.labelValues(method, outcome).observe(Fixture.seconds)
  def setGauge(): Unit           = depth.set(Fixture.depth)
  def scrape(): String           = PrometheusClient.text(writer, registry)

  def recordHttpRequest(): Unit =
    inFlight.inc()
    val started = System.nanoTime()
    inFlight.dec()
    handled.labelValues(route, status).inc()
    timing.labelValues(route).observe((System.nanoTime() - started) / 1e9)

final class PrometheusExposition(content: Content) extends Exposition:
  private val registry = PrometheusRegistry()
  private val writer   = PrometheusTextFormatWriter.create()

  content match
    case Content.Counters   =>
      val requests = Counter.builder().name("requests").help("Requests handled").labelNames("route", "status").register(registry)
      for
        path   <- Path.all
        status <- Fixture.statuses
      do requests.labelValues(path.value, status).inc()
    case Content.Histograms =>
      val duration = PrometheusClient.histogram(registry, "request_duration_seconds", "Time to handle a request", "route")
      Path.all.foreach(path => duration.labelValues(path.value).observe(Fixture.seconds))

  def scrape(): String = PrometheusClient.text(writer, registry)
