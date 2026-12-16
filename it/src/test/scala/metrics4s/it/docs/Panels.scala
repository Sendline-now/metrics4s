package metrics4s.it.docs.panels

import metrics4s.grafana.*
import metrics4s.it.docs.quickstart.{Outcome, ProcessorMetrics}

object Panels:
  val row: Row =
    Row("Processing")(
      Panel.rate(ProcessorMetrics.processed).where(_ =!= Outcome.Ok).byAll.titled("Not processed, /s"),
      Panel.share(ProcessorMetrics.processed)(_ === Outcome.Error),
      Panel.quantile(ProcessorMetrics.processTime, 0.95),
      Panel.gauge(ProcessorMetrics.cacheSize).fromZero,
    )

  val custom: Panel =
    Panel
      .custom("Items per cache entry, /s", "ops", "Processed items for every entry in the cache.")(
        Target(
          s"sum(${Query.rate("processor_items_total")}) / sum(${Query.selector("processor_cache_entries")})",
          Set("processor_items_total", "processor_cache_entries"),
        )
      )
      .fromZero

  val portable: Dashboard =
    Dashboard("processor", "Line / processor", "line", ServiceFilter.regex("processor"))(row, Row("Cache")(custom)).withScope(DashboardScope.JobInstance)
