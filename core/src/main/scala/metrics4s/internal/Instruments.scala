package metrics4s.internal

import scala.concurrent.duration.FiniteDuration

import metrics4s.*

private[metrics4s] final class CounterImpl[F[*], V, L](val definition: CounterDef[V, L], cells: Cells[CounterCell, L])(using F: Effect[F]) extends CounterOf[F, V, L]:

  private[metrics4s] def series: Series[CounterCell] = cells.series

  val unsafe: CounterOf.Unsafe[V, L] = new CounterOf.Unsafe[V, L]:
    override private[metrics4s] def precreatedCells: Option[L => CounterCell] = cells.precreated.map(_ => cells.apply)

    def add(labels: L, amount: V): Unit = cells(labels).add(definition.recorded.toDouble(amount))

  def add(labels: L, amount: V): F[Unit] = F.delay(unsafe.add(labels, amount))

  def unregister: F[Unit] = F.delay(cells.series.unregister())

private[metrics4s] final class GaugeImpl[F[*], V, L](val definition: GaugeDef[V, L], cells: Cells[GaugeCell, L])(using F: Effect[F]) extends GaugeOf[F, V, L]:

  private[metrics4s] def series: Series[GaugeCell] = cells.series

  val unsafe: GaugeOf.Unsafe[V, L] =
    val direct = new GaugeOf.Unsafe[V, L]:
      override private[metrics4s] def precreatedCells: Option[L => GaugeCell] = cells.precreated.map(_ => cells.apply)

      def set(labels: L, value: V): Unit = cells(labels).set(definition.recorded.toDouble(value))
      def add(labels: L, delta: V): Unit = cells(labels).add(definition.recorded.toDouble(delta))

    val writer =
      if cells.precreated.isDefined then direct
      else
        new GaugeOf.Unsafe[V, L]:
          def set(labels: L, value: V): Unit = cells.synchronized(direct.set(labels, value))
          def add(labels: L, delta: V): Unit = cells.synchronized(direct.add(labels, delta))

    if definition.unit.contains(MetricUnit.Ratio) then
      new GaugeOf.Unsafe[V, L]:
        def set(labels: L, value: V): Unit = writer.set(labels, value)
        def add(labels: L, delta: V): Unit = throw IllegalArgumentException("Use set for a ratio")
    else writer

  def set(labels: L, value: V): F[Unit] = F.delay(unsafe.set(labels, value))

  def add(labels: L, delta: V): F[Unit] = F.delay(unsafe.add(labels, delta))

  def replace(values: Map[L, V]): F[Unit] = F.delay(cells.synchronized(replaceNow(values)))

  def unregister: F[Unit] = F.delay(cells.series.unregister())

  def track[A](labels: L)(fa: => F[A])(using one: Double =:= V): F[A] =
    F.bracket(F.delay(if cells.precreated.isDefined then updateCell(labels) else cells.synchronized(updateCell(labels))))(_ => fa)(cell => F.delay(cell.add(-1.0)))

  private def updateCell(labels: L): GaugeCell =
    val cell = cells(labels)
    cell.add(1.0)
    cell

  def timed[A](labels: L)(fa: => F[A])(using seconds: FiniteDuration =:= V): F[A] =
    F.flatMap(F.monotonic) { start =>
      F.guaranteeCase(F.suspend(fa)) {
        case ExitCase.Canceled => F.unit
        case _                 => F.flatMap(F.monotonic)(end => set(labels, seconds(end - start)))
      }
    }

  private def replaceNow(values: Map[L, V]): Unit =
    cells match
      case precreated: Cells.Precreated[GaugeCell, L] =>
        val present = values.map((labels, value) => precreated.labels.index(labels) -> definition.recorded.toDouble(value))
        (0 until precreated.precreated.getOrElse(0)).foreach(index => precreated.at(index).set(present.getOrElse(index, 0.0)))
      case lookup: Cells.Lookup[GaugeCell, L]         =>
        val present: Map[Cells.Key, Double] = values.map((labels, value) => lookup.labels.key(labels) -> definition.recorded.toDouble(value))
        if present.size != values.size then throw IllegalArgumentException("Several gauge keys render to the same labels")
        lookup.retain(present.keySet)
        present.foreach((key, value) => lookup.resolve(key).set(value))

private[metrics4s] final class HistogramImpl[F[*], V, L](val definition: HistogramDef[V, L], cells: Cells[HistogramCell, L])(using F: Effect[F])
    extends HistogramOf[F, V, L]:

  private[metrics4s] def series: Series[HistogramCell] = cells.series

  val unsafe: HistogramOf.Unsafe[V, L] = new HistogramOf.Unsafe[V, L]:
    override private[metrics4s] def precreatedCells: Option[L => HistogramCell] = cells.precreated.map(_ => cells.apply)

    def observe(labels: L, value: V): Unit = cells(labels).observe(definition.recorded.toDouble(value))

  def observe(labels: L, value: V): F[Unit] = F.delay(unsafe.observe(labels, value))

  def unregister: F[Unit] = F.delay(cells.series.unregister())

  def timed[A](labels: L)(fa: => F[A])(using seconds: FiniteDuration =:= V): F[A] =
    F.flatMap(F.monotonic) { start =>
      F.guaranteeCase(F.suspend(fa)) {
        case ExitCase.Canceled => F.unit
        case _                 => F.flatMap(F.monotonic)(end => observe(labels, seconds(end - start)))
      }
    }

  def timedBy[A](fa: => F[A])(labels: Either[Throwable, A] => L)(using seconds: FiniteDuration =:= V): F[A] =
    F.flatMap(F.monotonic) { start =>
      F.flatMap(F.attempt(F.suspend(fa))) { result =>
        val recorded = F.flatMap(F.monotonic)(end => observe(labels(result), seconds(end - start)))
        Effect.recordResult(result)(recorded)
      }
    }

private[metrics4s] final class InfoImpl[F[*], L](val definition: InfoDef[L], series: InfoSeries)(using F: Effect[F]) extends InfoOf[F, L]:

  private[metrics4s] def registration: Registration = series

  val unsafe: InfoOf.Unsafe[L] = new InfoOf.Unsafe[L]:
    def set(labels: L): Unit = series.set(definition.labels.render(labels))

  def set(labels: L): F[Unit] = F.delay(unsafe.set(labels))

  def unregister: F[Unit] = F.delay(series.unregister())

private[metrics4s] final class MeasuredImpl[F[*], L, O, C](
    duration: HistogramOf[F, FiniteDuration, L],
    outcomes: CounterOf[F, Long, C],
    failed: O,
    labelled: (L, O) => C,
)(using F: Effect[F])
    extends Measured[F, L, O]:

  def measure[A](labels: L)(fa: => F[A])(outcome: A => O): F[A] =
    F.flatMap(F.monotonic) { start =>
      F.flatMap(F.attempt(F.suspend(fa))) { result =>
        val recorded = F.flatMap(F.monotonic)(end => record(labels, end - start, result.fold(_ => failed, outcome)))

        Effect.recordResult(result)(recorded)
      }
    }

  private def record(labels: L, elapsed: FiniteDuration, outcome: => O): F[Unit] =
    F.flatMap(duration.observe(labels, elapsed))(_ => F.flatMap(F.delay(labelled(labels, outcome)))(counted => outcomes.add(counted, 1L)))
