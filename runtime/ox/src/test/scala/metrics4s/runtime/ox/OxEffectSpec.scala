package metrics4s.runtime.ox

import scala.concurrent.duration.FiniteDuration

import ox.supervised

import metrics4s.{Allocated, EffectSuite}

import metrics4s.runtime.ox.syntax.given
import metrics4s.runtime.ox.OxInstances.given

final class OxEffectSpec extends EffectSuite[Direct]("ox Direct"):
  protected def unsafeRun[A](fa: Direct[A]): A                                                 = supervised(fa)
  protected def never[A]: Direct[A]                                                            = ox.never
  protected def timeout[A](fa: Direct[A], after: FiniteDuration): Direct[A]                    = ox.timeout(after)(fa)
  protected def useNative[A, B](allocated: Allocated[Direct, A])(f: A => Direct[B]): Direct[B] = supervised(f(allocated.toScope))
