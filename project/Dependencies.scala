import sbt.*

object Dependencies {

  object Versions {
    val scala3     = "3.9.0"
    val scala3Next = "3.10.1"

    val prometheus   = "1.10.0"
    val simpleclient = "0.16.0"

    val catsEffect        = "3.7.2"
    val catsEffectTesting = "1.8.0"

    val bridge4s = "1.0.1"

    val zio = "2.1.28"

    val kyo = "1.0.0-RC7"

    val rapid = "2.10.0"

    val ox = "1.1.3"

    val scalatest = "3.2.20"

    val testcontainers = "2.0.5"
    val ujson          = "4.4.3"
    val fs2            = "3.16.0"

    val http4s  = "0.23.39"
    val tapir   = "1.14.5"
    val sttp    = "4.2.0"
    val mongo   = "5.17.0"
    val mongo4s = "8.0.1"

    val micrometer              = "1.18.1"
    val openTelemetry           = "1.69.1"
    val openTelemetryPrometheus = "1.69.1-alpha"
  }

  object Bridge4s {
    val core  = "now.sendline" %% "bridge4s-core"  % Versions.bridge4s
    val cats  = "now.sendline" %% "bridge4s-cats"  % Versions.bridge4s
    val zio   = "now.sendline" %% "bridge4s-zio"   % Versions.bridge4s
    val kyo   = "now.sendline" %% "bridge4s-kyo"   % Versions.bridge4s
    val rapid = "now.sendline" %% "bridge4s-rapid" % Versions.bridge4s
    val ox    = "now.sendline" %% "bridge4s-ox"    % Versions.bridge4s
  }

  object Http4s {
    val server = "org.http4s" %% "http4s-server" % Versions.http4s
    val client = "org.http4s" %% "http4s-client" % Versions.http4s
    val dsl    = "org.http4s" %% "http4s-dsl"    % Versions.http4s % Test

    val all: Seq[ModuleID] = Seq(server, client, dsl)
  }

  object Tapir {
    val server       = "com.softwaremill.sttp.tapir" %% "tapir-server"        % Versions.tapir
    val http4sServer = "com.softwaremill.sttp.tapir" %% "tapir-http4s-server" % Versions.tapir % Test

    val all: Seq[ModuleID] = Seq(server, http4sServer)
  }

  object Sttp {
    val core = "com.softwaremill.sttp.client4" %% "core" % Versions.sttp

    val all: Seq[ModuleID] = Seq(core)
  }

  object Mongo {
    val driverCore = "org.mongodb" % "mongodb-driver-core" % Versions.mongo

    val all: Seq[ModuleID] = Seq(driverCore)
  }

  object Prometheus {
    val core        = "io.prometheus" % "prometheus-metrics-core"                   % Versions.prometheus
    val textFormats = "io.prometheus" % "prometheus-metrics-exposition-textformats" % Versions.prometheus
    val httpServer  = "io.prometheus" % "prometheus-metrics-exporter-httpserver"    % Versions.prometheus
    val jvm         = "io.prometheus" % "prometheus-metrics-instrumentation-jvm"    % Versions.prometheus

    val all: Seq[ModuleID] = Seq(core, textFormats, httpServer, jvm)
  }

  object Cats {
    val catsEffect        = "org.typelevel" %% "cats-effect"                   % Versions.catsEffect
    val catsEffectTesting = "org.typelevel" %% "cats-effect-testing-scalatest" % Versions.catsEffectTesting % Test

    val all: Seq[ModuleID] = Seq(catsEffect, catsEffectTesting)
  }

  object Zio {
    val zio = "dev.zio" %% "zio" % Versions.zio

    val all: Seq[ModuleID] = Seq(zio)
  }

  object Kyo {
    val kyoCore = ("io.getkyo" %% "kyo-core" % Versions.kyo).excludeAll(ExclusionRule("org.openjdk.jmh"))

    val all: Seq[ModuleID] = Seq(kyoCore)
  }

  object Rapid {
    val rapidCore = "com.outr" %% "rapid-core" % Versions.rapid

    val all: Seq[ModuleID] = Seq(rapidCore)
  }

  object Ox {
    val oxCore = "com.softwaremill.ox" %% "core" % Versions.ox

    val all: Seq[ModuleID] = Seq(oxCore)
  }

  object IntegrationTesting {
    val testcontainers      = "org.testcontainers" % "testcontainers"                 % Versions.testcontainers % Test
    val testcontainersMongo = "org.testcontainers" % "testcontainers-mongodb"         % Versions.testcontainers % Test
    val ujson               = "com.lihaoyi"       %% "ujson"                          % Versions.ujson          % Test
    val mongo4s             = "now.sendline"      %% "mongo4s-cats"                   % Versions.mongo4s        % Test
    val mongoDriver         = "org.mongodb"        % "mongodb-driver-reactivestreams" % Versions.mongo          % Test
    val fs2Io               = "co.fs2"            %% "fs2-io"                         % Versions.fs2            % Test

    val otelTesting = "io.opentelemetry"               % "opentelemetry-sdk-testing" % Versions.openTelemetry % Test
    val sttpFs2     = "com.softwaremill.sttp.client4" %% "fs2"                       % Versions.sttp          % Test

    val simpleclient       = "io.prometheus" % "simpleclient_common"                    % Versions.simpleclient % Test
    val simpleclientBridge = "io.prometheus" % "prometheus-metrics-simpleclient-bridge" % Versions.prometheus   % Test

    val all: Seq[ModuleID] =
      Seq(otelTesting, sttpFs2, testcontainers, testcontainersMongo, ujson, mongo4s, mongoDriver, fs2Io, simpleclient, simpleclientBridge)
  }

  object Benchmarks {
    val micrometer    = "io.micrometer"    % "micrometer-registry-prometheus" % Versions.micrometer
    val openTelemetry = "io.opentelemetry" % "opentelemetry-sdk-metrics"      % Versions.openTelemetry

    val openTelemetryPrometheus = ("io.opentelemetry" % "opentelemetry-exporter-prometheus" % Versions.openTelemetryPrometheus)
      .excludeAll(ExclusionRule("io.prometheus", "prometheus-metrics-exposition-formats-no-protobuf"))

    val all: Seq[ModuleID] = Seq(micrometer, openTelemetry, openTelemetryPrometheus)
  }

  object Testing {
    val scalatest = "org.scalatest" %% "scalatest" % Versions.scalatest % Test
    val scalactic = "org.scalactic" %% "scalactic" % Versions.scalatest % Test

    val all: Seq[ModuleID] = Seq(scalatest, scalactic)
  }

}
