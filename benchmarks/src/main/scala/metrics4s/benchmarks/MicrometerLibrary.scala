package metrics4s.benchmarks

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

import io.micrometer.core.instrument.{Counter, Timer}
import io.micrometer.prometheusmetrics.{PrometheusConfig, PrometheusMeterRegistry}

final class MicrometerRecording extends Recording:
  private val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)

  private val jobs     = Counter.builder("jobs").description("Jobs processed").register(registry)
  private val requests = Counter.builder("requests").description("Requests handled").withRegistry(registry)
  private val duration = Timer.builder("request.duration").description("Time to handle a request").serviceLevelObjectives(Fixture.objectives*).withRegistry(registry)
  private val depth    = registry.gauge("queue.depth", AtomicLong())
  private val inFlight = registry.gauge("http.server.in.flight", AtomicLong())
  private val handled  = Counter.builder("http.server.requests").description("Handled HTTP requests").withRegistry(registry)
  private val timing   =
    Timer.builder("http.server.request").description("Time from the request to the response headers").serviceLevelObjectives(Fixture.objectives*).withRegistry(registry)

  private val method  = Fixture.method
  private val outcome = Fixture.outcome
  private val route   = Fixture.route
  private val status  = Fixture.status
  private val waiting = Fixture.depth.toLong

  def countWithoutLabels(): Unit = jobs.increment()
  def countWithTwoLabels(): Unit = requests.withTags("method", method, "outcome", outcome).increment()
  def observeHistogram(): Unit   = duration.withTags("method", method, "outcome", outcome).record(Fixture.elapsed)
  def setGauge(): Unit           = depth.set(waiting)
  def scrape(): String           = registry.scrape()

  def recordHttpRequest(): Unit =
    inFlight.incrementAndGet(): Unit
    val started = System.nanoTime()
    inFlight.decrementAndGet(): Unit
    handled.withTags("route", route, "status", status).increment()
    timing.withTags("route", route).record(System.nanoTime() - started, TimeUnit.NANOSECONDS)

final class MicrometerExposition(content: Content) extends Exposition:
  private val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)

  content match
    case Content.Counters   =>
      val requests = Counter.builder("requests").description("Requests handled").withRegistry(registry)
      for
        path   <- Path.all
        status <- Fixture.statuses
      do requests.withTags("route", path.value, "status", status).increment()
    case Content.Histograms =>
      val duration = Timer.builder("request.duration").description("Time to handle a request").serviceLevelObjectives(Fixture.objectives*).withRegistry(registry)
      Path.all.foreach(path => duration.withTags("route", path.value).record(Fixture.elapsed))

  def scrape(): String = registry.scrape()
