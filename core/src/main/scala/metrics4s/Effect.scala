package metrics4s

export bridge4s.ExitCase

type Effect[F[*]] = bridge4s.Effect[F]

object Effect:
  inline def apply[F[*]](using F: Effect[F]): F.type = F

  def fromEither[F[*], A](either: Either[Throwable, A])(using F: Effect[F]): F[A] =
    either.fold(F.raiseError, F.pure)

  private[metrics4s] def recordResult[F[*], A](result: Either[Throwable, A])(record: => F[Unit])(using F: Effect[F]): F[A] =
    result match
      case Right(value) => F.map(F.suspend(record))(_ => value)
      case Left(error)  =>
        val attempted = F.handleErrorWith(F.suspend(record)) { problem =>
          if problem eq error then F.unit else F.delay(error.addSuppressed(problem))
        }
        F.flatMap(attempted)(_ => F.raiseError(error))

  def traverse_[F[*], A](values: Iterable[A])(f: A => F[Unit])(using F: Effect[F]): F[Unit] =
    values.foldLeft(F.unit) { (acc, value) =>
      F.flatMap(acc)(_ => f(value))
    }

  def whenA[F[*]](condition: Boolean)(action: => F[Unit])(using F: Effect[F]): F[Unit] =
    if condition
    then action
    else F.unit
