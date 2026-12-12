package metrics4s.http4s

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AsyncWordSpec

import cats.effect.{Deferred, IO, Resource}
import cats.effect.testing.scalatest.AsyncIOSpec
import org.http4s.{HttpRoutes, Method, Request, Response, Status, Uri}
import org.http4s.client.Client
import org.http4s.dsl.io.*

import metrics4s.Metrics
import metrics4s.grafana.{Dashboard, Rows, ServiceFilter}
import metrics4s.http.*
import metrics4s.testkit.MetricsTestkit

import cats.syntax.traverse.given
import metrics4s.runtime.cats.CatsInstances.given

final class Http4sMetricsSpec extends AsyncWordSpec, AsyncIOSpec, Matchers:
  private val templates = List("GET /events/{id}", "POST /events")

  private val routes: HttpRoutes[IO] = HttpRoutes.of[IO] {
    case GET -> Root / "events" / "boom" => IO.raiseError(IllegalStateException("boom"))
    case GET -> Root / "events" / _      => Ok("event")
    case POST -> Root / "events"         => Created("created")
  }

  private def classify(request: Request[IO]): Option[String] =
    request.pathInfo.segments.toList.map(_.encoded) match
      case List("events", _) if request.method == Method.GET => Some("GET /events/{id}")
      case List("events") if request.method == Method.POST   => Some("POST /events")
      case _                                                 => None

  "the http4s server middleware" should {
    "count requests by route template and status class and time them, without leaving anything in flight" in {
      val testkit       = MetricsTestkit()
      given Metrics[IO] = testkit.metrics[IO]
      val defs          = HttpServerMetrics(templates)

      for
        middleware <- Http4sServerMetrics[IO](templates)(classify)
        app         = middleware(routes).orNotFound
        statuses   <- List(
                        Request[IO](Method.GET, Uri.unsafeFromString("/events/1")),
                        Request[IO](Method.GET, Uri.unsafeFromString("/events/2")),
                        Request[IO](Method.POST, Uri.unsafeFromString("/events")),
                        Request[IO](Method.GET, Uri.unsafeFromString("/missing")),
                      ).traverse(request => app.run(request).map(_.status))
        failed     <- app.run(Request[IO](Method.GET, Uri.unsafeFromString("/events/boom"))).attempt
      yield
        val event = Route("GET /events/{id}")
        (
          statuses,
          failed.isLeft,
          testkit.value(defs.requests, (route = event, status = StatusClass.Success)),
          testkit.value(defs.requests, (route = event, status = StatusClass.ServerError)),
          testkit.value(defs.requests, (route = Route("POST /events"), status = StatusClass.Success)),
          testkit.value(defs.requests, (route = Route.Unmatched, status = StatusClass.ClientError)),
          testkit.value(defs.requests, (route = Route.Unmatched, status = StatusClass.Redirection)),
          testkit.histogram(defs.duration, (route = event)).map(_.count),
          testkit.value(defs.inFlight),
          testkit.missingSeries(Dashboard("api", "Line / api", "line", ServiceFilter.regex("api"))(Rows.httpServer)),
        ) shouldBe (
          List(Status.Ok, Status.Ok, Status.Created, Status.NotFound),
          true,
          Some(2.0),
          Some(1.0),
          Some(1.0),
          Some(1.0),
          Some(0.0),
          Some(3L),
          Some(0.0),
          Set.empty,
        )
    }

    "leave nothing in flight and count nothing when a request is canceled before it is answered" in {
      val testkit       = MetricsTestkit()
      given Metrics[IO] = testkit.metrics[IO]
      val defs          = HttpServerMetrics(templates)

      for
        entered    <- Deferred[IO, Unit]
        middleware <- Http4sServerMetrics[IO](templates)(classify)
        app         = middleware(HttpRoutes.of[IO] { case GET -> Root / "events" / _ => entered.complete(()) *> IO.never }).orNotFound
        request    <- app.run(Request[IO](Method.GET, Uri.unsafeFromString("/events/1"))).start
        _          <- entered.get
        during      = testkit.value(defs.inFlight)
        _          <- request.cancel
      yield (during, testkit.value(defs.inFlight), testkit.histogram(defs.duration, (route = Route("GET /events/{id}"))).map(_.count)) shouldBe (
        Some(1.0),
        Some(0.0),
        Some(0L),
      )
    }

    "fail a request it cannot classify without leaving it in flight" in {
      val testkit       = MetricsTestkit()
      given Metrics[IO] = testkit.metrics[IO]
      val defs          = HttpServerMetrics(templates)

      for
        middleware <- Http4sServerMetrics[IO](templates)(_ => throw IllegalStateException("no template"))
        refused    <- middleware(routes).orNotFound.run(Request[IO](Method.GET, Uri.unsafeFromString("/events/1"))).attempt
      yield (refused.left.map(_.getMessage), testkit.value(defs.inFlight)) shouldBe (Left("no template"), Some(0.0))
    }
  }

  "the http4s client middleware" should {
    "count requests by operation and status class, and the ones that never got a response as failed" in {
      val testkit       = MetricsTestkit()
      given Metrics[IO] = testkit.metrics[IO]
      val defs          = HttpClientMetrics(List("get-event"))

      val upstream = Client.fromHttpApp(routes.orNotFound)
      val broken   = Client[IO](_ => Resource.raiseError[IO, Response[IO], Throwable](IllegalStateException("connection refused")))

      def operation(request: Request[IO]): Option[String] = Option.when(request.pathInfo.renderString.startsWith("/events/"))("get-event")

      for
        recorder <- defs.register[IO]
        client    = Http4sClientMetrics.wrap(upstream, recorder)(operation)
        failing   = Http4sClientMetrics.wrap(broken, recorder)(operation)
        _        <- client.status(Request[IO](Method.GET, Uri.unsafeFromString("/events/1")))
        _        <- client.status(Request[IO](Method.GET, Uri.unsafeFromString("/nowhere")))
        refused  <- failing.status(Request[IO](Method.GET, Uri.unsafeFromString("/events/2"))).attempt
      yield (
        testkit.value(defs.requests, (operation = Operation("get-event"), status = ClientStatus.Success)),
        testkit.value(defs.requests, (operation = Operation.Other, status = ClientStatus.ClientError)),
        testkit.value(defs.requests, (operation = Operation("get-event"), status = ClientStatus.Failed)),
        refused.isLeft,
        testkit.value(defs.inFlight),
        testkit.missingSeries(Dashboard("api", "Line / api", "line", ServiceFilter.regex("api"))(Rows.httpClient)),
      ) shouldBe (Some(1.0), Some(1.0), Some(1.0), true, Some(0.0), Set.empty)
    }

    "leave nothing in flight and count nothing when a call is canceled, as a timeout cancels it" in {
      val testkit       = MetricsTestkit()
      given Metrics[IO] = testkit.metrics[IO]
      val defs          = HttpClientMetrics(List("get-event"))

      for
        entered  <- Deferred[IO, Unit]
        recorder <- defs.register[IO]
        hanging   = Client[IO](_ => Resource.eval(entered.complete(()) *> IO.never[Response[IO]]))
        client    = Http4sClientMetrics.wrap(hanging, recorder)(_ => Some("get-event"))
        call     <- client.status(Request[IO](Method.GET, Uri.unsafeFromString("/events/1"))).start
        _        <- entered.get
        during    = testkit.value(defs.inFlight)
        _        <- call.cancel
      yield (
        during,
        testkit.value(defs.inFlight),
        ClientStatus.values.toList.flatMap(status => testkit.value(defs.requests, (operation = Operation("get-event"), status = status))).sum
      ) shouldBe (
        Some(1.0),
        Some(0.0),
        0.0,
      )
    }
  }

  "request construction" should {
    "finish both recordings when the underlying handler throws synchronously" in {
      val kit                    = MetricsTestkit()
      given Metrics[IO]          = kit.metrics[IO]
      val boom                   = IllegalStateException("before return")
      val broken: HttpRoutes[IO] = cats.data.Kleisli(_ => throw boom)
      val client                 = Client[IO](_ => throw boom)
      val request                = Request[IO]()
      for
        server  <- Http4sServerMetrics[IO](templates)(classify)
        wrapped <- Http4sClientMetrics[IO](client, templates)(classify)
        one     <- server(broken)(request).value.attempt
        two     <- wrapped.run(request).use_.attempt
      yield (one, two, kit.value(HttpServerMetrics(templates).inFlight), kit.value(HttpClientMetrics(templates).inFlight)) shouldBe
        (Left(boom), Left(boom), Some(0.0), Some(0.0))
    }
  }

  "the exporter" should {
    "scrape afresh on GET /metrics and ignore other paths" in {
      val kit = MetricsTestkit()
      val app = Http4sExporter.routes[IO](kit.text).orNotFound
      val get = app.run(Request[IO](Method.GET, Uri.unsafeFromString("/metrics"))).flatMap(_.as[String])
      for
        before  <- get
        counter <- kit.metrics[IO].register(metrics4s.Counter("calls", "Calls"))
        _       <- counter.inc()
        after   <- get
        other   <- app.run(Request[IO]())
      yield (before.contains("calls_total"), after.contains("calls_total 1"), other.status) shouldBe (false, true, Status.NotFound)
    }
  }

  "an exhausted server metric" should {
    "preserve the handler error when a new series is rejected" in {
      val kit           = MetricsTestkit()
      val config        = metrics4s.MetricsConfig.default.withSeriesLimit(HttpServerMetrics.requests, 1).withOverflow(metrics4s.Overflow.Reject)
      given Metrics[IO] = kit.metrics[IO](config)
      val boom          = IllegalStateException("handler")
      val first         = Request[IO](Method.GET, Uri.unsafeFromString("/events/1"))
      val second        = Request[IO](Method.POST, Uri.unsafeFromString("/events"))
      val app           = HttpRoutes.of[IO] {
        case request if request.method == Method.GET => Ok("ok")
        case _                                       => IO.raiseError(boom)
      }
      for
        middleware <- Http4sServerMetrics[IO](templates)(classify)
        _          <- middleware(app)(first).value
        result     <- middleware(app)(second).value.attempt
      yield (result.left.toOption, boom.getSuppressed.length, kit.value(HttpServerMetrics.inFlight)) shouldBe (Some(boom), 1, Some(0.0))
    }
  }
