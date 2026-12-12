package metrics4s.internal

import java.util.concurrent.atomic.LongAdder

import scala.compiletime.asMatchable
import scala.concurrent.duration.FiniteDuration
import scala.util.control.NonFatal

import metrics4s.*

private[metrics4s] final class MetricsImpl[F[*]](val backend: MetricsBackend, config: MetricsConfig)(using F: Effect[F]) extends Metrics[F]:

  private val dropped                                   = LongAdder()
  override def droppedUpdates(using Effect[F]): F[Long] = F.delay(dropped.sum())

  def register[V, L](definition: CounterDef[V, L]): F[CounterOf[F, V, L]] =
    raised(registerCounter(definition))

  def register[V, L](definition: GaugeDef[V, L]): F[GaugeOf[F, V, L]] =
    raised(registerGauge(definition))

  def register[V, L](definition: HistogramDef[V, L]): F[HistogramOf[F, V, L]] =
    raised(registerHistogram(definition))

  def register[L](definition: InfoDef[L]): F[InfoOf[F, L]] =
    raised(registerInfo(definition))

  def registerAll[T <: Tuple](definitions: T)(using Tuple.Union[T] <:< MetricDef): F[Metrics.Instruments[F, T]] =
    F.map(allocatedAll(definitions).allocate)(_._1)

  override def allocatedAll[T <: Tuple](definitions: T)(using Tuple.Union[T] <:< MetricDef)(using Effect[F]): Allocated[F, Metrics.Instruments[F, T]] =
    Allocated(F.delay {
      var registered  = List.empty[Registration]
      val instruments = new Array[Object](definitions.productArity)
      try
        definitions.productIterator.zipWithIndex.foreach { (definition, index) =>
          val (instrument, registration) = registerAny(definition).fold(error => throw error.toThrowable, identity)
          registered = registration :: registered
          instruments(index) = instrument.asInstanceOf[Object]
        }
        val result = Tuple.fromArray(instruments).asInstanceOf[Metrics.Instruments[F, T]]
        (result, F.delay(MetricsImpl.releaseAll(registered, None)))
      catch
        case NonFatal(error) =>
          MetricsImpl.releaseAll(registered, Some(error))
          throw error
    })

  def observe[V, L](definition: ObservableDef[V, L])(report: Observer[V, L] => Unit): Allocated[F, Unit] =
    observeAll(())(Observation(definition)((_, observer) => report(observer)))

  def observeAll[S](read: => S)(observations: Observation[S]*): Allocated[F, Unit] =
    val all = IArray.from(observations)

    Allocated(
      F.flatMap(F.delay(registerObservations(all, () => read))) { registered =>
        F.map(Effect.fromEither(registered.left.map(_.toThrowable)))(registration => ((), F.delay(registration.unregister())))
      }
    )

  def observeAllF[S](read: F[S], timeout: FiniteDuration)(observations: Observation[S]*)(using dispatch: Dispatch[F]): Allocated[F, Unit] =
    dispatch.runner.flatMap(runner => observeAll(runner.unsafeRunTimed(read, timeout))(observations*))

  private def raised[A](register: => Either[MetricError, A]): F[A] =
    F.flatMap(F.delay(register))(result => Effect.fromEither(result.left.map(_.toThrowable)))

  private def registerAny(definition: Any): Either[MetricError, (Any, Registration)] =
    definition.asMatchable match
      case counter: CounterDef[?, ?]     => registerCounter(counter).map(instrument => (instrument, instrument.series))
      case gauge: GaugeDef[?, ?]         => registerGauge(gauge).map(instrument => (instrument, instrument.series))
      case histogram: HistogramDef[?, ?] => registerHistogram(histogram).map(instrument => (instrument, instrument.series))
      case info: InfoDef[?]              => registerInfo(info).map(instrument => (instrument, instrument.registration))
      case other                         => throw IllegalArgumentException(s"registerAll takes metric definitions, not $other")

  private def registerCounter[V, L](definition: CounterDef[V, L]): Either[MetricError, CounterImpl[F, V, L]] =
    cellsOf(definition, definition.labels, backend.counter(definition), MetricsImpl.ignoredCounter).map(CounterImpl(definition, _))

  private def registerGauge[V, L](definition: GaugeDef[V, L]): Either[MetricError, GaugeImpl[F, V, L]] =
    cellsOf(definition, definition.labels, backend.gauge(definition), MetricsImpl.ignoredGauge).map(GaugeImpl(definition, _))

  private def registerHistogram[V, L](definition: HistogramDef[V, L]): Either[MetricError, HistogramImpl[F, V, L]] =
    cellsOf(definition, definition.labels, backend.histogram(definition), MetricsImpl.ignoredHistogram).map(HistogramImpl(definition, _))

  private def registerInfo[L](definition: InfoDef[L]): Either[MetricError, InfoImpl[F, L]] =
    for
      _      <- MetricsImpl.validateLabels(definition)
      series <- MetricsImpl.attempt(definition)(backend.info(definition))
    yield InfoImpl(definition, series)

  private def cellsOf[C, L](definition: MetricDef, labels: Labels[L], open: => Either[MetricError, Series[C]], ignored: C): Either[MetricError, Cells[C, L]] =
    for
      _          <- MetricsImpl.validateLabels(definition)
      precreated <- MetricsImpl.precreation(definition, labels, config)
      fallback   <- MetricsImpl.fallback(definition, config)
      series     <- MetricsImpl.attempt(definition)(open)
      cells      <- MetricsImpl
                      .attempt(definition) {
                        Right(precreated match
                          case Some(size) => Cells.precreate(series, labels, size)
                          case None       =>
                            val capacity = config.limit(definition) / MetricsImpl.seriesEach(definition)
                            Cells.Lookup(series, labels, definition.name, capacity, config.overflow, fallback, ignored, dropping(definition)))
                      }
                      .left
                      .map { error =>
                        series.unregister()
                        error
                      }
    yield cells

  private def dropping(definition: MetricDef): () => Unit =
    lazy val exported =
      try backend.droppedUpdates(definition)
      catch case NonFatal(_) => MetricsImpl.ignoredCounter

    () =>
      dropped.increment()
      exported.add(1.0)

  private def registerObservations[S](observations: IArray[Observation[S]], read: () => S): Either[MetricError, Registration] =
    val definitions = observations.map(_.definition)

    definitions.headOption match
      case None        => Right(MetricsImpl.NoRegistration)
      case Some(first) =>
        for
          _            <- definitions.foldLeft[Either[MetricError, Unit]](Right(()))((acc, definition) => acc.flatMap(_ => MetricsImpl.validateLabels(definition)))
          registration <- MetricsImpl.attempt(first) {
                            backend.observe(
                              definitions,
                              sink =>
                                val state = read()
                                var index = 0
                                while index < observations.length do
                                  observations(index).collect(state, sink, index)
                                  index += 1
                            )
                          }
        yield registration

