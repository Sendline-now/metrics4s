package metrics4s.http4s

import java.util.concurrent.atomic.AtomicBoolean

import cats.data.{Kleisli, OptionT}
import cats.effect.kernel.{Async, Resource}
import org.http4s.{HttpRoutes, Request, Response}
import org.http4s.client.Client

import metrics4s.{Effect, Metrics}
import metrics4s.http.*

import cats.syntax.flatMap.given
import cats.syntax.functor.given
import metrics4s.runtime.cats.CatsInstances.given

object Http4sServerMetrics:
  def apply[F[*]](routes: Seq[String])(classify: Request[F] => Option[String])(using Metrics[F], Async[F]): F[HttpRoutes[F] => HttpRoutes[F]] =
    HttpServerMetrics(routes).register[F].map(recorder => middleware(recorder)(classify))

  def middleware[F[*]](recorder: HttpServerRecorder)(classify: Request[F] => Option[String])(using F: Async[F]): HttpRoutes[F] => HttpRoutes[F] =
    routes =>
      Kleisli { request =>
        OptionT {
          F.uncancelable { poll =>
            F.delay((recorder.metrics.route(classify(request)), recorder.start())).flatMap { (route, started) =>
              F.onCancel(F.attempt(poll(F.defer(routes(request).value))), F.delay(recorder.abandon())).flatMap { result =>
                val status = result.fold(_ => StatusClass.ServerError, _.fold(StatusClass.ClientError)(response => StatusClass.of(response.status.code)))
                Effect.recordResult(result)(F.delay(recorder.finish(started, route, status)))
              }
            }
          }
        }
      }

object Http4sClientMetrics:
  def apply[F[*]](client: Client[F], operations: Seq[String])(classify: Request[F] => Option[String])(using Metrics[F], Async[F]): F[Client[F]] =
    HttpClientMetrics(operations).register[F].map(recorder => wrap(client, recorder)(classify))

  def wrap[F[*]](client: Client[F], recorder: HttpClientRecorder)(classify: Request[F] => Option[String])(using F: Async[F]): Client[F] =
    Client[F] { request =>
      Resource
        .make(F.delay((recorder.metrics.operation(classify(request)), recorder.start(), AtomicBoolean(false)))) { (_, _, ended) =>
          F.delay(if ended.compareAndSet(false, true) then recorder.abandon())
        }
        .flatMap { (operation, started, ended) =>
          Resource
            .suspend(F.delay(client.run(request)))
            .attempt
            .evalMap(result => Effect.recordResult(result)(F.delay(if ended.compareAndSet(false, true) then recorder.finish(started, operation, statusOf(result)))))
        }
    }

  private def statusOf[F[*]](result: Either[Throwable, Response[F]]): ClientStatus =
    result.fold(_ => ClientStatus.Failed, response => ClientStatus.of(response.status.code))

object Http4sExporter:
  def routes[F[*]](scrape: => String)(using F: Async[F]): HttpRoutes[F] =
    HttpRoutes.of[F] {
      case request if request.method == org.http4s.Method.GET && request.pathInfo.renderString == "/metrics" =>
        F.blocking(Response[F]().withEntity(scrape))
    }
