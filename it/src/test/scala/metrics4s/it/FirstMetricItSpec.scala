package metrics4s.it

import java.net.Socket

import scala.util.{Try, Using}

import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.matchers.should.Matchers

import cats.effect.IO

import metrics4s.it.docs.quickstart.FirstMetric

import cats.effect.unsafe.implicits.global

final class FirstMetricItSpec extends AnyWordSpec, Matchers:
  "the first counter" should {
    "serve a real scrape until release and close its port" in {
      val (port, result) = FirstMetric
        .server(0)
        .use { exporter =>
          IO.blocking(exporter.port -> Http.get(s"http://127.0.0.1:${exporter.port}/metrics"))
        }
        .unsafeRunSync()
      result._1 shouldBe 200
      result._2 should include("jobs_total 1")
      Try(Using.resource(Socket("127.0.0.1", port))(_ => ())).isFailure shouldBe true
    }
  }
