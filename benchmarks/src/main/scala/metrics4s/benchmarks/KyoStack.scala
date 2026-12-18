package metrics4s.benchmarks

import kyo.{Duration, KyoApp}

import metrics4s.runtime.kyo.KIO

import kyo.AllowUnsafe.embrace.danger
import metrics4s.runtime.kyo.KyoInstances.given

object KyoStack:
  def run[A](fa: KIO[A]): A = KyoApp.Unsafe.runAndBlock(Duration.Infinity)(fa).getOrThrow

  def metrics4s(): Calls = Metrics4sCalls[KIO]([A] => (fa: KIO[A]) => run(fa))
