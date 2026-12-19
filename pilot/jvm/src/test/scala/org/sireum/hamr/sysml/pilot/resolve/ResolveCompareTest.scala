// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.pilot.Loader
import org.sireum.hamr.sysml.pilot.metamodel.Metamodel
import org.sireum.test._
import scala.jdk.CollectionConverters._

/** Compares what each reference resolves to with what the pilot resolves it to, as PilotResolve (in the archive's
  * layout folder) lists it: each set of files loaded in the pilot's order (its O lines), its listed files resolved
  * in order, and each reference of their elements compared (by element, feature and index), as are each element's
  * implied general types (its G lines). Runs only when KERML_PILOT_DUMPS names a folder with the <name>-resolved.txt
  * listings. Until phase 2 is done it reports how many match, by kind of reference and by class, and fails if fewer
  * match than the floors given for the set. */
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

  /** One element's implied general types in the pilot: (specialization kind, target), in no order. */
  type Gens = Vector[(Predef.String, Predef.String)]

  case class PSet(label: Predef.String, order: Vector[Predef.String], files: Vector[(Predef.String, Predef.Map[Int, Refs])],
                  gens: Predef.Map[Predef.String, Predef.Map[Int, Gens]])

  def readSets(path: Os.Path): Vector[PSet] = {
    var sets = Vector[PSet]()
    var label: Predef.String = null
    var order = Vector[Predef.String]()
    var files = Vector[(Predef.String, Predef.Map[Int, Refs])]()
    var file: Predef.String = null
    var elems = Predef.Map[Int, Refs]()
    var gens = Predef.Map[Predef.String, Predef.Map[Int, Gens]]()
    var fileGens = Predef.Map[Int, Gens]()
    var elem = -1
    def endFile(): Unit = {
      if (file != null) { files :+= (file, elems); gens += file -> fileGens }
      file = null; elems = Predef.Map(); fileGens = Predef.Map(); elem = -1
    }
    def endSet(): Unit = {
      endFile(); if (label != null) sets :+= PSet(label = label, order = order, files = files, gens = gens); order = Vector(); files = Vector(); gens = Predef.Map()
    }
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
        case "G" if elem >= 0 => fileGens += elem -> (fileGens.getOrElse(elem, Vector()) :+ (p(1), p(2)))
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

  /** Compares, and fails if fewer than floor references, or fewer than genFloor elements' implied general types,
    * match (the counts reached so far, so that a change that makes fewer match fails; raise them as more do). */
  def compare(listing: Os.Path, root: Os.Path, floor: Int, genFloor: Int): Unit = {
    assert(listing.exists, s"$listing does not exist")
    val sets = readSets(listing)
    var total = 0
    var matched = 0
    var kinds = Predef.Map[Predef.String, (Int, Int)]() // kind -> (matched, total)
    var examples = Predef.Map[Predef.String, Vector[Predef.String]]()
    var whys = Predef.Map[(Predef.String, Predef.String), Int]()
    // KERML_RESOLVE_MISMATCHES=<file>: every mismatch is appended to it
    var allMismatches = Vector[Predef.String]()
    var missingFiles = 0
    var cycles = 0 // cyclic resolutions met (the pilot meets none)
    // implied general types: elements compared and matching, entries (the pilot's) and matching, mismatches by class
    var genElems = 0
    var genElemsMatched = 0
    var genEntries = 0
    var genEntriesMatched = 0
    var genByClass = Predef.Map[Predef.String, Int]()
    var genExamples = Predef.Map[Predef.String, Vector[Predef.String]]()
    // the pilot's index provider is one per process: loaded in the first set, it stays for the next ones
    var indexLoaded: B = F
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
      val r = Resolver.create(Model.create(ISZ(ok.map(i => loaded(i).fileOpt.get): _*),
        ISZ(ok.map(i => inputs(i).isSysML): _*)), index, indexLoaded)
      val labels = ok.map(set.order(_))
      val fileOf = labels.zipWithIndex.toMap
      for ((f, _) <- set.files if fileOf.contains(f)) r.resolveFile(fileOf(f))
      indexLoaded = r.indexLoaded
      cycles += r.cycles.toInt
      val md = r.md
      def label(g: Z): Predef.String = {
        if (g < 0) "UNRESOLVED"
        else if (g >= md.loaded) s"(created ${g})"
        else { val k = md.fileOf(g).toInt; s"${labels(k)}#${(g - md.fileStart(k)).toInt}" }
      }
      // the references of a listed file HAMR does not load are all mismatches
      for ((f, elems) <- set.files if !fileOf.contains(f); (_, refs) <- elems; _ <- refs) {
        total += 1
        val (m, n) = kinds.getOrElse("(file not loaded)", (0, 0))
        kinds += "(file not loaded)" -> (m, n + 1)
      }
      // KERML_RESOLVE_DEBUG=<file label>#<element>,...: those elements' references, ours and the pilot's, and our
      // implied general types
      for (d <- scala.Option(System.getenv("KERML_RESOLVE_DEBUG")).toSeq; item <- d.split(",")) {
        val Array(f, i) = item.split("#")
        if (fileOf.contains(f)) {
          val g = md.fileStart(fileOf(f)) + i.toInt
          val c = md.classOf(g)
          println(s"   DEBUG $item ${t.classes(c).name}")
          for (((feature, index), target) <- set.files.toMap.getOrElse(f, Predef.Map[Int, Refs]()).getOrElse(i.toInt, Predef.Map())) {
            val fid = t.featureId(c, String(feature)).get
            val ns = md.refNumbers(g, fid)
            val ours = if (index < ns.size) { val x = r.links(ns(index)); if (x >= 0) label(x) else s"(state $x)" } else "(known)"
            println(s"      $feature[$index]: ours $ours, pilot $target")
          }
          println(s"      implied: ${Implied.state(r, g)}  ${Implied.implicitGeneralTypes(r, g).elements.map(label)}")
        }
      }
      // each element's implied general types, as the pilot's adapters hold them after resolution (read without
      // computing more); created targets are not told apart
      def norm(x: Predef.String): Predef.String = if (x.startsWith("(created") || x.startsWith("N") || x.startsWith("H(")) "(created)" else x
      for ((f, _) <- set.files if fileOf.contains(f)) {
        val k = fileOf(f)
        val pilotGens = set.gens.getOrElse(f, Predef.Map[Int, Gens]())
        for (i <- 0 until (md.fileStart(k + 1) - md.fileStart(k)).toInt) {
          val g = md.fileStart(k) + i
          val theirs = pilotGens.getOrElse(i, Vector()).map { case (kd, x) => (kd, norm(x)) }.sorted
          val ours: Vector[(Predef.String, Predef.String)] = r.implied.get(g) match {
            case Some(st) => (for (j <- 0 until st.kinds.size.toInt; x <- st.generals(j).elements)
              yield (t.classes(st.kinds(j)).name.value, norm(label(x)))).toVector.sorted
            case _ => Vector()
          }
          if (theirs.nonEmpty || ours.nonEmpty) {
            genElems += 1
            genEntries += theirs.size
            genEntriesMatched += theirs.diff(theirs.diff(ours)).size
            if (theirs == ours) genElemsMatched += 1
            else {
              val c = t.classes(md.classOf(g)).name.value
              genByClass += c -> (genByClass.getOrElse(c, 0) + 1)
              val ex = genExamples.getOrElse(c, Vector())
              val line = s"$f #$i: ours ${ours.mkString(" ")}; pilot ${theirs.mkString(" ")}"
              if (ex.size < 2) genExamples += c -> (ex :+ line)
              allMismatches :+= s"${listing.name}\tG $c\t$f #$i\tgenerals\tours ${ours.mkString(" ")}\tpilot ${theirs.mkString(" ")}"
            }
          }
        }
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
              case _ =>
                // a failed link is UNRESOLVED, as the pilot's proxy after resolution; one never tried is not
                if (index >= ns.size) "?"
                else { val s = r.links(ns(index)); if (s >= 0) label(s) else if (s == Resolver.Failed) "UNRESOLVED" else s"(link state $s)" }
            }
          case _ => "(no feature)"
        }
        total += 1
        val (m, n) = kinds.getOrElse(kind, (0, 0))
        if (ours == target) { matched += 1; kinds += kind -> (m + 1, n + 1) }
        else {
          kinds += kind -> (m, n + 1)
          val why = if (ours == "UNRESOLVED") "ours unresolved" else if (target == "UNRESOLVED") "pilot's unresolved" else "other target"
          whys += (kind, why) -> (whys.getOrElse((kind, why), 0) + 1)
          allMismatches :+= s"${listing.name}\t$kind\t$f #$i\t$feature[$index]\tours $ours\tpilot $target"
          val ex = examples.getOrElse(kind, Vector())
          if (ex.size < 3) examples += kind -> (ex :+ s"$f #$i: ours $ours, pilot $target")
        }
      }
    }
    println(f"${listing.name}: ${sets.size} sets, $total references, $matched match (${100.0 * matched / scala.math.max(total, 1)}%.1f%%); $missingFiles files HAMR does not load; $cycles cyclic resolutions; ${(System.nanoTime() - t0) / 1e9}%.1f s")
    for ((k, (m, n)) <- kinds.toSeq.sortBy { case (_, (m, n)) => -(n - m) }.take(25) if n > m) {
      val split = whys.filter(_._1._1 == k).map { case ((_, w), c) => s"$c $w" }.toSeq.sorted.mkString(", ")
      println(f"   $k: $m of $n ($split)")
      for (e <- examples.getOrElse(k, Vector())) println(s"      $e")
    }
    println(f"   implied general types: $genElemsMatched of $genElems elements match ($genEntriesMatched of $genEntries of the pilot's entries)")
    for ((c, n) <- genByClass.toSeq.sortBy(-_._2).take(15)) {
      println(s"      $c: $n elements differ")
      for (e <- genExamples.getOrElse(c, Vector())) println(s"         $e")
    }
    for (out <- scala.Option(System.getenv("KERML_RESOLVE_MISMATCHES")))
      java.nio.file.Files.write(java.nio.file.Paths.get(out), allMismatches.asJava.asInstanceOf[java.util.List[Predef.String]],
        java.nio.charset.StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
    if (matched > floor) println(s"   ($matched match, more than the floor $floor: raise it)")
    assert(matched >= floor, s"${listing.name}: $matched match, fewer than $floor")
    if (genElemsMatched > genFloor) println(s"   ($genElemsMatched elements' implied general types match, more than the floor $genFloor: raise it)")
    assert(genElemsMatched >= genFloor, s"${listing.name}: $genElemsMatched elements' implied general types match, fewer than $genFloor")
  }

  def dumps: scala.Option[Os.Path] = {
    val r = scala.Option(System.getenv("KERML_PILOT_DUMPS")).map(d => Os.path(d))
    if (r.isEmpty) println("skipped: KERML_PILOT_DUMPS is not set")
    r
  }

  "the standard library's references resolve as in the pilot" in {
    for (d <- dumps) compare(listing = d / "library-resolved.txt", root = pilotDir / "sysml.library", floor = 31913, genFloor = 35301)
  }

  "the KerML examples' references resolve as in the pilot" in {
    for (d <- dumps) compare(listing = d / "kerml-resolved.txt", root = pilotDir / "kerml", floor = 3231, genFloor = 2442)
  }

  "the SysML examples' references resolve as in the pilot" in {
    for (d <- dumps) compare(listing = d / "sysml-resolved.txt", root = pilotDir / "sysml", floor = 16837, genFloor = 24026)
  }

  "HAMR's code generator models' references resolve as in the pilot" in {
    for (d <- dumps if (d / "codegen-resolved.txt").exists)
      compare(listing = d / "codegen-resolved.txt",
        root = hamrDir / "codegen" / "jvm" / "src" / "test" / "resources" / "models", floor = 13167, genFloor = 9346)
  }

  "HAMR's front end models' references resolve as in the pilot" in {
    for (d <- dumps if (d / "frontend-resolved.txt").exists)
      compare(listing = d / "frontend-resolved.txt",
        root = hamrDir / "sysml" / "frontend" / "jvm" / "src" / "test" / "resources" / "models", floor = 24334,
        genFloor = 29317)
  }
}
