package metrics4s.benchmarks

import java.util.concurrent.TimeUnit

import scala.compiletime.uninitialized

import org.openjdk.jmh.annotations.*
import io.prometheus.metrics.core.datapoints.CounterDataPoint
import io.prometheus.metrics.model.registry.PrometheusRegistry
import io.prometheus.metrics.core.metrics.Counter as PrometheusCounter

import metrics4s.*
import metrics4s.prometheus.{PrometheusMetrics, PrometheusScrape}

import metrics4s.benchmarks.Direct.given

final case class RequestKind(method: Method, outcome: Outcome) derives Labels

final case class Tenant(name: String)

object Tenant:
  val all: List[Tenant] = List.tabulate(100)(index => Tenant(s"tenant-$index"))

  given LabelValue[Tenant] = LabelValue.enumerated(all)(_.name)

final case class Provider(name: String)

object Provider:
  val all: List[Provider] = List.tabulate(1000)(index => Provider(s"provider-$index"))

  given LabelValue[Provider] = LabelValue.bounded(_.name)

@State(Scope.Benchmark)
@BenchmarkMode(Array(Mode.AverageTime))
@OutputTimeUnit(TimeUnit.NANOSECONDS)
class LabelsBenchmark:
  private var byOutcome: CounterOf.Unsafe[Long, Outcome]               = uninitialized
  private var byNamedTuple: CounterOf.Unsafe[Long, RequestLabels]      = uninitialized
  private var byCaseClass: CounterOf.Unsafe[Long, RequestKind]         = uninitialized
  private var lookedUp: CounterOf.Unsafe[Long, RequestLabels]          = uninitialized
  private var byTenant: CounterOf.Unsafe[Long, (tenant: Tenant)]       = uninitialized
  private var byProvider: CounterOf.Unsafe[Long, (provider: Provider)] = uninitialized
  private var entries: GaugeOf[Direct, Double, (provider: Provider)]   = uninitialized
  private var dataPoint: CounterDataPoint                              = uninitialized
  private var snapshot: Map[(provider: Provider), Double]              = uninitialized

  private val method   = Method.Get
  private val outcome  = Outcome.Success
  private val tenant   = Tenant("tenant-57")
  private val provider = Provider("provider-57")

  @Setup
  def setup(): Unit =
    Fixture.exemplarsOff()
    val registry = PrometheusRegistry()
    val metrics  = PrometheusMetrics[Direct](registry)

    byOutcome = metrics.register(Counter("by_outcome", "Requests by outcome").labelled[Outcome](using Labels.single("outcome"))).unsafe
    byNamedTuple = metrics.register(Counter("by_named_tuple", "Requests by method and outcome").labelled[RequestLabels]).unsafe
    byCaseClass = metrics.register(Counter("by_case_class", "Requests by method and outcome").labelled[RequestKind]).unsafe
    lookedUp = metrics.register(Counter("looked_up", "Requests by method and outcome").labelled[RequestLabels].withoutPreCreation).unsafe
    byTenant = metrics.register(Counter("by_tenant", "Requests by tenant").labelled[(tenant: Tenant)]).unsafe
    byProvider = metrics.register(Counter("by_provider", "Requests by provider").labelled[(provider: Provider)]).unsafe
    entries = metrics.register(Gauge("entries", "Entries by provider").labelled[(provider: Provider)])
    dataPoint = PrometheusCounter
      .builder()
      .name("data_point")
      .help("Requests by method and outcome")
      .labelNames("method", "outcome")
      .register(registry)
      .labelValues("get", "success")
    snapshot = Provider.all.map(provider => (provider = provider) -> 1.0).toMap

    oneEnumLabel()
    twoEnumLabels()
    twoEnumLabelsInCaseClass()
    twoEnumLabelsLookedUp()
    labelListedAtStartup()
    boundedLabel()
    prometheusDataPointInField()
    replaceSnapshot()

    val text    = PrometheusScrape.text(registry)
    Scraped.require(text, "by_outcome", "outcome"    -> "success")
    Scraped.require(text, "by_named_tuple", "method" -> "get", "outcome" -> "success")
    Scraped.require(text, "by_case_class", "method"  -> "get", "outcome" -> "success")
    Scraped.require(text, "looked_up", "method"      -> "get", "outcome" -> "success")
    Scraped.require(text, "by_tenant", "tenant"      -> "tenant-57")
    Scraped.require(text, "by_provider", "provider"  -> "provider-57")
    Scraped.require(text, "data_point", "method"     -> "get", "outcome" -> "success")
    Scraped.require(text, "entries", "provider"      -> "provider-999")
  end setup

  @Benchmark
  def oneEnumLabel(): Unit = byOutcome.inc(outcome)

  @Benchmark
  def twoEnumLabels(): Unit = byNamedTuple.inc((method = method, outcome = outcome))

  @Benchmark
  def twoEnumLabelsInCaseClass(): Unit = byCaseClass.inc(RequestKind(method, outcome))

  @Benchmark
  def twoEnumLabelsLookedUp(): Unit = lookedUp.inc((method = method, outcome = outcome))

  @Benchmark
  def labelListedAtStartup(): Unit = byTenant.inc((tenant = tenant))

  @Benchmark
  def boundedLabel(): Unit = byProvider.inc((provider = provider))

  @Benchmark
  def prometheusDataPointInField(): Unit = dataPoint.inc()

  @Benchmark
  def replaceSnapshot(): Unit = entries.replace(snapshot)

  @Benchmark
  def setEachValue(): Unit = snapshot.foreach((labels, value) => entries.set(labels, value))
