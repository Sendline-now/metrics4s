package metrics4s.benchmarks

import cats.effect.IO
import io.prometheus.metrics.core.metrics.Counter
import io.prometheus.metrics.model.registry.PrometheusRegistry
import io.prometheus.metrics.expositionformats.PrometheusTextFormatWriter

import cats.effect.unsafe.implicits.global
import metrics4s.runtime.cats.CatsInstances.given

object CatsStack:
  def run[A](fa: IO[A]): A = fa.unsafeRunSync()

  def metrics4s(): Calls = Metrics4sCalls[IO]([A] => (fa: IO[A]) => run(fa))

  def prometheus(): Calls = PrometheusCalls()

  final class PrometheusCalls extends Calls:
    private val registry = PrometheusRegistry()
    private val requests = Counter.builder().name("requests").help("Requests handled").labelNames("method", "outcome").register(registry)
    private val duration = PrometheusClient.histogram(registry, "request_duration_seconds", "Time to handle a request", "method", "outcome")

    private val method  = Fixture.method
    private val outcome = Fixture.outcome

    def alone(): Unit = run(Calls.repeat[IO, Int](Calls.PerRun)(IO.delay(1)))
    def count(): Unit = run(Calls.repeat[IO, Unit](Calls.PerRun)(IO.delay(requests.labelValues(method, outcome).inc())))

    def timed(): Unit =
      run {
        Calls.repeat[IO, Int](Calls.PerRun) {
          IO.delay(1).timed.flatMap { (elapsed, value) =>
            IO.delay(duration.labelValues(method, outcome).observe(elapsed.toNanos / 1e9)).as(value)
          }
        }
      }

    def check(): Unit =
      alone()
      count()
      timed()
      val text         = PrometheusClient.text(PrometheusTextFormatWriter.create(), registry)
      Scraped.require(text, "requests", "method"         -> method, "outcome" -> outcome)
      Scraped.require(text, "request_duration", "method" -> method, "outcome" -> outcome)
