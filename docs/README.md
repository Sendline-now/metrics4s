# metrics4s guides

[← back to the README](../README.md)

Each guide starts with a working example and then lists the details. Read [Getting started](getting-started.md)
first; the rest can be read in any order.

## Start here

| Guide | Read it when you want to |
| --- | --- |
| [Getting started](getting-started.md) | install the library, see a whole service, or know what to check before production |
| [Runtimes](runtimes.md) | use `cats-effect`, `ZIO`, `Kyo`, `rapid` or `ox`, and export the runtime's own metrics |
| [Coming from the Prometheus Java client](coming-from-prometheus-java-client.md) | move an application from the official client, and keep its series |
| [Recipes](../RECIPES.md) | copy a solution: a ZIO service, labels from the configuration, errors as a label |

## Metrics

| Guide | Read it when you want to |
| --- | --- |
| [Defining metrics](defining-metrics.md) | choose a constructor, a name, a unit or buckets |
| [Labels and limits](labels.md) | label a metric, create its series up front, or cap how many it may have |
| [Recording](recording.md) | register a metric, update it, time an effect, or count an operation by outcome |
| [Reading at scrape time](scrape-time.md) | report a value that is read when Prometheus asks |
| [Prometheus](prometheus.md) | serve `/metrics`, export JVM metrics, or know which series the library adds |

## Around the metrics

| Guide | Read it when you want to |
| --- | --- |
| [Dashboards](dashboards.md) | build a Grafana dashboard or a table of metrics from the definitions |
| [Alerts](alerts.md) | write Prometheus alert rules from the definitions |
| [Integrations](integrations.md) | measure http4s, Tapir, sttp or MongoDB |
| [Testing](testing.md) | check metrics and dashboards in a unit test |
| [Errors](errors.md) | handle a failed registration, or know what happens when recording fails |

## Other documents

* [CHANGELOG.md](../CHANGELOG.md): what changed in each release.
* [MIGRATION.md](../MIGRATION.md): what to change when moving from 1.x to 2.x.
* [COMPATIBILITY.md](../COMPATIBILITY.md): the compatibility policy and the versions it is tested against.
* [DESIGN.md](../DESIGN.md): why the API has the shape it has.
* [BENCHMARKS.md](../BENCHMARKS.md): what an update and a scrape cost, next to the Prometheus client, Micrometer and OpenTelemetry.
* [ROADMAP.md](../ROADMAP.md): what is not covered yet.
* [The examples](../it/src/test/scala/metrics4s/it/docs): the code shown in these guides, which CI compiles.
