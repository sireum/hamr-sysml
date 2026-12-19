// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.pilot.Loader
import org.sireum.hamr.sysml.pilot.metamodel.Metamodel
import org.sireum.test._

/** Compares what each reference resolves to with what the pilot resolves it to, as PilotResolve (in the archive's
  * layout folder) lists it: each set of files loaded in the pilot's order (its O lines), its listed files resolved
  * in order, and each reference of their elements compared (by element, feature and index). Runs only when
  * KERML_PILOT_DUMPS names a folder with the <name>-resolved.txt listings. Until phase 2 is done it reports how many
  * match, by kind of reference, and fails only if none does. */
class ResolveCompareTest extends TestSuite {

  val t: ClassTable = Metamodel.table

  lazy val pilotDir: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources")

  lazy val hamrDir: Os.Path = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up.up

  lazy val aadlDir: Os.Path = hamrDir / "sysml" / "frontend" / "jvm" / "src" / "test" / "resources" / "models" /
    "sysmlv2-models" / "sysml-aadl-libraries"

  lazy val index: Option[LibraryIndex] = LibraryIndex.fromJson((pilotDir / "sysml.library" / ".index.json").read)

  /** One element's references in the pilot: (feature, index) to target. */
  type Refs = Predef.Map[(Predef.String, Int), Predef.String]

  case class PSet(label: Predef.String, order: Vector[Predef.String], files: Vector[(Predef.String, Predef.Map[Int, Refs])])

  def readSets(path: Os.Path): Vector[PSet] = {
    var sets = Vector[PSet]()
    var label: Predef.String = null
    var order = Vector[Predef.String]()
    var files = Vector[(Predef.String, Predef.Map[Int, Refs])]()
    var file: Predef.String = null
    var elems = Predef.Map[Int, Refs]()
    var elem = -1
    def endFile(): Unit = { if (file != null) files :+= (file, elems); file = null; elems = Predef.Map(); elem = -1 }
    def endSet(): Unit = { endFile(); if (label != null) sets :+= PSet(label, order, files); order = Vector(); files = Vector() }
    for (line <- scala.io.Source.fromFile(path.value.value, "UTF-8").getLines()) {
      val p = line.split("\t", -1)
      p(0) match {
        case "S" => endSet(); label = p(1)
        case "O" => order :+= p(1)
        case "F" => endFile(); file = p(1)
        case "D" => endFile()
        case "E" => elem = if (file != null && p(1).forall(_.isDigit)) p(1).toInt else -1
        case "R" if elem >= 0 =>
          elems += elem -> (elems.getOrElse(elem, Predef.Map()) + ((p(1), p(2).toInt) -> p(3)))
        case _ =>
      }
    }
    endSet()
    sets
  }

  val cache: FileCache = FileCache.empty

  def pathOf(root: Os.Path, label: Predef.String): Os.Path =
    if (label.startsWith("stdlib:")) pilotDir / "sysml.library" / label.substring(7)
    else if (label.startsWith("aadl:")) aadlDir / label.substring(5)
    else root / label

