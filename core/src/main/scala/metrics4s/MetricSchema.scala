package metrics4s

final case class MetricSchema private (entries: Map[String, MetricSchema.Entry]):
  def diff(next: MetricSchema): List[MetricSchema.Change] =
    (entries.keySet ++ next.entries.keySet).toList.sorted.flatMap { name =>
      val previous = entries.get(name)
      val current  = next.entries.get(name)
      Option.when(previous != current)(MetricSchema.Change(name, previous, current))
    }

object MetricSchema:
  final case class Entry(kind: MetricKind, unit: Option[MetricUnit], labels: List[(String, Option[List[String]])], buckets: List[Double])
  final case class Change(name: String, before: Option[Entry], after: Option[Entry])

  def of(definitions: MetricDef*): MetricSchema =
    val entries = definitions.map { definition =>
      val bounds = definition match
        case histogram: HistogramDef[?, ?] => histogram.buckets.bounds.toList
        case _                             => Nil
      val labels = definition.labelNames.toList.zip(definition.labelDomains.toList.map(_.map(_.toList)))
      definition.name.value -> Entry(definition.kind, definition.unit, labels, bounds)
    }.toMap
    require(entries.size == definitions.size, "Duplicate metric name in schema")
    MetricSchema(entries)
