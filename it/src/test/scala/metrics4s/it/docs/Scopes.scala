package metrics4s.it.docs.scopes

import cats.effect.IO

import metrics4s.*
import metrics4s.it.docs.quickstart.{Outcome, ProcessorMetrics}

import metrics4s.runtime.cats.syntax.given
import metrics4s.runtime.cats.CatsInstances.given

object Scopes:
  def scoped(job: IO[Unit])(using Metrics[IO]): IO[Unit] =
    Metrics[IO].allocatedAll((ProcessorMetrics.processed, ProcessorMetrics.processTime)).toResource.use { (processed, processTime) =>
      processTime.timed(job) >> processed.inc(Outcome.Ok)
    }

  def tour(item: String)(handle: String => IO[Unit])(using Metrics[IO]): IO[Unit] =
    for
      (processed, processTime, cacheSize) <-
        Metrics[IO].registerAll((ProcessorMetrics.processed, ProcessorMetrics.processTime, ProcessorMetrics.cacheSize))
      _                                   <- processTime.timed(handle(item)) // records how long handle(item) took
      _                                   <- processed.inc(Outcome.Ok)       // only an Outcome fits
      _                                   <- cacheSize.set(42)
    yield ()

  def explained(using Metrics[IO]): IO[String] =
    Metrics[IO].register(ProcessorMetrics.processed).attempt.map {
      case Right(_)                     => "registered"
      case Left(error: MetricException) =>
        error.error match
          case MetricError.AlreadyRegistered(metric) => s"${metric.value} is taken: is the registry shared with another copy of the app?"
          case other                                 => other.message
      case Left(other)                  => other.toString
    }
