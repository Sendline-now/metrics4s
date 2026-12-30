package metrics4s.it

import java.io.{ByteArrayOutputStream, StringWriter}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}

import scala.concurrent.duration.*
import scala.compiletime.testing.typeCheckErrors

import cats.effect.IO
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import io.prometheus.client.CollectorRegistry
import io.prometheus.metrics.config.EscapingScheme
import io.prometheus.client.exporter.common.TextFormat
import io.prometheus.metrics.model.registry.PrometheusRegistry
import io.prometheus.metrics.model.snapshots.{DuplicateLabelsException, HistogramSnapshot, Labels as PrometheusLabels, Unit as PrometheusUnit}
import io.prometheus.metrics.expositionformats.{ExpositionFormatWriter, OpenMetricsTextFormatWriter, PrometheusTextFormatWriter}
import io.prometheus.metrics.core.metrics.{
  Counter as PrometheusCounter,
  CounterWithCallback,
  Gauge as PrometheusGauge,
  Histogram as PrometheusHistogram,
  Info as PrometheusInfo,
}

import metrics4s.*
import metrics4s.testkit.MetricsTestkit
import metrics4s.it.docs.prometheusclient.*
import metrics4s.prometheus.{PrometheusExporter, PrometheusMetrics, PrometheusScrape}

import cats.effect.unsafe.implicits.global
import metrics4s.runtime.cats.CatsInstances.given

import scala.jdk.CollectionConverters.given

