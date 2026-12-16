package metrics4s.it.docs.definitions

import cats.effect.IO

import metrics4s.*

import scala.concurrent.duration.given

object CacheMetrics:
  val hits      = Counter("cache_hits", "Lookups answered from the cache")
  val readBytes = Counter.bytes("cache_read_bytes", "Bytes read from the cache")
  val usage     = Gauge.ratio("cache_usage_ratio", "Used part of the cache")
  val loadTime  = Histogram.seconds("cache_load_seconds", "Time to load an entry", Buckets.Fast)
  val batchSize = Histogram.sizes("cache_batch_entries", "Entries loaded in one batch", Buckets.Sizes)

object Definitions:
  def recorded(using Metrics[IO]): IO[Unit] =
    for
      (hits, readBytes, usage, loadTime, batchSize) <-
        Metrics[IO].registerAll((CacheMetrics.hits, CacheMetrics.readBytes, CacheMetrics.usage, CacheMetrics.loadTime, CacheMetrics.batchSize))
      _                                             <- hits.inc()
      _                                             <- readBytes.add(ByteCount(4096))
      _                                             <- usage.set(Ratio(0.4))
      _                                             <- loadTime.observe(3.millis)
      _                                             <- batchSize.observe(120)
    yield ()

  def buckets(configured: List[Double]): List[Either[MetricError, Buckets]] =
    val written  = Buckets(0.1, 0.5, 1)
    val tenths   = Buckets.linear(0.1, 0.1, 10)      // 0.1, 0.2, ... 1.0
    val doubling = Buckets.exponential(0.001, 2, 12) // 0.001, 0.002, ... 2.048
    val computed = Buckets.from(configured)          // Either[MetricError, Buckets]

    List(Right(written), Right(tenths), Right(doubling), computed)

  def changes(released: List[MetricDef], current: List[MetricDef]): List[MetricSchema.Change] =
    MetricSchema.of(released*).diff(MetricSchema.of(current*))
