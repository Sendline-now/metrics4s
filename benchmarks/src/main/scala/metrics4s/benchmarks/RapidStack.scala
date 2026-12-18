package metrics4s.benchmarks

import rapid.Task

import metrics4s.runtime.rapid.RapidInstances.given

object RapidStack:
  def run[A](fa: Task[A]): A = fa.sync()

  def metrics4s(): Calls = Metrics4sCalls[Task]([A] => (fa: Task[A]) => run(fa))
