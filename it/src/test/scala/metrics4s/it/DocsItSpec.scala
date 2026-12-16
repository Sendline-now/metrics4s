package metrics4s.it

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.jdk.CollectionConverters.given

final class DocsItSpec extends AnyWordSpec, Matchers:
  private val Artifact = """"now\.sendline" %% "(metrics4s-[a-z0-9]+)" % "([^"]+)"""".r

  private val Link = """\]\(([^)\s]+)\)""".r

  private val examples: List[String] =
    val stream = Files.walk(Paths.get(sys.props("metrics4s.examples")))
    try stream.iterator.asScala.filter(_.toString.endsWith(".scala")).map(file => squeezed(Files.readString(file))).toList
    finally stream.close()

  private def squeezed(text: String): String = text.filterNot(_.isWhitespace)

  private def document(name: String): String = Files.readString(Paths.get(sys.props("metrics4s.root"), name), StandardCharsets.UTF_8)

  private def blocksOf(text: String): List[List[String]] =
    text.linesIterator
      .foldLeft((List.empty[List[String]], Option.empty[List[String]])) {
        case ((done, None), line) if line.trim == "```scala"   => (done, Some(Nil))
        case ((done, Some(block)), line) if line.trim == "```" => (done :+ block, None)
        case ((done, Some(block)), line)                       => (done, Some(block :+ line))
        case (acc, _)                                          => acc
      }
      ._1

  private val guides: List[String] =
    val stream = Files.list(Paths.get(sys.props("metrics4s.root"), "docs"))
    try stream.iterator.asScala.map(file => s"docs/${file.getFileName}").filter(_.endsWith(".md")).toList.sorted
    finally stream.close()

  private val pages: List[String] = "README.md" :: "RECIPES.md" :: guides

  private def proseOf(text: String): List[String] =
    text.linesIterator
      .foldLeft((Vector.empty[String], false)) { case ((prose, fenced), line) =>
        if line.trim.startsWith("```") then (prose, !fenced)
        else if fenced then (prose, fenced)
        else (prose :+ line, fenced)
      }
      ._1
      .toList

  private def anchorsOf(text: String): Set[String] =
    proseOf(text)
      .filter(_.matches("#+ .*"))
      .map(_.dropWhile(_ == '#').trim.toLowerCase.filter(char => char.isLetterOrDigit || " -_".contains(char)).replace(' ', '-'))
      .toSet

  private def broken(name: String): List[String] =
    val page = Paths.get(name)

    Link
      .findAllMatchIn(proseOf(document(name)).mkString("\n").replaceAll("`[^`\n]*`", "code"))
      .map(_.group(1))
      .filterNot(_.contains("://"))
      .filterNot { link =>
        val (path, anchor) = link.span(_ != '#')
        val target         = if path.isEmpty then page else page.resolveSibling(path).normalize
        val file           = Paths.get(sys.props("metrics4s.root")).resolve(target)

        Files.exists(file) && (anchor.isEmpty || anchorsOf(Files.readString(file)).contains(anchor.drop(1)))
      }
      .map(link => s"$name: $link")
      .toList

  private def uncompiled(name: String): List[String] =
    blocksOf(document(name))
      .filterNot(_.exists(_.contains("libraryDependencies")))
      .filterNot(block => examples.exists(_.contains(squeezed(block.mkString("\n")))))
      .map(_.find(_.trim.nonEmpty).getOrElse(""))

  "the README, the guides and the recipes" should {
    "show only Scala that compiles, every block copied from an example under it/src/test/scala/metrics4s/it/docs" in {
      (guides.size, pages.map(page => blocksOf(document(page)).size).sum > 40, pages.flatMap(uncompiled)) shouldBe (13, true, Nil)
    }

    "ask for the artifacts of the version the build publishes" in {
      val asked = pages.flatMap(page => Artifact.findAllMatchIn(document(page)).map(found => found.group(1) -> found.group(2)))

      (asked.nonEmpty, asked.filterNot(_._2 == sys.props("metrics4s.version"))) shouldBe (true, Nil)
    }

    "link only to files and headings that exist" in {
      (pages ++ List("DESIGN.md", "CONTRIBUTING.md", "MIGRATION.md", "COMPATIBILITY.md", "CHANGELOG.md", "ROADMAP.md", "BENCHMARKS.md", "SECURITY.md"))
        .flatMap(broken) shouldBe Nil
    }
  }

  "the index of the guides" should {
    "list every guide, and so should the README" in {
      val named = guides.map(_.stripPrefix("docs/")).filterNot(_ == "README.md")

      (named.filterNot(name => document("docs/README.md").contains(s"($name)")), named.filterNot(name => document("README.md").contains(s"(docs/$name)"))) shouldBe (
        Nil,
        Nil
      )
    }
  }