  def compare(listing: Os.Path, root: Os.Path): Unit = {
    assert(listing.exists, s"$listing does not exist")
    val sets = readSets(listing)
    var total = 0
    var matched = 0
    var kinds = Predef.Map[Predef.String, (Int, Int)]() // kind -> (matched, total)
    var examples = Predef.Map[Predef.String, Vector[Predef.String]]()
    var missingFiles = 0
    val t0 = System.nanoTime()
    for (set <- sets) {
      // the set's files, in the pilot's order
      val inputs = set.order.map { l =>
        val p = pathOf(root, l)
        Loader.Input(p.toUri, p.read, p.ext == String("sysml")) // the URI decides whether the library index applies
      }
      val loaded = Loader.loadAll(cache, ISZ(inputs: _*), Z(Runtime.getRuntime.availableProcessors))
      val ok = set.order.indices.filter(i => loaded(i).fileOpt.nonEmpty)
      missingFiles += set.order.size - ok.size
      val md = Model.create(ISZ(ok.map(i => loaded(i).fileOpt.get): _*))
      val labels = ok.map(set.order(_))
      val fileOf = labels.zipWithIndex.toMap
      val r = Resolver.create(md, index)
      for ((f, _) <- set.files if fileOf.contains(f)) r.resolveFile(fileOf(f))
      def label(g: Z): Predef.String = {
        if (g < 0) "UNRESOLVED"
        else if (g >= md.loaded) s"(created ${g})"
        else { val k = md.fileOf(g).toInt; s"${labels(k)}#${(g - md.fileStart(k)).toInt}" }
      }
      for ((f, elems) <- set.files if fileOf.contains(f); (i, refs) <- elems; ((feature, index), target) <- refs) {
        val k = fileOf(f)
        val g = md.fileStart(k) + i
        val c = md.classOf(g)
        val kind = s"${t.classes(c).name}.$feature"
        val ours: Predef.String = t.featureId(c, String(feature)) match {
          case Some(fid) =>
            val rs = md.refsOf(g, fid)
            val ns = md.refNumbers(g, fid)
            if (index >= rs.size) "(no reference)"
            else rs(index) match {
              case x: Ref.Known => label(x.target)
              case _ => if (index < ns.size) label(r.links(ns(index)) match { case s if s >= 0 => s; case _ => -1 }) else "?"
            }
          case _ => "(no feature)"
        }
        total += 1
        val (m, n) = kinds.getOrElse(kind, (0, 0))
        if (ours == target) { matched += 1; kinds += kind -> (m + 1, n + 1) }
        else {
          kinds += kind -> (m, n + 1)
          val ex = examples.getOrElse(kind, Vector())
          if (ex.size < 3) examples += kind -> (ex :+ s"$f #$i: ours $ours, pilot $target")
        }
      }
    }
    println(f"${listing.name}: ${sets.size} sets, $total references, $matched match (${100.0 * matched / scala.math.max(total, 1)}%.1f%%); $missingFiles files HAMR does not load; ${(System.nanoTime() - t0) / 1e9}%.1f s")
    for ((k, (m, n)) <- kinds.toSeq.sortBy { case (_, (m, n)) => -(n - m) }.take(25) if n > m) {
      println(f"   $k: $m of $n")
      for (e <- examples.getOrElse(k, Vector())) println(s"      $e")
    }
    assert(matched > 0, listing.name)
  }

  def dumps: scala.Option[Os.Path] = {
    val r = scala.Option(System.getenv("KERML_PILOT_DUMPS")).map(d => Os.path(d))
    if (r.isEmpty) println("skipped: KERML_PILOT_DUMPS is not set")
    r
  }

  "the standard library's references resolve as in the pilot" in {
    for (d <- dumps) compare(d / "library-resolved.txt", pilotDir / "sysml.library")
  }

  "the KerML examples' references resolve as in the pilot" in {
    for (d <- dumps) compare(d / "kerml-resolved.txt", pilotDir / "kerml")
  }

  "the SysML examples' references resolve as in the pilot" in {
    for (d <- dumps) compare(d / "sysml-resolved.txt", pilotDir / "sysml")
  }

  "HAMR's code generator models' references resolve as in the pilot" in {
    for (d <- dumps if (d / "codegen-resolved.txt").exists)
      compare(d / "codegen-resolved.txt", hamrDir / "codegen" / "jvm" / "src" / "test" / "resources" / "models")
  }

  "HAMR's front end models' references resolve as in the pilot" in {
    for (d <- dumps if (d / "frontend-resolved.txt").exists)
      compare(d / "frontend-resolved.txt", hamrDir / "sysml" / "frontend" / "jvm" / "src" / "test" / "resources" / "models")
  }
}
