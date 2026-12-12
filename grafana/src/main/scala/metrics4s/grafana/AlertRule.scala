package metrics4s.grafana

import java.util.concurrent.TimeUnit

import scala.annotation.publicInBinary
import scala.concurrent.duration.FiniteDuration

import metrics4s.*

final class AlertRule private (val name: String, val expression: String):
  require(name.matches("[a-zA-Z_][a-zA-Z0-9_]*"), "Invalid alert name")

object AlertRule:
  inline def shareAbove[L](name: String, counter: CounterDef[Long, L], fraction: Ratio)(
      inline condition: LabelMatchers ?=> L => LabelMatch
  ): Either[GrafanaError, AlertRule] =
    share(name, counter, fraction, LabelSelector.matching(condition))

  @publicInBinary private[grafana] def share[L](name: String, counter: CounterDef[Long, L], fraction: Ratio, condition: LabelMatch): Either[GrafanaError, AlertRule] =
    if fraction.value >= 1 then Left(GrafanaError.UnreachableThreshold(name, fraction.value, 1.0))
    else
      condition.matcher(name, counter.labels).map { filter =>
        val series = counter.name.value + "_total"
        val part   = s"sum by (job) (rate($series{$filter}[5m]))"
        val total  = s"sum by (job) (rate($series[5m]))"
        AlertRule(name, s"($part / $total > ${fraction.value}) and ($total > 0)")
      }

  def quantileAbove[L](name: String, histogram: HistogramDef[FiniteDuration, L], quantile: Double, threshold: FiniteDuration): Either[GrafanaError, AlertRule] =
    require(threshold.length >= 0, "Negative alert threshold")
    val seconds = threshold.toUnit(TimeUnit.SECONDS)
    val highest = histogram.buckets.bounds.last

    if !(quantile > 0 && quantile < 1) then Left(GrafanaError.InvalidQuantile(name, quantile))
    else if seconds >= highest then Left(GrafanaError.UnreachableThreshold(name, seconds, highest))
    else
      val series  = histogram.name.value
      val buckets = s"sum by (job, le) (rate(${series}_bucket[5m]))"
      val count   = s"sum by (job) (rate(${series}_count[5m]))"
      Right(AlertRule(name, s"(histogram_quantile($quantile, $buckets) > $seconds) and ($count > 0)"))

  def rateAbove[L](name: String, counter: CounterDef[Long, L], perSecond: Double): AlertRule =
    require(perSecond.isFinite && perSecond >= 0, "Invalid rate threshold")
    AlertRule(name, s"sum by (job) (rate(${counter.name.value}_total[5m])) > $perSecond")

  def gaugeAbove[L](name: String, gauge: GaugeDef[Double, L], threshold: Double): AlertRule =
    require(threshold.isFinite, "Nonfinite alert threshold")
    AlertRule(name, s"${gauge.name.value} > $threshold")

  def render(group: String, rules: Seq[AlertRule], hold: FiniteDuration, severity: String = "warning"): String =
    import Json.*
    require(group.nonEmpty && rules.nonEmpty && severity.nonEmpty, "Missing alert group, rules or severity")
    require(hold.toSeconds > 0 && hold == scala.concurrent.duration.Duration(hold.toSeconds, "seconds"), "Use positive whole seconds")
    require(rules.map(_.name).distinct.size == rules.size, "Duplicate alert name")
    val entries = rules.map { rule =>
      obj("alert" -> str(rule.name), "expr" -> str(rule.expression), "for" -> str(s"${hold.toSeconds}s"), "labels" -> obj("severity" -> str(severity)))
    }
    obj("groups" -> arr(obj("name" -> str(group), "rules" -> arr(entries*)))).render + "\n"
