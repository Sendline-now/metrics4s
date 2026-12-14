package metrics4s.grafana

import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermission

import scala.concurrent.duration.given

import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.matchers.should.Matchers

import metrics4s.*

import scala.jdk.CollectionConverters.*

final class ValidationSpec extends AnyWordSpec, Matchers:
  private def board(stat: Stat, uid: String = "sample"): Dashboard =
    Dashboard(uid, "Demo", "demo", ServiceFilter.regex("""demo\.prod"""))(Stats(stat))

  "validation" should {
    "propagate invalid queries into coverage and reject unsafe file names" in {
      val invalid = board(Stat.infoBy(Definitions.build, "unknown"))
      invalid.checkedMissingSeries(Nil).isLeft shouldBe true
      invalid.checkedReads.isLeft shouldBe true
      board(Stat.gauge(Definitions.cacheSize), "../bad").writeTo(Path.of("target")).isLeft shouldBe true
    }

    "reject nonfinite quantiles without throwing on construction" in {
      List(Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity)
        .map(q => (Panel.quantile(Definitions.processTime, q).targets.isLeft, board(Stat.quantile(Definitions.processTime, q)).render.isLeft))
        .distinct shouldBe List(true -> true)
    }

    "adapt per-target stats and escape service regexes" in {
      val d    = board(Stat.gauge(Definitions.cacheSize, Pods.Each))
      d.render.toOption.get should include("sum by (pod)")
      val json = d.withScope(DashboardScope.JobInstance).render.toOption.get
      json should include("sum by (instance)")
      json should include("$job")
      json should not include "$namespace"
      Query.filtered(Query.selector("foo") + " / bar{}") shouldBe false
    }

    "escape what breaks a Markdown cell and keep the code a help text marks" in {
      val odd  = Labels.single[String]("kind")(using LabelValue.enumerated(List("a|b", "a\\d", "x`y"))(identity))
      val text = MetricsDoc.markdown(Counter("jobs", "one|two\n`three`").labelled[String](using odd))

      text should include("""| `kind`: `a\|b`, `a\d`, `` x`y `` | one\|two<br>`three` |""")
    }

    "start the axis at zero unless the values can go below it, or when the panel says they cannot" in {
      def floor(row: Row): Boolean =
        Dashboard("axis", "Axis", "demo", ServiceFilter.regex("demo"))(row).render.fold(error => fail(error.message), _.contains("\"min\": 0"))

      val raw = Panel.custom("Raw", "short", "A raw query")(Target(Query.selector("depth"), Set("depth")))

      (
        List(Panel.rate(Definitions.processed), Panel.latency(Definitions.processTime), Panel.gauge(Definitions.usage)).map(panel => floor(Row("Own")(panel))),
        List(Panel.gauge(Definitions.cacheSize), raw).map(panel => floor(Row("Own")(panel))),
        List(Panel.gauge(Definitions.cacheSize).fromZero, Panel.gauge(Definitions.cacheSize).fromZero.titled("Cache"), raw.fromZero).map(panel =>
          floor(Row("Own")(panel))
        ),
        floor(Rows.jvm),
      ) shouldBe (List(true, true, true), List(false, false), List(true, true, true), true)
    }

    "write a dashboard that everybody the directory lets in can read, and leave nothing else behind" in {
      val directory = Files.createTempDirectory("metrics4s-dashboard")
      val plain     = Files.writeString(directory.resolve("plain.json"), "{}")
      val written   = board(Stat.gauge(Definitions.cacheSize)).writeTo(directory).fold(error => throw error, identity)
      val again     = board(Stat.gauge(Definitions.cacheSize)).writeTo(directory)
      val posix     = directory.getFileSystem.supportedFileAttributeViews.contains("posix")

      def access(file: Path): Set[PosixFilePermission] = if posix then Files.getPosixFilePermissions(file).asScala.toSet else Set.empty

      (access(written), again.isRight, directory.toFile.list.toSet) shouldBe (access(plain), true, Set("plain.json", "sample.json"))
    }

    "refuse an alert that can never fire" in {
      val time    = Histogram.seconds("work_seconds", "Work", Buckets(1, 30))
      val highest = AlertRule.quantileAbove("Slow", time, 0.99, 30.seconds)

      (
        highest,
        highest.left.map(_.message),
        AlertRule.quantileAbove("Slow", time, 0.99, 29.seconds).isRight,
        AlertRule.shareAbove("Errors", Definitions.byOutcome, Ratio(1))(_ === Outcome.Error),
      ) shouldBe (
        Left(GrafanaError.UnreachableThreshold("Slow", 30.0, 30.0)),
        Left("Slow: the value never goes above 30.0, so an alert above 30.0 would never fire"),
        true,
        Left(GrafanaError.UnreachableThreshold("Errors", 1.0, 1.0)),
      )
    }
  }
