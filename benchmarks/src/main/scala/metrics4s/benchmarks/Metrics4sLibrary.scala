package metrics4s.benchmarks

import cats.effect.SyncIO
import io.prometheus.metrics.model.registry.PrometheusRegistry

import metrics4s.*
import metrics4s.http.{HttpServerMetrics, StatusClass}
import metrics4s.prometheus.{PrometheusMetrics, PrometheusScrape}

import metrics4s.benchmarks.Direct.given
import metrics4s.runtime.cats.CatsInstances.given

final class Metrics4sRecording extends Recording:
  private val registry = PrometheusRegistry()
  private val metrics  = PrometheusMetrics[Direct](registry)

  private val jobs     = metrics.register(Counter("jobs", "Jobs processed")).unsafe
  private val requests = metrics.register(Counter("requests", "Requests handled").labelled[RequestLabels]).unsafe
  private val duration = metrics.register(Histogram.seconds("request_duration_seconds", "Time to handle a request", Buckets.Normal).labelled[RequestLabels]).unsafe
  private val depth    = metrics.register(Gauge("queue_depth", "Jobs waiting in the queue")).unsafe
  private val http     = HttpServerMetrics(Fixture.routes).register[SyncIO](using PrometheusMetrics[SyncIO](registry)).unsafeRunSync()

  private val method   = Method.Get
  private val outcome  = Outcome.Success
  private val template = Option(Fixture.route)

  def countWithoutLabels(): Unit = jobs.inc()
  def countWithTwoLabels(): Unit = requests.inc((method = method, outcome = outcome))
  def observeHistogram(): Unit   = duration.observe((method = method, outcome = outcome), Fixture.duration)
  def setGauge(): Unit           = depth.set(Fixture.depth)
  def recordHttpRequest(): Unit  = http.finish(http.start(), http.metrics.route(template), StatusClass.Success)
  def scrape(): String           = PrometheusScrape.text(registry)

final class Metrics4sExposition(content: Content) extends Exposition:
  private val registry = PrometheusRegistry()
  private val metrics  = PrometheusMetrics[Direct](registry)

  content match
    case Content.Counters   =>
      val requests = metrics.register(Counter("requests", "Requests handled").labelled[(route: Path, status: StatusClass)]).unsafe
      for
        path   <- Path.all
        status <- StatusClass.values
      do requests.inc((route = path, status = status))
    case Content.Histograms =>
      val duration = metrics.register(Histogram.seconds("request_duration_seconds", "Time to handle a request", Buckets.Normal).labelled[(route: Path)]).unsafe
      Path.all.foreach(path => duration.observe((route = path), Fixture.duration))

  def scrape(): String = PrometheusScrape.text(registry)
