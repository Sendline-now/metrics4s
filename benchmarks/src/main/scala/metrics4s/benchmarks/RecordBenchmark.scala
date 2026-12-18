package metrics4s.benchmarks

import java.util.concurrent.TimeUnit

import scala.compiletime.uninitialized

import org.openjdk.jmh.annotations.*

@State(Scope.Benchmark)
@BenchmarkMode(Array(Mode.AverageTime))
@OutputTimeUnit(TimeUnit.NANOSECONDS)
class RecordBenchmark:
  @Param(Array("metrics4s", "prometheus", "micrometer", "opentelemetry"))
  var library: String = ""

  private var recording: Recording = uninitialized

  @Setup
  def setup(): Unit =
    Fixture.exemplarsOff()
    recording = Recording.of(library)

  @Benchmark
  def countWithoutLabels(): Unit = recording.countWithoutLabels()

  @Benchmark
  def countWithTwoLabels(): Unit = recording.countWithTwoLabels()

  @Benchmark
  def observeHistogram(): Unit = recording.observeHistogram()

  @Benchmark
  def setGauge(): Unit = recording.setGauge()

  @Benchmark
  def recordHttpRequest(): Unit = recording.recordHttpRequest()

  @Benchmark
  @Threads(8)
  def countWithTwoLabelsOnEightThreads(): Unit = recording.countWithTwoLabels()

  @Benchmark
  @Threads(8)
  def observeHistogramOnEightThreads(): Unit = recording.observeHistogram()
