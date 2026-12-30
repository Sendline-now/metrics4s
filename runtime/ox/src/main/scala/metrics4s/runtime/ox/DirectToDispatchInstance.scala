package metrics4s.runtime.ox

import java.util.concurrent.{ExecutionException, FutureTask, TimeUnit, TimeoutException}

import scala.concurrent.duration.FiniteDuration

import ox.supervised

import metrics4s.{Allocated, Dispatch}

trait DirectToDispatchInstance:
  given directDispatch: Dispatch[Direct] = new Dispatch[Direct]:
    def runner: Allocated[Direct, Dispatch.Runner[Direct]] = Allocated[Direct, Dispatch.Runner[Direct]]((DirectToDispatchInstance.runner, ()))

object DirectToDispatchInstance extends DirectToDispatchInstance:
  private val runner: Dispatch.Runner[Direct] = new Dispatch.Runner[Direct]:
    def unsafeRunTimed[A](fa: Direct[A], timeout: FiniteDuration): A =
      val task   = FutureTask[A](() => supervised(fa))
      val thread = Thread(task, "metrics4s-ox-callback")
      thread.setDaemon(true)
      thread.start()

      try task.get(timeout.toNanos, TimeUnit.NANOSECONDS)
      catch
        case failed: ExecutionException                           => throw failed.getCause
        case abandoned: (TimeoutException | InterruptedException) =>
          val _ = task.cancel(true)
          throw abandoned
