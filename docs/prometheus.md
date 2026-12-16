# Prometheus

[← back to the README](../README.md) · [all guides](README.md)

`metrics4s-prometheus` registers the metrics on the official Prometheus Java client 1.x and serves them:

```scala
given Metrics[IO] = PrometheusMetrics[IO](registry)              // or PrometheusMetrics[IO](registry, MetricsConfig.default.withPreCreateLimit(50000))
PrometheusMetrics.jvm[IO](registry)                              // the client's own JVM metrics: jvm_memory_used_bytes, process_cpu_seconds_total, ...
PrometheusExporter.allocated[IO]("127.0.0.1", 9090, registry).toResource      // HTTPServer; port 0 picks a free one, exporter.port says which
```

* [The registry](#the-registry)
* [The exporter](#the-exporter)
* [A route of your own](#a-route-of-your-own)
* [JVM metrics](#jvm-metrics)
* [Series the library adds](#series-the-library-adds)

## The registry

You pass the registry, and the library never picks one for you. Create a `PrometheusRegistry()` for each copy of the
app.

`PrometheusRegistry.defaultRegistry` is the one other Java libraries register on. If you want their metrics on the same
page, pass it explicitly. The whole JVM shares it, so two copies of the app in one test run clash on it.

## The exporter

`PrometheusExporter.allocated` starts the client's HTTP server and stops it when the resource is released.

* With a host it listens on that interface only. Without one it may listen on all of them.
* Port `0` picks a free port, and `exporter.port` says which.
* When it cannot listen, it fails with an `ExporterException`. Its message, its `port` and its `host` say where, and
  its cause is the bind failure.

The page is open to whoever can reach it. Use a private interface and let only the collector in.
[SECURITY.md](../SECURITY.md#operating-the-exporter) has more.

## A route of your own

If the service already has an HTTP server, serve the page from it. With http4s:

```scala
def metricsRoutes(registry: PrometheusRegistry): HttpRoutes[IO] =
  Http4sExporter.routes[IO](PrometheusScrape.text(registry))
```

With Tapir:

```scala
def metricsEndpoint(registry: PrometheusRegistry): ServerEndpoint[Any, IO] =
  TapirExporter.endpoint[IO](PrometheusScrape.text(registry))
```

`Http4sExporter` is in `metrics4s-http4s` and `TapirExporter` in `metrics4s-tapir`. Both answer `GET /metrics` and read
the registry again for every request. Put the route behind your internal access controls.

`PrometheusScrape.text` is the text format in UTF-8, which every Prometheus version reads. Use it to serve the page
from any other server.

## JVM metrics

`PrometheusMetrics.jvm` registers the client's own JVM metrics: `jvm_memory_used_bytes`, `jvm_gc_collection_seconds`,
`process_cpu_seconds_total` and the rest. Existing JVM dashboards read these names, and `Rows.jvm` draws them.

`process_resident_memory_bytes` is read from `/proc`, so it exists only on Linux. On other systems
the JVM row shows no resident memory.

## Series the library adds

| Series | Counts | Appears |
| --- | --- | --- |
| `metrics4s_callback_errors_total{metric}` | scrapes in which a [callback](scrape-time.md#when-a-callback-fails) failed | at zero, when the callback is registered |
| `metrics4s_dropped_updates_total{metric}` | updates dropped at [the series limit](labels.md#the-limit-on-series) | with the first dropped update |

Both mean that some data is missing, so both are worth an alert.
