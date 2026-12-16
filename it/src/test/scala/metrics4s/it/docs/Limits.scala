package metrics4s.it.docs.limits

import metrics4s.*

final case class Partner(id: String)

object Partner:
  given LabelValue[Partner] = LabelValue.bounded(_.id)
  given Labels[Partner]     = Labels.single("partner")

val calls = Counter("partner_calls", "Calls by partner").labelled[Partner]

val config = MetricsConfig.default
  .withSeriesLimit(50000)                      // for every metric
  .withSeriesLimit(calls, 200)                 // for this one
  .withOverflowLabels(calls, Partner("other")) // where its updates go past the limit

enum Priority(val value: String):
  case Low  extends Priority("low-priority")
  case High extends Priority("high-priority")

object Priority:
  given LabelValue[Priority] = LabelValue.enumerated(Priority.values)(_.value)
