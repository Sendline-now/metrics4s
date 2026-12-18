package metrics4s.benchmarks

import java.util.concurrent.TimeUnit

import scala.compiletime.uninitialized

import org.openjdk.jmh.annotations.*
import io.prometheus.metrics.model.registry.PrometheusRegistry

import metrics4s.*
import metrics4s.prometheus.{PrometheusMetrics, PrometheusScrape}

trait Calls:
  def alone(): Unit
  def count(): Unit
  def timed(): Unit
  def check(): Unit

object Calls:
  final val PerRun = 1000

  def repeat[F[*], A](times: Int)(fa: => F[A])(using F: Effect[F]): F[Unit] =
    if times == 0
    then F.unit
    else F.flatMap(fa)(_ => repeat(times - 1)(fa))

  def of(stack: String): Calls =
    stack match
      case "cats-effect"            => CatsStack.metrics4s()
      case "cats-effect-prometheus" => CatsStack.prometheus()
      case "zio"                    => ZioStack.metrics4s()
      case "zio-metrics"            => ZioStack.zioMetrics()
      case "kyo"                    => KyoStack.metrics4s()
      case "rapid"                  => RapidStack.metrics4s()
      case other                    => throw IllegalArgumentException(s"No stack called $other")

final class Metrics4sCalls[F[*]](run: [A] => F[A] => A)(using F: Effect[F]) extends Calls:
  private val registry = PrometheusRegistry()
  private val metrics  = PrometheusMetrics[F](registry)

  private val requests = run(metrics.register(Counter("requests", "Requests handled").labelled[RequestLabels]))
  private val duration = run(metrics.register(Histogram.seconds("request_duration_seconds", "Time to handle a request", Buckets.Normal).labelled[RequestLabels]))

  private val method  = Method.Get
  private val outcome = Outcome.Success

  def alone(): Unit = run(Calls.repeat(Calls.PerRun)(F.delay(1)))
  def count(): Unit = run(Calls.repeat(Calls.PerRun)(requests.inc((method = method, outcome = outcome))))
  def timed(): Unit = run(Calls.repeat(Calls.PerRun)(duration.timed((method = method, outcome = outcome))(F.delay(1))))

  def check(): Unit =
    alone()
    count()
    timed()
    val text         = PrometheusScrape.text(registry)
    Scraped.require(text, "requests", "method"         -> Fixture.method, "outcome" -> Fixture.outcome)
    Scraped.require(text, "request_duration", "method" -> Fixture.method, "outcome" -> Fixture.outcome)

@State(Scope.Benchmark)
@BenchmarkMode(Array(Mode.AverageTime))
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@OperationsPerInvocation(Calls.PerRun)
class RuntimeBenchmark:
  @Param(Array("cats-effect", "zio", "kyo", "rapid", "zio-metrics", "cats-effect-prometheus"))
  var stack: String = ""

  private var calls: Calls = uninitialized

  @Setup
  def setup(): Unit =
    Fixture.exemplarsOff()
    calls = Calls.of(stack)
    calls.check()

  @Benchmark
  def alone(): Unit = calls.alone()

  @Benchmark
  def count(): Unit = calls.count()

  @Benchmark
  def timed(): Unit = calls.timed()
