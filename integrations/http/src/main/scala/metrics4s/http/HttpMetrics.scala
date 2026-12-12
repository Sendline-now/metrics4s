package metrics4s.http

import java.util.HashMap

import scala.concurrent.duration.{FiniteDuration, NANOSECONDS}

import metrics4s.*

final case class Route(template: String)

object Route:
  val Unmatched: Route = Route("unmatched")

final case class Operation(name: String)

object Operation:
  val Other: Operation = Operation("other")

enum StatusClass(val value: String):
  case Informational extends StatusClass("1xx")
  case Success       extends StatusClass("2xx")
  case Redirection   extends StatusClass("3xx")
  case ClientError   extends StatusClass("4xx")
  case ServerError   extends StatusClass("5xx")

object StatusClass:
  given LabelValue[StatusClass] = LabelValue.enumerated(StatusClass.values)(_.value)

  def of(code: Int): StatusClass =
    code / 100 match
      case 1 => Informational
      case 2 => Success
      case 3 => Redirection
      case 4 => ClientError
      case _ => ServerError

enum ClientStatus(val value: String):
  case Informational extends ClientStatus("1xx")
  case Success       extends ClientStatus("2xx")
  case Redirection   extends ClientStatus("3xx")
  case ClientError   extends ClientStatus("4xx")
  case ServerError   extends ClientStatus("5xx")
  case Failed        extends ClientStatus("failed")

object ClientStatus:
  given LabelValue[ClientStatus] = LabelValue.enumerated(ClientStatus.values)(_.value)

  def of(code: Int): ClientStatus = of(StatusClass.of(code))

  def of(status: StatusClass): ClientStatus =
    status match
      case StatusClass.Informational => Informational
      case StatusClass.Success       => Success
      case StatusClass.Redirection   => Redirection
      case StatusClass.ClientError   => ClientError
      case StatusClass.ServerError   => ServerError

final class HttpServerMetrics private (val routes: List[Route]):
  private val known = HashMap[String, Route]()
  routes.foreach(route => known.put(route.template, route): Unit)

  private given LabelValue[Route] = LabelValue.enumerated(routes :+ Route.Unmatched)(_.template)

  val requests: CounterDef[Long, (route: Route, status: StatusClass)] = HttpServerMetrics.requests.labelled[(route: Route, status: StatusClass)]

  val duration: HistogramDef[FiniteDuration, (route: Route)] = HttpServerMetrics.duration.labelled[(route: Route)]

  val inFlight: GaugeDef[Double, NoLabels] = HttpServerMetrics.inFlight

  val definitions: List[MetricDef] = List(requests, duration, inFlight)

  def route(template: Option[String]): Route = template.fold(Route.Unmatched)(known.getOrDefault(_, Route.Unmatched))

  def register[F[*]](using metrics: Metrics[F], F: Effect[F]): F[HttpServerRecorder] =
    F.map(allocated[F].allocate)(_._1)

  def allocated[F[*]](using metrics: Metrics[F], F: Effect[F]): Allocated[F, HttpServerRecorder] =
    metrics.allocatedAll((requests, duration, inFlight)).map { (requests, duration, inFlight) =>
      HttpServerRecorder(this, requests.unsafe, duration.unsafe, inFlight.unsafe)
    }

object HttpServerMetrics:
  private given LabelValue[Route] = LabelValue.bounded(_.template)

  val requests: CounterDef[Long, (route: Route, status: StatusClass)] =
    Counter("http_server_requests", "Handled HTTP requests by route template and status class")
      .withPreCreation(PreCreation.WithinLimit)
      .labelled[(route: Route, status: StatusClass)]

  val duration: HistogramDef[FiniteDuration, (route: Route)] =
    Histogram
      .seconds("http_server_request_seconds", "Time from the request to the response headers", Buckets.Normal)
      .withPreCreation(PreCreation.WithinLimit)
      .labelled[(route: Route)]

  val inFlight: GaugeDef[Double, NoLabels] = Gauge("http_server_in_flight", "HTTP requests being handled")

  val definitions: List[MetricDef] = List(requests, duration, inFlight)

  def apply(routes: Seq[String]): HttpServerMetrics = new HttpServerMetrics(routes.distinct.filterNot(_ == Route.Unmatched.template).map(Route(_)).toList)

final class HttpServerRecorder private[http] (
    val metrics: HttpServerMetrics,
    requests: CounterOf.Unsafe[Long, (route: Route, status: StatusClass)],
    duration: HistogramOf.Unsafe[FiniteDuration, (route: Route)],
    inFlight: GaugeOf.Unsafe[Double, NoLabels],
):
  private val active   = inFlight.precreatedCells.map(_(NoLabels))
  private val prepared =
    for
      counter <- requests.precreatedCells
      timer   <- duration.precreatedCells
    yield Prepared.build(metrics.routes :+ Route.Unmatched, StatusClass.values)(
      (route, status) => counter((route = route, status = status)),
      route => timer((route = route)),
    )

  def start(): Long =
    active match
      case Some(cell) => cell.add(1.0)
      case None       => inFlight.inc()
    System.nanoTime()

  def finish(started: Long, route: Route, status: StatusClass): Unit =
    abandon()
    prepared match
      case Some(points) => Prepared.lookup(points, route).finish(started, status.ordinal)
      case None         =>
        requests.inc((route = route, status = status))
        duration.observe((route = route), FiniteDuration(System.nanoTime() - started, NANOSECONDS))

  def abandon(): Unit =
    active match
      case Some(cell) => cell.add(-1.0)
      case None       => inFlight.dec()

