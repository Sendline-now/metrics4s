package metrics4s.benchmarks

import java.util.concurrent.TimeUnit

import scala.compiletime.uninitialized

import org.openjdk.jmh.annotations.*

@State(Scope.Benchmark)
@BenchmarkMode(Array(Mode.AverageTime))
@OutputTimeUnit(TimeUnit.MICROSECONDS)
class ScrapeBenchmark:
  @Param(Array("metrics4s", "prometheus", "micrometer", "opentelemetry"))
  var library: String = ""

  @Param(Array("counters", "histograms"))
  var content: String = ""

  private var exposition: Exposition = uninitialized

  @Setup
  def setup(): Unit =
    Fixture.exemplarsOff()
    exposition = Exposition.of(library, Content.valueOf(content.capitalize))

  @Benchmark
  def scrape(): String = exposition.scrape()
