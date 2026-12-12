package metrics4s.grafana

final class Target private (val expr: String, val legend: Option[String], val reads: Set[String]):
  def legendFormat(legend: String): Target = new Target(expr, Some(legend), reads)

  override def toString: String = s"Target($expr)"

object Target:
  def apply(expr: String, reads: Set[String]): Target = new Target(expr, None, reads)

  def apply(expr: String, legend: String, reads: Set[String]): Target = new Target(expr, Some(legend), reads)

enum DashboardScope:
  case Kubernetes, JobInstance

  private[grafana] def adapt(target: Target): Target =
    this match
      case Kubernetes  => target
      case JobInstance =>
        val expr   = Query.tokens.replaceAllIn(
          target.expr,
          matched =>
            val token       = matched.matched
            val replacement =
              if token == Query.Filter then """job=~"$job", instance=~"$instance""""
              else if token == "pod" then "instance"
              else token
            java.util.regex.Matcher.quoteReplacement(replacement)
        )
        val scoped = Target(expr, target.reads)
        target.legend.fold(scoped)(legend => scoped.legendFormat(legend.replace("{{pod}}", "{{instance}}")))

object Query:
  val Filter: String = """namespace="$namespace", service=~"$service", pod=~"$pod""""

  private[grafana] val tokens = (java.util.regex.Pattern.quote(Filter) + """|"(?:[^"\\]|\\.)*"|(?<=[(, ])pod(?=[,)])""").r

  private[grafana] def filtered(expr: String): Boolean =
    val skeleton  = tokens.replaceAllIn(expr, m => if m.matched == Filter then "\u0001" else if m.matched == "pod" then "pod" else "")
    val selectors = skeleton.split("\\{", -1).drop(1)
    selectors.nonEmpty && selectors.forall(_.dropWhile(_.isWhitespace).startsWith("\u0001")) && !skeleton.contains("#")

  val RateInterval: String = "$__rate_interval"

  def selector(series: String, matchers: String*): String = s"$series{${(Filter +: matchers).mkString(", ")}}"

  def rate(series: String, matchers: String*): String = s"rate(${selector(series, matchers*)}[$RateInterval])"

  def sumBy(labels: Seq[String])(expr: String): String =
    if labels.isEmpty
    then s"sum($expr)"
    else s"sum by (${labels.mkString(", ")}) ($expr)"

  def quantile(quantile: Double, bucket: String, by: Seq[String], matchers: String*): String =
    s"histogram_quantile($quantile, ${sumBy("le" +: by)(rate(bucket, matchers*))})"

  def legendOf(labels: Seq[String]): Option[String] =
    Option.when(labels.nonEmpty)(labels.map(label => s"{{$label}}").mkString(" "))
