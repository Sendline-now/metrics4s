package metrics4s.it

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import cats.effect.IO

import metrics4s.*
import metrics4s.it.docs.alerts.Alerts
import metrics4s.it.docs.panels.Panels
import metrics4s.testkit.MetricsTestkit
import metrics4s.it.docs.scopes.Scopes
import metrics4s.it.docs.limits.{calls, config, Partner}
import metrics4s.it.docs.definitions.{CacheMetrics, Definitions}

import cats.effect.unsafe.implicits.global
import metrics4s.runtime.cats.CatsInstances.given

final class GuidesItSpec extends AnyWordSpec, Matchers:
  "the guides' examples" should {
    "record every kind of metric in the unit its name says" in {
      val testkit       = MetricsTestkit()
      given Metrics[IO] = testkit.metrics[IO]

      Definitions.recorded.unsafeRunSync()

      (
        testkit.value(CacheMetrics.hits),
        testkit.value(CacheMetrics.readBytes),
        testkit.value(CacheMetrics.usage),
        testkit.histogram(CacheMetrics.loadTime).map(_.sum),
        testkit.histogram(CacheMetrics.batchSize).map(_.sum),
      ) shouldBe (Some(1.0), Some(4096.0), Some(0.4), Some(0.003), Some(120.0))
    }

    "generate the buckets the comments beside them say" in {
      Definitions.buckets(List(2, 1)).map(_.toOption.map(_.bounds.toList).map(bounds => (bounds.head, bounds.last, bounds.size))) shouldBe List(
        Some((0.1, 1.0, 3)),
        Some((0.1, 1.0, 10)),
        Some((0.001, 2.048, 12)),
        None,
      )
    }

    "send what does not fit a limit to the labels set aside for it" in {
      val testkit = MetricsTestkit()
      val limited = config.withSeriesLimit(calls, 2)

      val counter = testkit.metrics[IO](limited).register(calls).unsafeRunSync()
      List("acme", "globex", "initech").foreach(id => counter.unsafe.inc(Partner(id)))

      (testkit.value(calls, Partner("acme")), testkit.value(calls, Partner("other"))) shouldBe (Some(1.0), Some(2.0))
    }

    "unregister a scope's metrics when it ends, and leave the registered ones" in {
      val testkit       = MetricsTestkit()
      given Metrics[IO] = testkit.metrics[IO]

      Scopes.scoped(IO(testkit.families.size shouldBe 2).void).unsafeRunSync()
      val after = testkit.families

      Scopes.tour("item")(_ => IO.unit).unsafeRunSync()

      (after, testkit.families.size, Scopes.explained.unsafeRunSync()) shouldBe (
        Set.empty,
        3,
        "processor_items is taken: is the registry shared with another copy of the app?",
      )
    }

    "render the panels, and the alerts" in {
      (Panels.portable.render.isRight, Alerts.rules.map(_.contains("HighErrors"))) shouldBe (true, Right(true))
    }
  }
