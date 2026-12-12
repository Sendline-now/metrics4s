package metrics4s.it

import scala.jdk.CollectionConverters.*
import scala.util.Using

import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.matchers.should.Matchers

import io.opentelemetry.sdk.metrics.SdkMeterProvider
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader
import io.prometheus.metrics.core.metrics.Histogram
import io.prometheus.metrics.model.registry.PrometheusRegistry
import io.prometheus.metrics.model.snapshots.{HistogramSnapshot, Labels}

final class TelemetryItSpec extends AnyWordSpec, Matchers:
  "experimental consumers" should {
    "consume a declared counter through the OpenTelemetry SDK" in {
      val jobs   = metrics4s.Counter("jobs", "Completed jobs")
      val reader = InMemoryMetricReader.create()
      Using.resource(SdkMeterProvider.builder().registerMetricReader(reader).build()) { provider =>
        val counter  = provider.get("metrics4s.it").counterBuilder(jobs.name.value).setDescription(jobs.help).build()
        counter.add(3)
        val measured = reader.collectAllMetrics().asScala.find(_.getName == jobs.name.value).get
        measured.getLongSumData.getPoints.iterator().next().getValue shouldBe 3L
      }
    }

    "read native histogram data and a trace exemplar from a registry snapshot" in {
      val registry = PrometheusRegistry()
      val trace    = "00112233445566778899aabbccddeeff"
      val duration = Histogram.builder().name("work_seconds").help("Work").nativeOnly().withExemplars().register(registry)
      duration.observeWithExemplar(0.25, Labels.of("trace_id", trace))
      val point    = registry.scrape().stream().findFirst().get().asInstanceOf[HistogramSnapshot].getDataPoints.get(0)
      point.hasNativeHistogramData shouldBe true
      point.getCount shouldBe 1L
      point.getExemplars.getLatest.getLabels.get("trace_id") shouldBe trace
    }
  }
