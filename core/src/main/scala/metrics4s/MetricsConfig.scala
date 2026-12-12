package metrics4s

enum Overflow:
  case Drop, Reject

final class MetricsConfig private (
    val preCreateLimit: Int,
    val seriesLimit: Int,
    val overflow: Overflow,
    private[metrics4s] val limits: Map[MetricName, Int],
    private[metrics4s] val fallbacks: Map[MetricName, MetricsConfig.Fallback],
):
  require(preCreateLimit >= 0 && seriesLimit > 0, "Invalid series budget")

  def withPreCreateLimit(limit: Int): MetricsConfig = MetricsConfig(limit, seriesLimit, overflow, limits, fallbacks)

  def withSeriesLimit(limit: Int): MetricsConfig = MetricsConfig(preCreateLimit, limit, overflow, limits, fallbacks)

  def withSeriesLimit(metric: MetricDef, limit: Int): MetricsConfig =
    require(limit > 0, "The series limit must be positive")
    MetricsConfig(preCreateLimit, seriesLimit, overflow, limits.updated(metric.name, limit), fallbacks)

  def withOverflow(mode: Overflow): MetricsConfig = MetricsConfig(preCreateLimit, seriesLimit, mode, limits, fallbacks)

  def withOverflowLabels[V, L](metric: CounterDef[V, L], labels: L): MetricsConfig = withFallback(metric.name, metric.labels, labels)

  def withOverflowLabels[V, L](metric: HistogramDef[V, L], labels: L): MetricsConfig = withFallback(metric.name, metric.labels, labels)

  private[metrics4s] def limit(metric: MetricDef): Int = limits.getOrElse(metric.name, seriesLimit)

  private def withFallback[L](metric: MetricName, labels: Labels[L], values: L): MetricsConfig =
    MetricsConfig(preCreateLimit, seriesLimit, overflow, limits, fallbacks.updated(metric, MetricsConfig.Fallback(labels.names, labels.render(values))))

  override def toString: String = s"MetricsConfig(preCreateLimit=$preCreateLimit, seriesLimit=$seriesLimit, overflow=$overflow)"

object MetricsConfig:
  private[metrics4s] final class Fallback(val names: IArray[String], val values: IArray[String])

  val default: MetricsConfig = MetricsConfig(10000, 100000, Overflow.Drop, Map.empty, Map.empty)
