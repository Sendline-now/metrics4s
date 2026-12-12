package metrics4s.it

import scala.concurrent.duration.given

import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.matchers.should.Matchers

import cats.effect.{Deferred, IO}
import sttp.client4.testing.BackendStub
import sttp.tapir.integ.cats.effect.CatsMonadError

import metrics4s.*
import metrics4s.http.*
import metrics4s.sttpclient.SttpMetrics
import metrics4s.testkit.MetricsTestkit

import cats.effect.unsafe.implicits.global
import metrics4s.runtime.cats.CatsInstances.given

final class SttpItSpec extends AnyWordSpec, Matchers:
  "the sttp listener" should {
    "abandon a canceled call without recording an outcome" in {
      import sttp.client4.*
      val kit           = MetricsTestkit()
      given Metrics[IO] = kit.metrics[IO]
      val run           =
        for
          ready <- Deferred[IO, Unit]
          rec   <- SttpMetrics.register[IO](Nil)
          stub   = BackendStub[IO](new CatsMonadError[IO]).whenAnyRequest.thenRespondF(ready.complete(()) *> IO.never[Response[sttp.client4.testing.StubBody]])
          client = SttpMetrics.wrap(stub, rec)(_ => None)
          f     <- basicRequest.get(uri"http://service.invalid/test").send(client).start
          _     <- ready.get
          _     <- f.cancel
        yield (kit.value(HttpClientMetrics.inFlight), kit.series.filter(_._1.startsWith("http_client_requests_total")).values.sum)
      run.timeout(4.seconds).unsafeRunSync() shouldBe (Some(0.0), 0.0)
    }

    "include the slow response body in response handling and close once on a decoding error" in {
      import java.net.InetSocketAddress
      import com.sun.net.httpserver.HttpServer
      import sttp.client4.*
      import sttp.client4.httpclient.HttpClientSyncBackend

      val kit           = MetricsTestkit()
      given Metrics[IO] = kit.metrics[IO]
      val rec           = SttpMetrics.register[IO](Nil).unsafeRunSync()
      val server        = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
      val _             = server.createContext(
        "/",
        exchange =>
          exchange.sendResponseHeaders(200, 2L)
          val body = exchange.getResponseBody
          body.write(65)
          body.flush()
          Thread.sleep(350)
          body.write(66)
          body.close()
      )
      server.start()
      val backend       = SttpMetrics.wrap(HttpClientSyncBackend(), rec)(_ => None)
      try
        val port     = server.getAddress.getPort
        val response = basicRequest.get(uri"http://127.0.0.1:$port/").send(backend)
        response.body shouldBe Right("AB")
        val labels   = (operation = Operation.Other)
        kit.histogram(HttpClientMetrics.handledDuration, labels).get.sum should be >= 0.3
        val decode   = basicRequest.get(uri"http://127.0.0.1:$port/").response(asStringAlways.map[String](_ => throw IllegalArgumentException("decode")))
        scala.util.Try(decode.send(backend)).isFailure shouldBe true
        kit.histogram(HttpClientMetrics.handledDuration, labels).get.count shouldBe 2L
        kit.value(HttpClientMetrics.inFlight) shouldBe Some(0.0)
        val streamed = sttp.client4.httpclient.fs2.HttpClientFs2Backend
          .resource[IO]()
          .use { raw =>
            val streaming = SttpMetrics.wrap(raw, rec)(_ => None)
            basicRequest.get(uri"http://127.0.0.1:$port/").response(asStreamAlways(sttp.capabilities.fs2.Fs2Streams[IO])(_.compile.toList)).send(streaming)
          }
          .unsafeRunSync()
        streamed.body shouldBe List(65.toByte, 66.toByte)
        kit.histogram(HttpClientMetrics.handledDuration, labels).get.count shouldBe 3L
        kit.value(HttpClientMetrics.inFlight) shouldBe Some(0.0)
      finally
        backend.close()
        server.stop(0)
    }

    "reopen an HTTP family whose histogram exceeds the startup budget" in {
      val kit           = MetricsTestkit()
      given Metrics[IO] = kit.metrics[IO]
      val recorder      = HttpServerMetrics(List.tabulate(666)(n => s"GET /route/$n")).allocated[IO]
      val observed      = recorder.use { r =>
        IO {
          val route = r.metrics.route(Some("GET /route/665"))
          r.finish(r.start(), route, StatusClass.Success)
          kit.histogram(r.metrics.duration, (route = route)).map(_.count)
        }
      }
      (observed >> observed).unsafeRunSync() shouldBe Some(1L)
      kit.families shouldBe empty
    }
  }
