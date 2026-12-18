package metrics4s.benchmarks

import scala.jdk.CollectionConverters.*

import io.opentelemetry.api.metrics.{DoubleHistogram, Meter}
import io.opentelemetry.api.common.{AttributeKey, Attributes}
import io.prometheus.metrics.model.registry.PrometheusRegistry
import io.opentelemetry.exporter.prometheus.PrometheusMetricReader
import io.opentelemetry.sdk.metrics.{ExemplarFilter, SdkMeterProvider}
import io.prometheus.metrics.expositionformats.PrometheusTextFormatWriter

final class OpenTelemetrySdk:
  private val reader   = PrometheusMetricReader.create()
  private val provider = SdkMeterProvider.builder().registerMetricReader(reader).setExemplarFilter(ExemplarFilter.alwaysOff()).build()
  private val registry = PrometheusRegistry()
  private val writer   = PrometheusTextFormatWriter.create()

  registry.register(reader)

  val meter: Meter = provider.get("metrics4s-benchmarks")

  def histogram(name: String, description: String): DoubleHistogram =
    meter.histogramBuilder(name).setDescription(description).setUnit("s").setExplicitBucketBoundariesAdvice(OpenTelemetrySdk.boundaries).build()

  def scrape(): String = PrometheusClient.text(writer, registry)

object OpenTelemetrySdk:
  val method: AttributeKey[String]  = AttributeKey.stringKey("method")
  val outcome: AttributeKey[String] = AttributeKey.stringKey("outcome")
  val route: AttributeKey[String]   = AttributeKey.stringKey("route")
  val status: AttributeKey[String]  = AttributeKey.stringKey("status")

  private val boundaries: java.util.List[java.lang.Double] = Fixture.bounds.map(Double.box).asJava

final class OpenTelemetryRecording extends Recording:
  private val sdk = OpenTelemetrySdk()

  private val jobs     = sdk.meter.counterBuilder("jobs").setDescription("Jobs processed").build()
  private val requests = sdk.meter.counterBuilder("requests").setDescription("Requests handled").build()
  private val duration = sdk.histogram("request.duration", "Time to handle a request")
  private val depth    = sdk.meter.gaugeBuilder("queue.depth").setDescription("Jobs waiting in the queue").build()
  private val inFlight = sdk.meter.upDownCounterBuilder("http.server.in.flight").setDescription("HTTP requests being handled").build()
  private val handled  = sdk.meter.counterBuilder("http.server.requests").setDescription("Handled HTTP requests").build()
  private val timing   = sdk.histogram("http.server.request", "Time from the request to the response headers")

  private val method  = Fixture.method
  private val outcome = Fixture.outcome
  private val route   = Fixture.route
  private val status  = Fixture.status

  def countWithoutLabels(): Unit = jobs.add(1)
  def countWithTwoLabels(): Unit = requests.add(1, Attributes.of(OpenTelemetrySdk.method, method, OpenTelemetrySdk.outcome, outcome))
  def observeHistogram(): Unit   = duration.record(Fixture.seconds, Attributes.of(OpenTelemetrySdk.method, method, OpenTelemetrySdk.outcome, outcome))
  def setGauge(): Unit           = depth.set(Fixture.depth)
  def scrape(): String           = sdk.scrape()

  def recordHttpRequest(): Unit =
    inFlight.add(1)
    val started = System.nanoTime()
    inFlight.add(-1)
    handled.add(1, Attributes.of(OpenTelemetrySdk.route, route, OpenTelemetrySdk.status, status))
    timing.record((System.nanoTime() - started) / 1e9, Attributes.of(OpenTelemetrySdk.route, route))

final class OpenTelemetryExposition(content: Content) extends Exposition:
  private val sdk = OpenTelemetrySdk()

  content match
    case Content.Counters   =>
      val requests = sdk.meter.counterBuilder("requests").setDescription("Requests handled").build()
      for
        path   <- Path.all
        status <- Fixture.statuses
      do requests.add(1, Attributes.of(OpenTelemetrySdk.route, path.value, OpenTelemetrySdk.status, status))
    case Content.Histograms =>
      val duration = sdk.histogram("request.duration", "Time to handle a request")
      Path.all.foreach(path => duration.record(Fixture.seconds, Attributes.of(OpenTelemetrySdk.route, path.value)))

  def scrape(): String = sdk.scrape()
