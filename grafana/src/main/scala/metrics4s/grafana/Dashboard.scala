package metrics4s.grafana

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, StandardCopyOption, StandardOpenOption}
import java.util.UUID

import scala.util.Try

import metrics4s.MetricDef

final class ServiceFilter private (val regex: String)

object ServiceFilter:
  def regex(pattern: String): ServiceFilter = ServiceFilter(pattern)

final class Dashboard private (
    val uid: String,
    val title: String,
    val group: String,
    val services: ServiceFilter,
    val description: String,
    val sections: List[Section],
    val scope: DashboardScope,
):
  def withDescription(next: String): Dashboard = new Dashboard(uid, title, group, services, next, sections, scope)

  def withScope(next: DashboardScope): Dashboard = new Dashboard(uid, title, group, services, description, sections, next)

  private lazy val compiled = Render.dashboard(this)

  def json: Either[GrafanaError, Json] = compiled.map(_.json)

  def render: Either[GrafanaError, String] = json.map(_.render + "\n")

  def checkedReads: Either[GrafanaError, Set[String]] = compiled.map(_.reads)
  def reads: Set[String]                              = checkedReads.fold(error => throw error.toThrowable, identity)

  def checkedMissingSeries(definitions: Iterable[MetricDef]): Either[GrafanaError, Set[String]] =
    compiled.map(_.own -- definitions.flatMap(seriesOf))

  def missingSeries(definitions: Iterable[MetricDef]): Set[String] =
    checkedMissingSeries(definitions).fold(error => throw error.toThrowable, identity)

  def writeTo(directory: Path): Either[Throwable, Path] =
    for
      content <- render.left.map(_.toThrowable)
      file    <- Try {
                   val root        = Files.createDirectories(directory).toRealPath()
                   val destination = root.resolve(s"$uid.json")
                   val temp        = root.resolve(s".dashboard-${UUID.randomUUID()}.tmp")
                   try
                     Files.writeString(temp, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW): Unit
                     Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING)
                   finally Files.deleteIfExists(temp): Unit
                 }.toEither
    yield file

object Dashboard:
  def apply(uid: String, title: String, group: String, services: ServiceFilter)(sections: Section*): Dashboard =
    new Dashboard(uid, title, group, services, s"$uid: its own metrics, the runtime and the JVM.", sections.toList, DashboardScope.Kubernetes)