final class HttpClientMetrics private (val operations: List[Operation], timing: HistogramDef[FiniteDuration, (operation: Operation)]):
  private val known = HashMap[String, Operation]()
  operations.foreach(operation => known.put(operation.name, operation): Unit)

  private given LabelValue[Operation] = LabelValue.enumerated(operations :+ Operation.Other)(_.name)

  val requests: CounterDef[Long, (operation: Operation, status: ClientStatus)] =
    HttpClientMetrics.requests.labelled[(operation: Operation, status: ClientStatus)]

  val duration: HistogramDef[FiniteDuration, (operation: Operation)] = timing.labelled[(operation: Operation)]

  val inFlight: GaugeDef[Double, NoLabels] = HttpClientMetrics.inFlight

  val definitions: List[MetricDef] = List(requests, duration, inFlight)

  def operation(name: Option[String]): Operation = name.fold(Operation.Other)(known.getOrDefault(_, Operation.Other))

  def register[F[*]](using metrics: Metrics[F], F: Effect[F]): F[HttpClientRecorder] =
    F.map(allocated[F].allocate)(_._1)

  def allocated[F[*]](using metrics: Metrics[F], F: Effect[F]): Allocated[F, HttpClientRecorder] =
    metrics.allocatedAll((requests, duration, inFlight)).map { (requests, duration, inFlight) =>
      HttpClientRecorder(this, requests.unsafe, duration.unsafe, inFlight.unsafe)
    }

object HttpClientMetrics:
  private given LabelValue[Operation] = LabelValue.bounded(_.name)

  val requests: CounterDef[Long, (operation: Operation, status: ClientStatus)] =
    Counter("http_client_requests", "HTTP requests sent by operation and status class, failed when no response came back")
      .withPreCreation(PreCreation.WithinLimit)
      .labelled[(operation: Operation, status: ClientStatus)]

  val duration: HistogramDef[FiniteDuration, (operation: Operation)] =
    Histogram
      .seconds("http_client_request_seconds", "Time from sending a request to its response headers", Buckets.Normal)
      .withPreCreation(PreCreation.WithinLimit)
      .labelled[(operation: Operation)]

  val handledDuration: HistogramDef[FiniteDuration, (operation: Operation)] =
    Histogram
      .seconds("http_client_response_handling_seconds", "Time until the client finishes response handling", Buckets.Normal)
      .withPreCreation(PreCreation.WithinLimit)
      .labelled[(operation: Operation)]

  val inFlight: GaugeDef[Double, NoLabels] = Gauge("http_client_in_flight", "HTTP requests waiting for a response")

  val definitions: List[MetricDef] = List(requests, duration, inFlight)

  def apply(operations: Seq[String]): HttpClientMetrics =
    new HttpClientMetrics(operations.distinct.filterNot(_ == Operation.Other.name).map(Operation(_)).toList, duration)

  def handled(operations: Seq[String]): HttpClientMetrics = new HttpClientMetrics(apply(operations).operations, handledDuration)

final class HttpClientRecorder private[http] (
    val metrics: HttpClientMetrics,
    requests: CounterOf.Unsafe[Long, (operation: Operation, status: ClientStatus)],
    duration: HistogramOf.Unsafe[FiniteDuration, (operation: Operation)],
    inFlight: GaugeOf.Unsafe[Double, NoLabels],
):
  private val active   = inFlight.precreatedCells.map(_(NoLabels))
  private val prepared =
    for
      counter <- requests.precreatedCells
      timer   <- duration.precreatedCells
    yield Prepared.build(metrics.operations :+ Operation.Other, ClientStatus.values)(
      (operation, status) => counter((operation = operation, status = status)),
      operation => timer((operation = operation)),
    )

  def start(): Long =
    active match
      case Some(cell) => cell.add(1.0)
      case None       => inFlight.inc()
    System.nanoTime()

  def finish(started: Long, operation: Operation, status: ClientStatus): Unit =
    abandon()
    prepared match
      case Some(points) => Prepared.lookup(points, operation).finish(started, status.ordinal)
      case None         =>
        requests.inc((operation = operation, status = status))
        duration.observe((operation = operation), FiniteDuration(System.nanoTime() - started, NANOSECONDS))

  def abandon(): Unit =
    active match
      case Some(cell) => cell.add(-1.0)
      case None       => inFlight.dec()

private final class Prepared(requests: Array[CounterCell], duration: HistogramCell):
  def finish(started: Long, status: Int): Unit =
    requests(status).add(1.0)
    duration.observe((System.nanoTime() - started).toDouble / 1e9)

private object Prepared:
  def lookup[K](points: HashMap[K, Prepared], key: K): Prepared =
    val point = points.get(key)
    if point == null then throw java.util.NoSuchElementException(s"$key is not one of the values this label was given")
    point

  def build[K, S](keys: List[K], statuses: Array[S])(counter: (K, S) => CounterCell, timer: K => HistogramCell): HashMap[K, Prepared] =
    val points = HashMap[K, Prepared]()
    keys.foreach { key =>
      points.put(key, Prepared(statuses.map(status => counter(key, status)), timer(key))): Unit
    }
    points