object ComingFromPrometheusItSpec:
  private val guide    = Paths.get(sys.props("metrics4s.root"), "docs", "coming-from-prometheus-java-client.md")
  private val programs = Paths.get(sys.props("metrics4s.examples"), "PrometheusClientSideBySide.scala")

  private def lines(text: String): List[String] = text.linesIterator.map(_.trim).filter(_.nonEmpty).toList

  private def program(name: String): List[String] =
    lines(read(programs)).dropWhile(_ != s"object $name:").takeWhile(_ != s"end $name")

  private def read(path: Path): String = Files.readString(path)

  def examples(library: String): List[String] =
    raw"(?s)```scala $library\r?\n(.*?)```".r.findAllMatchIn(read(guide)).map(_.group(1)).toList

  def missing(library: String, name: String): List[String] =
    examples(library).flatMap(_.split(raw"\r?\n\r?\n")).filterNot(part => program(name).containsSlice(lines(part)))

  def written(registry: PrometheusRegistry, writer: ExpositionFormatWriter): String =
    val out = ByteArrayOutputStream()
    writer.write(out, registry.scrape(), EscapingScheme.ALLOW_UTF8)
    out.toString(StandardCharsets.UTF_8)

  def openMetrics(registry: PrometheusRegistry): String = written(registry, OpenMetricsTextFormatWriter.create())

  def namesWithCreated(registry: PrometheusRegistry): Set[String] =
    MetricsTestkit.parse(written(registry, PrometheusTextFormatWriter.builder().setIncludeCreatedTimestamps(true).build())).keySet

  object Old:
    def register(registry: PrometheusRegistry): Unit =
      val requests = PrometheusCounter.builder().name("api_requests_total").help("Requests").labelNames("route", "http_method").register(registry)
      requests.labelValues("users", "GET").inc(3)
      requests.labelValues("orders", "POST").inc()

      PrometheusCounter.builder().name("api_busy_seconds_total").help("Busy").unit(PrometheusUnit.SECONDS).register(registry).inc(1.25)
      PrometheusCounter.builder().name("api_sent").unit(PrometheusUnit.BYTES).help("Sent").register(registry).inc(2048)
      PrometheusGauge.builder().name("api_sessions").help("Sessions").register(registry).set(7)
      PrometheusGauge
        .builder()
        .name("import_last_success_timestamp_seconds")
        .unit(PrometheusUnit.SECONDS)
        .help("When the last import ended")
        .register(registry)
        .set(1.7356e9)
      PrometheusGauge.builder().name("api_heap_bytes").unit(PrometheusUnit.BYTES).help("Heap").register(registry).set(1e6)
      PrometheusGauge.builder().name("api_pool_ratio").unit(PrometheusUnit.RATIO).help("Pool").register(registry).set(0.25)

      val seconds =
        PrometheusHistogram.builder().name("api_request_seconds").unit(PrometheusUnit.SECONDS).help("Time").labelNames("route").register(registry)
      seconds.labelValues("users").observe(0.03)
      seconds.labelValues("orders").observe(12)

      val millis = PrometheusHistogram
        .builder()
        .name("partner_latency_milliseconds")
        .help("Latency of the partner's API")
        .classicUpperBounds(10, 100, 1000)
        .register(registry)
      millis.observe(120)

      val payload = PrometheusHistogram
        .builder()
        .name("api_payload_bytes")
        .unit(PrometheusUnit.BYTES)
        .help("Payload")
        .classicExponentialUpperBounds(128, 4, 4)
        .register(registry)
      payload.observe(600)

      PrometheusCounter
        .builder()
        .name("imports_total")
        .help("Finished imports")
        .constLabels(PrometheusLabels.of("region", "eu_north"))
        .register(registry)
        .inc()

      CounterWithCallback.builder().name("cache_lookups_total").help("Lookups").callback(out => out.call(41)).register(registry)
      PrometheusInfo.builder().name("api_build_info").help("Build").labelNames("version").register(registry).setLabelValues("1.4.0")
    end register
  end Old

  object New:
    enum Route derives LabelValue:
      case Users, Orders

    final case class Version(value: String)
    given LabelValue[Version] = LabelValue.bounded(_.value)

    given LabelValue[Method] = Method.upperCase

    val requests = Counter("api_requests", "Requests").labelled[(route: Route, httpMethod: Method)]
    val busy     = Counter.seconds("api_busy_seconds", "Busy")
    val sent     = Counter.bytes("api_sent_bytes", "Sent")
    val sessions = Gauge("api_sessions", "Sessions")
    val heap     = Gauge.bytes("api_heap_bytes", "Heap")
    val pool     = Gauge.ratio("api_pool_ratio", "Pool")
    val seconds  = Histogram.seconds("api_request_seconds", "Time", KeptNames.clientDefaults).labelled[(route: Route)]
    val payload  = Histogram.bytes("api_payload_bytes", "Payload", Buckets.exponential(128, 4, 4))
    val lookups  = Counter("cache_lookups", "Lookups")
    val build    = Info("api_build", "Build").labelled[(version: Version)]

    def register(registry: PrometheusRegistry): IO[Unit] =
      val metrics = PrometheusMetrics[IO](registry)

      for
        requests <- metrics.register(this.requests.withoutPreCreation)
        _        <- requests.add((route = Route.Users, httpMethod = Method.Get), 3)
        _        <- requests.inc((route = Route.Orders, httpMethod = Method.Post))
        _        <- metrics.register(busy).flatMap(_.add(1250.millis))
        _        <- metrics.register(sent).flatMap(_.add(ByteCount(2048)))
        _        <- metrics.register(sessions).flatMap(_.set(7))
        _        <- metrics.register(KeptNames.lastRun).flatMap(_.set(1735600000.seconds))
        _        <- metrics.register(heap).flatMap(_.set(1000000))
        _        <- metrics.register(pool).flatMap(_.set(Ratio(0.25)))
        seconds  <- metrics.register(this.seconds)
        _        <- seconds.observe((route = Route.Users), 30.millis)
        _        <- seconds.observe((route = Route.Orders), 12.seconds)
        _        <- metrics.register(KeptNames.latency).flatMap(_.observe(120))
        _        <- metrics.register(payload).flatMap(_.observe(600))
        _        <- metrics.register(KeptNames.byShop).flatMap(_.inc((region = Region.EuNorth)))
        _        <- metrics.observe(lookups)(_.report(41)).allocate
        _        <- metrics.register(build).flatMap(_.set((version = Version("1.4.0"))))
      yield ()
    end register
  end New
end ComingFromPrometheusItSpec

