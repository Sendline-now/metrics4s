package metrics4s.benchmarks

import java.time.Duration

import scala.annotation.tailrec
import scala.concurrent.duration.{FiniteDuration, MILLISECONDS}

import metrics4s.*
import metrics4s.http.StatusClass

enum Method derives LabelValue:
  case Get, Post, Put, Delete

enum Outcome derives LabelValue:
  case Success, ClientError, ServerError

type RequestLabels = (method: Method, outcome: Outcome)

final case class Path(value: String)

object Path:
  val all: List[Path] = List.tabulate(200)(index => Path(s"GET /resources/$index/{id}"))

  given LabelValue[Path] = LabelValue.enumerated(all)(_.value)

type Direct[A] = A

object Direct:
  given Effect[Direct] = new Effect[Direct]:
    def pure[A](a: A): A                                                              = a
    def delay[A](a: => A): A                                                          = a
    def map[A, B](fa: A)(f: A => B): B                                                = f(fa)
    def flatMap[A, B](fa: A)(f: A => B): B                                            = f(fa)
    def raiseError[A](error: Throwable): A                                            = throw error
    def handleErrorWith[A](fa: A)(f: Throwable => A): A                               = fa
    def guaranteeCase[A](fa: A)(finalizer: ExitCase => Unit): A                       =
      finalizer(ExitCase.Succeeded)
      fa
    def bracketCase[A, B](acquire: A)(use: A => B)(release: (A, ExitCase) => Unit): B =
      val result = use(acquire)
      release(acquire, ExitCase.Succeeded)
      result

    @tailrec
    def tailRecM[A, B](initial: A)(f: A => Either[A, B]): B =
      f(initial) match
        case Left(next)   => tailRecM(next)(f)
        case Right(value) => value

object Fixture:
  val method: String  = "get"
  val outcome: String = "success"
  val route: String   = "GET /resources/57/{id}"
  val status: String  = "2xx"

  val methods: List[String]  = Method.values.toList.map(summon[LabelValue[Method]].render)
  val outcomes: List[String] = Outcome.values.toList.map(summon[LabelValue[Outcome]].render)
  val routes: List[String]   = List.tabulate(100)(index => s"GET /resources/$index/{id}")
  val statuses: List[String] = StatusClass.values.toList.map(_.value)

  val seconds: Double          = 0.12
  val duration: FiniteDuration = FiniteDuration(120, MILLISECONDS)
  val elapsed: Duration        = Duration.ofMillis(120)
  val depth: Double            = 3.0

  val bounds: List[Double]      = Buckets.Normal.bounds.toList
  val objectives: Seq[Duration] = bounds.map(bound => Duration.ofNanos(math.round(bound * 1e9)))

  def exemplarsOff(): Unit = System.setProperty("io.prometheus.metrics.exemplars_enabled", "false"): Unit

object Scraped:
  val Buckets: Int = Fixture.bounds.size + 1

  def require(text: String, metric: String, labels: (String, String)*): Unit =
    if !text.linesIterator.exists(line => named(line, metric) && labelled(line, labels) && value(line).exists(_ > 0))
    then throw IllegalStateException(s"No $metric series with ${labels.mkString(", ")} and a value above zero in the scrape:\n$text")

  def histogram(text: String, metric: String, labels: (String, String)*): Unit =
    val found = text.linesIterator.count(line => bucket(line, metric) && labelled(line, labels))
    if found != Buckets
    then throw IllegalStateException(s"$metric with ${labels.mkString(", ")} has $found buckets instead of $Buckets in the scrape:\n$text")

  def series(text: String, metric: String, suffix: String): Int =
    text.linesIterator.count(line => named(line, metric) && name(line).endsWith(suffix))

  def buckets(text: String, metric: String): Int =
    text.linesIterator.count(line => bucket(line, metric))

  private def name(line: String): String =
    line.takeWhile(char => char != '{' && char != ' ')

  private def named(line: String, metric: String): Boolean =
    val found = name(line)
    found == metric || found.startsWith(s"${metric}_")

  private def bucket(line: String, metric: String): Boolean =
    named(line, metric) && name(line).endsWith("_bucket")

  private def labelled(line: String, labels: Seq[(String, String)]): Boolean =
    labels.forall((key, label) => line.contains(s"$key=\"$label\""))

  private def value(line: String): Option[Double] =
    val rest = if line.contains('}') then line.substring(line.lastIndexOf('}') + 1) else line.substring(name(line).length)
    rest.trim.takeWhile(_ != ' ').toDoubleOption
