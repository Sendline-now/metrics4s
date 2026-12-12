package metrics4s.testkit

import java.util.concurrent.{CompletableFuture, CyclicBarrier, Executors, TimeUnit}

import scala.compiletime.testing.typeCheckErrors
import scala.concurrent.duration.given

import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.matchers.should.Matchers

import metrics4s.*
import metrics4s.prometheus.PrometheusBackend

import metrics4s.Eval.given

final class ContractsSpec extends AnyWordSpec, Matchers:
  private val jobs      = Counter("created_jobs", "Jobs")
  private val byKey     = jobs.labelled[Provider]
  private val queueSize = Gauge("queue_size", "Size").labelled[Provider]
  private val one       = Provider("one")
  private val two       = Provider("two")

  private case class Invalid(created: CounterOf[Eval, Long, NoLabels], queued: GaugeOf[Eval, Double, Provider]):
    require(created.definition.help.isEmpty)

  private def concurrent(body: Int => Unit): Unit =
    val pool    = Executors.newFixedThreadPool(8)
    val barrier = CyclicBarrier(8)
    try
      val tasks = Vector.tabulate(8)(index =>
        CompletableFuture.runAsync(
          () => {
            barrier.await(10, TimeUnit.SECONDS): Unit
            body(index)
          },
          pool
        )
      )
      tasks.foreach(_.get(20, TimeUnit.SECONDS))
    finally pool.shutdownNow(): Unit

  "registration" should {
    "roll back a failed product constructor and release reusable scopes" in {
      val kit = MetricsTestkit()
      val m   = kit.metrics[Eval]
      Eval.run(m.register(Gauge("keep", "Existing")))
      Eval.attempt(m.registerAs[Invalid]((created = jobs, queued = queueSize))).isLeft shouldBe true
      Eval.run(m.allocatedAll((jobs, queueSize)).use(pair => pair._1.inc()))
      Eval.run(m.allocated(jobs).use(_.inc()))
      kit.families shouldBe Set("keep")
    }

    "continue reverse rollback even when an unregister operation fails" in {
      val backend = FakeBackend()
      val m       = Metrics.of[Eval](backend)
      backend.failRelease = Some("queue_size")
      val failure = Eval.attempt(m.registerAs[Invalid]((created = jobs, queued = queueSize))).left.toOption.get
      failure shouldBe a[IllegalArgumentException]
      backend.released.reverse shouldBe List("queue_size", "created_jobs")
      backend.failRelease = None
      Eval.run(m.allocatedAll((jobs, queueSize)).use(_ => Effect[Eval].unit))
      backend.isRegistered("created_jobs") shouldBe false
    }

    "read each callback snapshot once under concurrent scrapes" in {
      val kit    = MetricsTestkit()
      val m      = kit.metrics[Eval]
      val reads  = java.util.concurrent.atomic.AtomicInteger()
      val sample = Gauge("sample", "Sample")
      Eval.run(m.observe(sample)(_.report(reads.incrementAndGet().toDouble)).use { _ =>
        Effect[Eval].delay(concurrent(_ => require(kit.value(sample).exists(_ > 0))))
      })
      reads.get() shouldBe 8
    }

    "recover callback diagnostics across registry clear and multiple backends" in {
      val kit           = MetricsTestkit()
      val broken        = Gauge("broken_read", "Broken")
      def check(): Unit =
        val first  = kit.metrics[Eval].observe(broken)(_ => throw IllegalStateException())
        val second = kit.metrics[Eval].observe(Gauge("another_read", "Another"))(_.report(1.0))
        Eval.run(
          first
            .flatMap(_ => second)
            .use(_ =>
              Effect[Eval].delay {
                kit.text: Unit
                kit.series("""metrics4s_callback_errors_total{metric="broken_read"}""") should be >= 1.0
              }
            )
        ): Unit
      check()
      kit.registry.clear()
      check()
      succeed
    }
  }

  "active series" should {
    "admit at most three distinct concurrent writers" in {
      val kit = MetricsTestkit()
      val m   = kit.metrics[Eval](MetricsConfig.default.withSeriesLimit(byKey, 3))
      val c   = Eval.run(m.register(byKey))
      concurrent(i => c.unsafe.inc(Provider(i.toString)))
      kit.labelValues(byKey).size shouldBe 3
      Eval.run(m.droppedUpdates) shouldBe 5L
    }

    "reserve a fallback inside the limit and charge for histogram buckets" in {
      val kit             = MetricsTestkit()
      val time            = Histogram.seconds("work_seconds", "Work", Buckets(0.1, 1)).labelled[Provider]
      val other           = Provider("other")
      val m               = kit.metrics[Eval](MetricsConfig.default.withSeriesLimit(2).withOverflowLabels(byKey, other).withSeriesLimit(time, 9))
      val (counter, hist) = Eval.run(m.registerAll((byKey, time)))
      List(one, two, two).foreach { key =>
        counter.unsafe.inc(key)
        hist.unsafe.observe(key, 1.second)
      }
      kit.value(byKey, other) shouldBe Some(2.0)
      kit.labelValues(time) shouldBe Set(List("one"))
      Eval.run(m.droppedUpdates) shouldBe 2L
    }

    "export what was dropped by metric once the first update is dropped" in {
      val kit     = MetricsTestkit()
      val m       = kit.metrics[Eval](MetricsConfig.default.withSeriesLimit(1))
      val counter = Eval.run(m.register(byKey))
      val before  = kit.families

      List(one, two, two).foreach(counter.unsafe.inc(_))

      (before, kit.series.get(s"""${PrometheusBackend.DroppedUpdates}_total{metric="created_jobs"}""")) shouldBe (Set("created_jobs"), Some(2.0))
    }

    "keep dropping when the name of the exported counter is taken" in {
      val kit     = MetricsTestkit()
      val m       = kit.metrics[Eval](MetricsConfig.default.withSeriesLimit(1))
      val _       = Eval.run(m.register(Counter("metrics4s_dropped_updates", "Taken")))
      val counter = Eval.run(m.register(byKey))

      List(one, two).foreach(counter.unsafe.inc(_))

      (kit.labelValues(byKey), Eval.run(m.droppedUpdates)) shouldBe (Set(List("one")), 1L)
    }

    "find the fallback by the metric's name, and refuse one labelled otherwise" in {
      val kit     = MetricsTestkit()
      val config  = MetricsConfig.default.withSeriesLimit(2).withOverflowLabels(byKey, Provider("other"))
      val counter = Eval.run(kit.metrics[Eval](config).register(byKey.withPreCreation(PreCreation.WithinLimit)))
      val zoned   = jobs.labelled[(zone: Provider)]

      List(one, two, two).foreach(counter.unsafe.inc(_))

      (kit.value(byKey, Provider("other")), Eval.attempt(MetricsTestkit().metrics[Eval](config).register(zoned)).left.map(_.getMessage).map(_ => ())) shouldBe (
        Some(2.0),
        Left("created_jobs: its overflow labels are for (provider) and the metric is labelled by (zone)"),
      )
    }

    "name the limit that is in the way" in {
      val tenants = Counter("tenant_jobs", "Jobs").labelled[String](using Labels.single[String]("tenant")(using LabelValue.enumerated(List("a", "b", "c"))(identity)))
      val time    = Histogram.seconds("work_seconds", "Work", Buckets(0.1, 1))

      def refusal(config: MetricsConfig, definition: MetricDef): Option[String] =
        val metrics = MetricsTestkit().metrics[Eval](config)
        definition match
          case counter: CounterDef[?, ?]     => Eval.attempt(metrics.register(counter)).left.toOption.map(_.getMessage)
          case histogram: HistogramDef[?, ?] => Eval.attempt(metrics.register(histogram)).left.toOption.map(_.getMessage)
          case _                             => None

      (
        refusal(MetricsConfig.default.withSeriesLimit(2), tenants),
        refusal(MetricsConfig.default.withSeriesLimit(4), time),
        refusal(MetricsConfig.default.withPreCreateLimit(2), tenants),
      ) shouldBe (
        Some(
          "tenant_jobs: 3 tenant = 3 series, more than the 2 a metric may have; raise it with MetricsConfig.withSeriesLimit, " +
            "or define it withoutPreCreation, or withPreCreation(PreCreation.WithinLimit)"
        ),
        Some("work_seconds: 5 series, more than the 4 a metric may have; raise it with MetricsConfig.withSeriesLimit"),
        Some(
          "tenant_jobs: 3 tenant = 3 series, more than the 2 a metric creates up front; raise MetricsConfig.preCreateLimit, " +
            "or define it withoutPreCreation, or withPreCreation(PreCreation.WithinLimit)"
        ),
      )
    }

    "keep the old snapshot on rejection and serialize concurrent set and replace" in {
      val kit   = MetricsTestkit()
      val gauge = Eval.run(kit.metrics[Eval](MetricsConfig.default.withSeriesLimit(1).withOverflow(Overflow.Reject)).register(queueSize))
      gauge.unsafe.set(one, 1)
      Eval.attempt(gauge.replace(Map(one -> 2.0, two -> 3.0))).isLeft shouldBe true
      kit.value(queueSize, one) shouldBe Some(1.0)
      concurrent(i => if i % 2 == 0 then gauge.unsafe.set(one, i.toDouble) else Eval.run(gauge.replace(Map.empty)))
      Eval.run(gauge.replace(Map(two -> 4.0)))
      kit.labelValues(queueSize) shouldBe Set(List("two"))
      kit.value(queueSize, two) shouldBe Some(4.0)
    }

    "only zero a missing gauge if precreated" in {
      val kit = MetricsTestkit()
      val m   = kit.metrics[Eval]
      val d   = Gauge("by_result", "Result").labelled[Outcome]
      List(d, d.withoutPreCreation, d.withPreCreation(PreCreation.WithinLimit)).map { definition =>
        Eval.run(
          m.allocated(definition)
            .use(g =>
              Effect[Eval].delay {
                g.unsafe.set(Outcome.Ok, 2)
                Eval.run(g.replace(Map.empty))
                kit.value(d, Outcome.Ok)
              }
            )
        )
      } shouldBe List(Some(0.0), None, Some(0.0))
    }
  }

  "contracts" should {
    "round trip finite label products in both field orders" in {
      val a = summon[Labels[ByOutcome]]
      val b = summon[Labels[(source: Source, outcome: Outcome)]]
      for outcome <- Outcome.values; source <- Source.values do
        val left  = ByOutcome(outcome, source)
        val right = (source = source, outcome = outcome)
        a.renderAt(a.index(left)).toList shouldBe a.render(left).toList
        b.renderAt(b.index(right)).toList shouldBe b.render(right).toList
      succeed
    }

    "saturate a huge finite product and handle empty domains" in {
      val fields = List.fill(64)(summon[LabelValue[Boolean]].asInstanceOf[LabelValue[Any]])
      val huge   = Labels.fromFields[Boolean](List.tabulate(64)(i => s"flag_$i"), fields, (v, _) => v)
      huge.size shouldBe Some(Long.MaxValue)
      val none   = LabelValue.enumerated(List.empty[String])(identity)
      Labels.single[String]("key")(using none).size shouldBe Some(0L)
    }

    "parse timestamps independently of spaces and quotes in labels" in {
      val key = """jobs{worker="a \"b c\""}"""
      MetricsTestkit.parse(s"$key 7 1700000000000\njobs 9 123") shouldBe Map(key -> 7.0, "jobs" -> 9.0)
    }

    "check units and disallow untyped increments" in {
      Ratio.from(Double.NaN) shouldBe None
      Ratio.from(1.1) shouldBe None
      ByteCount.from(-1L) shouldBe None
      typeCheckErrors("def invalid(c: CounterOf[Eval, ByteCount, NoLabels]) = c.inc()").nonEmpty shouldBe true
      typeCheckErrors("def invalid(g: GaugeOf[Eval, Ratio, NoLabels]) = g.inc()").nonEmpty shouldBe true
    }

    "detect changes to units, kind, labels, buckets, and name" in {
      val old    = Histogram.seconds("work_seconds", "Work", Buckets(1))
      val next   = Histogram.seconds("work_seconds", "Work", Buckets(2))
      val before = MetricSchema.of(jobs, old, queueSize)
      val after  = MetricSchema.of(byKey, next, Gauge("another_size", "New"))
      before.diff(after).map(_.name) shouldBe List("another_size", "created_jobs", "queue_size", "work_seconds")
      before.diff(before) shouldBe Nil
    }
  }