final class ComingFromPrometheusItSpec extends AnyWordSpec, Matchers:
  import ComingFromPrometheusItSpec.{New, Old, examples, missing, namesWithCreated, openMetrics}

  private def errorOf(registration: IO[?]): Option[MetricError] =
    registration.attempt.unsafeRunSync().left.toOption.collect { case error: MetricException => error.error }

  private def seriesOf(registry: PrometheusRegistry): Map[String, Double] = MetricsTestkit.of(registry).series

  "the guide's examples" should {
    "come in pairs, and be the code compiled here" in {
      examples("prometheus") should not be empty
      examples("prometheus") should have size examples("metrics4s").size

      (missing("prometheus", "Before"), missing("metrics4s", "After")) shouldBe (Nil, Nil)
    }

    "export the same series, with the same values except for the time itself" in {
      def exported(registry: PrometheusRegistry): Map[String, Double] =
        seriesOf(registry).map((name, value) => name -> (if name.matches("order_processing_seconds_(sum|bucket.*)") then 0.0 else value))

      val old  = PrometheusRegistry()
      val next = PrometheusRegistry()

      Before
        .service(old, 0)
        .use { metrics =>
          Before.process(metrics, Order("1", 5))(_ => IO.pure(Before.Result.Ok)) >>
            Before.process(metrics, Order("2", 0))(_ => IO.raiseError(RuntimeException("down"))).attempt
        }
        .unsafeRunSync()

      val series = After
        .service(next, 0)
        .use { metrics =>
          After.process(metrics, Order("1", 5))(_ => IO.pure(After.Result.Ok)) >>
            After.process(metrics, Order("2", 0))(_ => IO.raiseError(RuntimeException("down"))).attempt >>
            IO(exported(next))
        }
        .unsafeRunSync()

      series shouldBe exported(old)
      series("order_processing_seconds_count") shouldBe 2.0
      Tests.processed(next) shouldBe Some(1.0)
    }
  }

  "the same metrics in both libraries" should {
    "give the same scrape, line by line, in the text format and in OpenMetrics" in {
      val old  = PrometheusRegistry()
      val next = PrometheusRegistry()

      Old.register(old)
      New.register(next).unsafeRunSync()

      def without(text: String): List[String] = text.linesIterator.filterNot(_.contains("metrics4s_callback_errors")).toList

      without(PrometheusScrape.text(next)) shouldBe PrometheusScrape.text(old).linesIterator.toList
      without(openMetrics(next)) shouldBe openMetrics(old).linesIterator.toList
      PrometheusScrape.text(old) should include("api_requests_total{http_method=\"GET\",route=\"users\"} 3.0")
      PrometheusScrape.text(old) shouldNot include("_created")
    }

    "have the same _created series when the writer is asked for them" in {
      val old  = PrometheusRegistry()
      val next = PrometheusRegistry()

      Old.register(old)
      New.register(next).unsafeRunSync()

      namesWithCreated(next).filterNot(_.startsWith("metrics4s_")) shouldBe namesWithCreated(old)
      namesWithCreated(old).count(_.contains("_created")) should be > 5
    }

    "lose the unit's line in OpenMetrics, and no series, when the old metric did not set its unit" in {
      val old  = PrometheusRegistry()
      val next = PrometheusRegistry()

      PrometheusHistogram.builder().name("a_seconds").help("A").register(old)
      PrometheusMetrics[IO](next).register(Histogram.seconds("a_seconds", "A", KeptNames.clientDefaults)).unsafeRunSync()

      openMetrics(next).linesIterator.toList.diff(openMetrics(old).linesIterator.toList) shouldBe List("# UNIT a_seconds seconds")
      seriesOf(next) shouldBe seriesOf(old)
    }

    "differ by the zeros of an enumerated label, unless pre-creation is off" in {
      val zeros = PrometheusRegistry()
      val none  = PrometheusRegistry()
      SharedRegistry.shared(zeros).unsafeRunSync()
      PrometheusMetrics[IO](none).register(KeptNames.asBefore).unsafeRunSync()

      (seriesOf(zeros), seriesOf(none)) shouldBe (
        Map("shipments_sent_total{carrier=\"omniva\"}" -> 0.0, "shipments_sent_total{carrier=\"dpd\"}" -> 0.0),
        Map.empty,
      )
    }
  }

  "a histogram" should {
    "have a native part in the client by default, and only the classic buckets here" in {
      def native(registry: PrometheusRegistry): List[Boolean] =
        registry.scrape().iterator().asScala.toList.collect { case histogram: HistogramSnapshot =>
          histogram.getDataPoints.asScala.forall(_.hasNativeHistogramData)
        }

      val old  = PrometheusRegistry()
      val next = PrometheusRegistry()
      Before.OrderMetrics(old): Unit
      PrometheusMetrics[IO](next).register(After.OrderMetrics.duration).unsafeRunSync(): Unit

      (native(old), native(next)) shouldBe (List(true), List(false))
    }
  }

  "one registry" should {
    "hold the metrics of both, and take updates from code that has not moved" in {
      val registry = PrometheusRegistry()
      registry.register(SharedRegistry.waiting)
      SharedRegistry.waiting.set(4)

      val sent = SharedRegistry.shared(registry).unsafeRunSync()
      OldCode.onSent(sent.unsafe).run()

      seriesOf(registry) shouldBe Map(
        "shipments_waiting"                        -> 4.0,
        "shipments_sent_total{carrier=\"omniva\"}" -> 0.0,
        "shipments_sent_total{carrier=\"dpd\"}"    -> 1.0,
      )
    }

    "refuse a metric that the application still registers itself" in {
      def after(old: PrometheusCounter.Builder): Option[MetricError] =
        val registry = PrometheusRegistry()
        old.register(registry): Unit
        errorOf(SharedRegistry.shared(registry))

      def sent(help: String, label: String): PrometheusCounter.Builder =
        PrometheusCounter.builder().name("shipments_sent_total").help(help).labelNames(label)

      after(sent("Shipments by carrier", "carrier")) shouldBe Some(MetricError.AlreadyRegistered(ShipmentMetrics.sent.name))
      after(sent("Shipments", "country")).map(_.message).getOrElse("") should include("Conflicting help strings")
      after(sent("Shipments by carrier", "country")) shouldBe None
    }

    "take the client's JVM metrics once, whoever asks first" in {
      val registry = PrometheusRegistry()
      io.prometheus.metrics.instrumentation.jvm.JvmMetrics.builder().register(registry)
      PrometheusMetrics.jvm[IO](registry).attempt.unsafeRunSync() shouldBe Right(())
    }
  }

  "a name the application already has" should {
    "be refused at compile time when it breaks a rule" in {
      List(
        typeCheckErrors("""metrics4s.Counter("jobsDone", "h")"""),
        typeCheckErrors("""metrics4s.Counter("app:jobs", "h")"""),
        typeCheckErrors("""metrics4s.Counter("cache__hits", "h")"""),
        typeCheckErrors("""metrics4s.Gauge("queue_count", "h")"""),
        typeCheckErrors("""metrics4s.Gauge("price_sum", "h")"""),
        typeCheckErrors("""metrics4s.Gauge("jobs_total", "h")"""),
        typeCheckErrors("""metrics4s.Gauge("app_info", "h")"""),
        typeCheckErrors("""metrics4s.Histogram.sizes("wait_seconds", "h", metrics4s.Buckets(1))"""),
        typeCheckErrors("""metrics4s.Histogram.seconds("wait_time", "h", metrics4s.Buckets(1))"""),
      ).map(_.size) shouldBe List.fill(9)(1)
    }

    "have its label names in snake case when there are several, and as written when there is one" in {
      final case class Two(statusCode: Boolean, isRetry: Boolean) derives Labels

      (summon[Labels[Two]].names.toList, Labels.single[Boolean]("statusCode").names.toList) shouldBe (List("status_code", "is_retry"), List("statusCode"))
    }
  }

  "a dotted name" should {
    "be exposed with dots to a scraper that allows them, and with underscores to the others" in {
      val registry = PrometheusRegistry()
      PrometheusGauge.builder().name("http.server.active").help("h").register(registry).set(1)

      PrometheusScrape.text(registry) should include("\nhttp_server_active 1.0")
      openMetrics(registry) should include("http.server.active")
    }
  }

  "the time of a canceled call" should {
    "be recorded by a timer in a finalizer, and not by timed" in {
      val old  = PrometheusRegistry()
      val next = PrometheusRegistry()

      Before.service(old, 0).use(metrics => Before.process(metrics, Order("1", 1))(_ => IO.never).timeout(500.millis).attempt).unsafeRunSync()
      After.service(next, 0).use(metrics => After.process(metrics, Order("1", 1))(_ => IO.never).timeout(500.millis).attempt).unsafeRunSync()

      List(old, next).map(seriesOf(_)("order_processing_seconds_count")) shouldBe List(1.0, 0.0)
    }
  }

  "a label value nobody listed" should {
    "be a new series in the client, and an error here" in {
      val registry = PrometheusRegistry()
      val shops    = LabelValue.enumerated(List("riga", "tartu"))(identity)
      val sales    = Counter("sales", "Sales").labelled(using Labels.single("shop")(using shops))

      PrometheusMetrics[IO](registry).register(sales).flatMap(_.inc("vilnius")).attempt.unsafeRunSync().left.toOption.map(_.getClass.getSimpleName) shouldBe
        Some("NoSuchElementException")
    }
  }

  "an exemplar" should {
    "still be taken from the span of the recording thread" in {
      import io.prometheus.metrics.tracer.common.SpanContext
      import io.prometheus.metrics.tracer.initializer.SpanContextSupplier

      val registry = PrometheusRegistry()
      val counter  = SharedRegistry.shared(registry).unsafeRunSync()
      val before   = SpanContextSupplier.getSpanContext

      SpanContextSupplier.setSpanContext(new SpanContext:
        def getCurrentTraceId: String       = "4bf92f3577b34da6a3ce929d0e0e4736"
        def getCurrentSpanId: String        = "00f067aa0ba902b7"
        def isCurrentSpanSampled: Boolean   = true
        def markCurrentSpanAsExemplar: Unit = ())

      try counter.unsafe.inc((carrier = Carrier.Dpd))
      finally SpanContextSupplier.setSpanContext(before)

      openMetrics(registry) should include("trace_id=\"4bf92f3577b34da6a3ce929d0e0e4736\"")
    }
  }

  "simpleclient 0.16" should {
    def simple(registry: CollectorRegistry): String =
      val out = StringWriter()
      TextFormat.write004(out, registry.metricFamilySamples())
      out.toString

    "write _created series and three more default buckets" in {
      val registry = CollectorRegistry()
      io.prometheus.client.Counter.build("jobs_total", "Jobs").register(registry).inc()
      io.prometheus.client.Histogram.build("job_seconds", "Time").register(registry).observe(1)
      io.prometheus.client.Summary.build("job_bytes", "Size").register(registry).observe(1)

      val text   = simple(registry)
      val bounds = "le=\"([^\"]+)\"".r.findAllMatchIn(text).map(_.group(1)).toList

      text should include("jobs_created ")
      text should include("job_seconds_created ")
      text should include("job_bytes_created ")
      bounds shouldBe List("0.005", "0.01", "0.025", "0.05", "0.075", "0.1", "0.25", "0.5", "0.75", "1.0", "2.5", "5.0", "7.5", "10.0", "+Inf")
    }

    "join the same page through the bridge, without its _created series" in {
      val simpleclient = CollectorRegistry()
      val registry     = PrometheusRegistry()
      io.prometheus.client.Counter.build("jobs_total", "Jobs").register(simpleclient).inc()
      Bridge.join(simpleclient, registry): Unit
      SharedRegistry.shared(registry).unsafeRunSync(): Unit

      seriesOf(registry).keySet shouldBe Set(
        "jobs_total",
        "shipments_sent_total{carrier=\"omniva\"}",
        "shipments_sent_total{carrier=\"dpd\"}",
      )
    }

    "break the whole page when a name is in both registries, with no error at registration" in {
      val simpleclient = CollectorRegistry()
      val registry     = PrometheusRegistry()
      io.prometheus.client.Counter.build("shipments_sent_total", "Shipments by carrier").labelNames("carrier").register(simpleclient).labels("dpd").inc()
      Bridge.join(simpleclient, registry): Unit

      errorOf(SharedRegistry.shared(registry)) shouldBe None
      a[DuplicateLabelsException] should be thrownBy PrometheusScrape.text(registry)
    }
  }