private[metrics4s] object MetricsImpl:
  private val ignoredCounter: CounterCell     = _ => ()
  private val ignoredHistogram: HistogramCell = _ => ()
  private val ignoredGauge: GaugeCell         = new GaugeCell:
    def set(value: Double): Unit = ()
    def add(delta: Double): Unit = ()

  private[internal] def releaseAll(registered: List[Registration], primary: Option[Throwable]): Unit =
    var failure = primary
    registered.foreach { registration =>
      try registration.unregister()
      catch
        case NonFatal(error) =>
          failure match
            case Some(original) => if original ne error then original.addSuppressed(error)
            case None           => failure = Some(error)
    }
    if primary.isEmpty then failure.foreach(error => throw error)

  private[internal] val NoRegistration: Registration = () => ()

  private[internal] def attempt[A](definition: MetricDef)(body: => Either[MetricError, A]): Either[MetricError, A] =
    try body
    catch case NonFatal(error) => Left(MetricError.BackendFailure(definition.name, error))

  private[internal] def validateLabels(definition: MetricDef): Either[MetricError, Unit] =
    val names = definition.labelNames.toList

    val invalid = names.view.flatMap(name => Naming.checkLabelName(name).left.toOption.map(reason => MetricError.InvalidLabelName(definition.name, name, reason)))

    val duplicated = names.diff(names.distinct).headOption.map(MetricError.DuplicateLabelName(definition.name, _))

    val clashing = names.view
      .zip(definition.labelDomains)
      .flatMap((name, domain) => domain.flatMap(values => values.toList.diff(values.distinct).headOption.map(MetricError.DuplicateLabelValue(definition.name, name, _))))

    invalid.headOption.orElse(duplicated).orElse(clashing.headOption).toLeft(())

  private[internal] def precreation[L](definition: MetricDef, labels: Labels[L], config: MetricsConfig): Either[MetricError, Option[Int]] =
    val limit = config.limit(definition)
    val each  = seriesEach(definition)

    labels.size.filter(_ => definition.preCreation != PreCreation.Never) match
      case _ if limit < each  => Left(MetricError.SeriesLimitTooLow(definition.name, Nil, each, each.toLong, limit))
      case None               => Right(None)
      case Some(combinations) =>
        val series = if combinations > Long.MaxValue / each then Long.MaxValue else combinations * each

        if series <= math.min(limit, config.preCreateLimit) then Right(Some(combinations.toInt))
        else if definition.preCreation == PreCreation.WithinLimit then Right(None)
        else
          val domains = definition.labelNames.toList.zip(definition.labelDomains.toList.map(_.fold(0)(_.length)))

          if limit < config.preCreateLimit
          then Left(MetricError.SeriesLimitTooLow(definition.name, domains, each, series, limit))
          else Left(MetricError.DomainTooLarge(definition.name, domains, each, series, config.preCreateLimit))

  private[internal] def fallback(definition: MetricDef, config: MetricsConfig): Either[MetricError, Option[IArray[String]]] =
    config.fallbacks.get(definition.name) match
      case Some(labels) if labels.names.toList != definition.labelNames.toList =>
        Left(MetricError.OverflowLabelsMismatch(definition.name, labels.names.toList, definition.labelNames.toList))
      case found                                                               => Right(found.map(_.values))

  private def seriesEach(definition: MetricDef): Int =
    definition match
      case histogram: HistogramDef[?, ?] => histogram.buckets.bounds.length + 3
      case _                             => 1
