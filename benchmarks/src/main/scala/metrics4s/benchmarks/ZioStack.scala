package metrics4s.benchmarks

import java.time.temporal.ChronoUnit

import zio.metrics.{Metric, MetricLabel}
import zio.{Chunk, Runtime, Task, Unsafe, ZIO}

import metrics4s.runtime.zio.ZioInstances.given

object ZioStack:
  def run[A](fa: Task[A]): A = Unsafe.unsafe(unsafe ?=> Runtime.default.unsafe.run(fa).getOrThrow())

  def metrics4s(): Calls = Metrics4sCalls[Task]([A] => (fa: Task[A]) => run(fa))

  def zioMetrics(): Calls = ZioMetricsCalls()

  final class ZioMetricsCalls extends Calls:
    private val requests = Metric.counter("requests")
    private val duration = Metric.timer("request_duration", ChronoUnit.SECONDS, Chunk.fromIterable(Fixture.bounds))

    private val method  = Fixture.method
    private val outcome = Fixture.outcome

    def alone(): Unit = run(Calls.repeat[Task, Int](Calls.PerRun)(ZIO.attempt(1)))
    def count(): Unit = run(Calls.repeat[Task, Unit](Calls.PerRun)(requests.tagged(MetricLabel("method", method), MetricLabel("outcome", outcome)).increment))

    def timed(): Unit =
      run(Calls.repeat[Task, Int](Calls.PerRun)(ZIO.attempt(1) @@ duration.tagged(MetricLabel("method", method), MetricLabel("outcome", outcome)).trackDuration))

    def check(): Unit =
      alone()
      count()
      timed()
      val counted  = run(requests.tagged(MetricLabel("method", method), MetricLabel("outcome", outcome)).value).count
      val observed = run(duration.tagged(MetricLabel("method", method), MetricLabel("outcome", outcome)).value).count

      if counted < Calls.PerRun || observed < Calls.PerRun
      then throw IllegalStateException(s"ZIO metrics counted $counted requests and timed $observed")
