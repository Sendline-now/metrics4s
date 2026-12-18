package metrics4s.benchmarks

import java.nio.charset.StandardCharsets

trait Recording:
  def countWithoutLabels(): Unit
  def countWithTwoLabels(): Unit
  def observeHistogram(): Unit
  def setGauge(): Unit
  def recordHttpRequest(): Unit
  def scrape(): String

object Recording:
  def of(library: String): Recording =
    val recording =
      library match
        case "metrics4s"     => Metrics4sRecording()
        case "prometheus"    => PrometheusRecording()
        case "micrometer"    => MicrometerRecording()
        case "opentelemetry" => OpenTelemetryRecording()
        case other           => throw IllegalArgumentException(s"No library called $other")

    recording.countWithoutLabels()
    recording.countWithTwoLabels()
    recording.observeHistogram()
    recording.setGauge()
    recording.recordHttpRequest()

    val text                     = recording.scrape()
    Scraped.require(text, "jobs")
    Scraped.require(text, "requests", "method"                     -> Fixture.method, "outcome" -> Fixture.outcome)
    Scraped.require(text, "request_duration_seconds", "method"     -> Fixture.method, "outcome" -> Fixture.outcome)
    Scraped.histogram(text, "request_duration_seconds", "method"   -> Fixture.method, "outcome" -> Fixture.outcome)
    Scraped.require(text, "queue_depth")
    Scraped.require(text, "http_server_requests", "route"          -> Fixture.route, "status"   -> Fixture.status)
    Scraped.require(text, "http_server_request_seconds", "route"   -> Fixture.route)
    Scraped.histogram(text, "http_server_request_seconds", "route" -> Fixture.route)
    recording
  end of

enum Content:
  case Counters, Histograms

trait Exposition:
  def scrape(): String

object Exposition:
  def of(library: String, content: Content): Exposition =
    val exposition =
      library match
        case "metrics4s"     => Metrics4sExposition(content)
        case "prometheus"    => PrometheusExposition(content)
        case "micrometer"    => MicrometerExposition(content)
        case "opentelemetry" => OpenTelemetryExposition(content)
        case other           => throw IllegalArgumentException(s"No library called $other")

    val text              = exposition.scrape()
    val (found, expected) =
      content match
        case Content.Counters   => (Scraped.series(text, "requests", "_total"), Path.all.size * Fixture.statuses.size)
        case Content.Histograms => (Scraped.buckets(text, "request_duration_seconds"), Path.all.size * Scraped.Buckets)

    if found != expected
    then throw IllegalStateException(s"$library exposes $found series instead of $expected in the scrape:\n$text")

    println(s"Scrape size: $library ${content.toString.toLowerCase} ${text.getBytes(StandardCharsets.UTF_8).length} bytes")
    exposition
  end of
