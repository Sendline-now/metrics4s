# Integrations

[← back to the README](../README.md) · [all guides](README.md)

Each integration registers a few metrics and hooks into the library for you:

```scala
// http4s: the route templates and a classifier into them; anything else is "unmatched"
val middleware = Http4sServerMetrics[IO](List("GET /events/{id}", "POST /events"))(classify)
val client     = Http4sClientMetrics[IO](httpClient, List("get-event"))(operationOf)

// tapir: the templates come from the endpoints
TapirMetrics[IO](endpoints).map(metrics => Http4sServerOptions.customiseInterceptors[IO].metricsInterceptor(metrics.interceptor))

// sttp client 4: a backend of any kind comes back as the same kind
SttpMetrics.register[IO](List("get-user")).map(recorder => SttpMetrics.wrap(backend, recorder)(operationOf))

// MongoDB driver, and mongo4s through MongoClientResource.fromSettings
MongoMetrics(List("users", "events")).register[IO].map(listeners => listeners.applyTo(MongoClientSettings.builder()).build())
```

* [The metrics](#the-metrics)
* [HTTP servers](#http-servers)
* [HTTP clients](#http-clients)
* [MongoDB](#mongodb)
* [On a dashboard](#on-a-dashboard)
* [Releasing](#releasing)

## The metrics

| Module | Metrics |
| --- | --- |
| `metrics4s-http4s` and `metrics4s-tapir`, server | `http_server_requests_total{route, status}`, `http_server_request_seconds{route}`, `http_server_in_flight` |
| `metrics4s-http4s`, client | `http_client_requests_total{operation, status}`, `http_client_request_seconds{operation}`, `http_client_in_flight` |
| `metrics4s-sttp` | `http_client_requests_total{operation, status}`, `http_client_response_handling_seconds{operation}`, `http_client_in_flight` |
| `metrics4s-mongo` | `mongo_command_seconds{command, collection}`, `mongo_command_failures_total{command, collection}`, `mongo_pool_connections{state}`, `mongo_pool_checkout_seconds`, `mongo_pool_checkout_failures_total{reason}` |

Every label comes from a closed set. You list the routes, operations and collections when you create the metrics, and
anything else is counted as `unmatched` or `other`. A raw path or collection name never becomes a label.

Series are created at zero while they fit [the startup limit](labels.md#series-created-up-front), and on first use when
the list is too long. MongoDB command times are always created on first use: commands times collections times buckets
would be thousands of zeros.

## HTTP servers

* **`route` is a template with its method,** such as `GET /events/{id}`. For http4s you write the templates and a
  function from a request to one of them. Tapir takes them from the endpoints.
* **`status` is a class,** `1xx` to `5xx`. An exception in a handler is a `5xx`, and a request that
  no route answers is an `unmatched` `4xx`.
* **The time** ends when the response headers are ready.
* **A request cancelled before it is answered is counted nowhere,** such as one whose caller hung up. It only leaves the
  in-flight gauge.

## HTTP clients

* **`operation` is a name you give to a kind of call,** such as `get-user`. You write the names and a function from a
  request to one of them.
* **`status` is a class, or `failed`** when no response came back.
* **The time depends on the library.** http4s measures to the response headers. sttp measures until the response is
  handled, reading and decoding the body included, so its metric has another name. A stream that escapes the handler
  may outlive the measurement.
* **A cancelled call is counted nowhere,** such as one cut by a timeout of your own.

The http4s and sttp clients share the names of the request counter and the in-flight gauge. To use both in one service,
give each its own registry.

## MongoDB

* `command` is one of the common commands, or `other`. `collection` is from your list, or `other`.
* `mongo_pool_connections` counts connections that are `open` and `checked_out`.
* `listeners.applyTo(builder)` adds both listeners to the driver's settings. `listeners.command` and `listeners.pool`
  are the listeners themselves.

## On a dashboard

The shared rows are `Rows.httpServer` for http4s and Tapir, `Rows.httpClient` for http4s clients, `Rows.sttp` and
`Rows.mongo`.

For panels of your own, the definitions are on the companions, with no list of routes or collections:
`HttpServerMetrics.requests`, `.duration` and `.inFlight`, the same three on `HttpClientMetrics`, and `commands`,
`failures`, `connections`, `checkOut` and `checkOutFailures` on `MongoMetrics`. A dashboard needs the label names, not
their values:

```scala
Stats(
  Stat.rate(HttpServerMetrics.requests),
  Stat.quantile(HttpServerMetrics.duration, 0.95),
  Stat.share(HttpServerMetrics.requests)(_.status === StatusClass.ServerError),
)

dashboard.missingSeries(List(ProcessorMetrics.processed, ProcessorMetrics.processTime) ++ HttpServerMetrics.definitions)
```

`definitions` lists all of them, for `missingSeries` and `MetricsDoc`: `HttpServerMetrics.definitions`,
`HttpClientMetrics.definitions`, `SttpMetrics.definitions` and `MongoMetrics.definitions`. An sttp client's time is
`HttpClientMetrics.handledDuration`.

## Releasing

The calls above register for the life of the registry. `HttpServerMetrics`, `HttpClientMetrics`, `MongoMetrics`,
`SttpMetrics` and `TapirMetrics` also have `allocated`, which unregisters the metrics
[when a scope ends](recording.md#metrics-that-end-with-a-scope).

Serving the `/metrics` page from http4s or Tapir is in [Prometheus](prometheus.md#a-route-of-your-own).
