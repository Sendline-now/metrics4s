package metrics4s.benchmarks

import java.util.concurrent.TimeUnit

import cats.effect.IO
import io.prometheus.metrics.model.registry.PrometheusRegistry
import org.openjdk.jmh.annotations.*

import metrics4s.*
import metrics4s.grafana.Json
import metrics4s.prometheus.PrometheusMetrics

import cats.effect.unsafe.implicits.global
import metrics4s.runtime.cats.CatsInstances.given

@State(Scope.Benchmark)
@BenchmarkMode(Array(Mode.Throughput))
@OutputTimeUnit(TimeUnit.SECONDS)
class JsonBenchmark:
  @Param(Array("100", "1000", "10000"))
  var count: Int = 0

  private lazy val data = Json.Arr(List.tabulate(count)(i => Json.num(i)))

  @Benchmark
  def render(): String = data.render

@State(Scope.Benchmark)
@BenchmarkMode(Array(Mode.Throughput))
@OutputTimeUnit(TimeUnit.SECONDS)
class SnapshotBenchmark:
  import Direct.given

  @Param(Array("1000", "10000"))
  var count: Int = 0

  private val registry      = PrometheusRegistry()
  private val gauge         = PrometheusMetrics[Direct](registry).register(Gauge("entries", "Entries").labelled[Provider])
  private lazy val snapshot = List.tabulate(count)(i => Provider(i.toString) -> i.toDouble).toMap

  @Group("snapshot")
  @Benchmark
  def replace(): Unit = gauge.replace(snapshot)

  @Group("snapshot")
  @Benchmark
  def scrape(): Int = registry.scrape().size()

@State(Scope.Benchmark)
@BenchmarkMode(Array(Mode.Throughput))
@OutputTimeUnit(TimeUnit.SECONDS)
class EffectBenchmark:
  private val timer  = PrometheusMetrics[IO](PrometheusRegistry()).register(Histogram.seconds("work_seconds", "Work", Buckets.Normal)).unsafeRunSync()
  private val failed = IO.raiseError[Int](IllegalStateException("work"))

  @Benchmark
  def success(): Int = timer.timed(IO.pure(1)).unsafeRunSync()

  @Benchmark
  def failure(): Either[Throwable, Int] = timer.timed(failed).attempt.unsafeRunSync()
