package metrics4s.it.docs.alerts

import metrics4s.Ratio
import metrics4s.grafana.{AlertRule, GrafanaError}
import metrics4s.it.docs.quickstart.{Outcome, ProcessorMetrics}

import scala.concurrent.duration.given

object Alerts:
  val rules: Either[GrafanaError, String] =
    for
      errors  <- AlertRule.shareAbove("HighErrors", ProcessorMetrics.processed, Ratio(0.05))(_ === Outcome.Error)
      latency <- AlertRule.quantileAbove("SlowJobs", ProcessorMetrics.processTime, 0.99, 1.second)
    yield AlertRule.render("processor", List(errors, latency), hold = 1.minute, severity = "warning")
