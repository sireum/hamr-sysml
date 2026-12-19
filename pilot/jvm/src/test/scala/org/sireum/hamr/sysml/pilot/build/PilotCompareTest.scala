// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.build

import org.sireum._
import org.sireum.hamr.sysml.kerml.Parser
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.pilot.metamodel.Metamodel
import org.sireum.test._

/** Compares the elements built from the standard library, the pilot's examples and HAMR's models with what the
  * pilot makes of them, as PilotDump (in the archive's layout folder) lists them: right after parsing (with
  * Builder.build), and after the post-processors (with Builder.load; PilotDump --post), where references that
  * a post-processor sets to an element of the file are listed as K lines. W lines say where the source writes
  * an attribute (the pilot's node model), which is compared with the positions of HAMR's values. Runs only when
  * KERML_PILOT_DUMPS names a folder with the dumps. */
class PilotCompareTest extends TestSuite {

  case class PElem(cls: Predef.String, container: Int, feature: Predef.String, index: Int, offset: Int, length: Int,
                   values: Seq[(Predef.String, Predef.String)], refs: Seq[(Predef.String, Int, Predef.String)],
                   refPositions: Seq[(Predef.String, Int, Int, Int)], written: Seq[(Predef.String, Int, Int)])

  def unescape(s: Predef.String): Predef.String = {
    val b = new java.lang.StringBuilder
    var i = 0
    while (i < s.length) {
      if (s.charAt(i) == '\\' && i + 1 < s.length) {
        b.append(s.charAt(i + 1) match { case 't' => '\t'; case 'n' => '\n'; case 'r' => '\r'; case c => c })
        i += 2
      } else { b.append(s.charAt(i)); i += 1 }
    }
    b.toString
  }

  def readDump(path: Predef.String): scala.collection.immutable.ListMap[Predef.String, Vector[PElem]] = {
    var files = scala.collection.immutable.ListMap[Predef.String, Vector[PElem]]()
    var cur: Predef.String = null
    var elems = Vector[PElem]()
    for (line <- scala.io.Source.fromFile(path, "UTF-8").getLines()) {
      val p = line.split("\t", -1)
      p(0) match {
        case "F" => if (cur != null) files += cur -> elems; cur = unescape(p(1)); elems = Vector()
        case "E" => elems :+= PElem(p(1), p(2).toInt, p(3), p(4).toInt, p(5).toInt, p(6).toInt, Seq(), Seq(), Seq(), Seq())
        case "V" => val e = elems.last; elems = elems.init :+ e.copy(values = e.values :+ (p(1), unescape(p(2))))
        case "R" => val e = elems.last; elems = elems.init :+ e.copy(refs = e.refs :+ (p(1), p(2).toInt, unescape(p(5))),
          refPositions = e.refPositions :+ (p(1), p(2).toInt, p(3).toInt, p(4).toInt))
        case "K" => val e = elems.last; elems = elems.init :+ e.copy(refs = e.refs :+ (p(1), p(2).toInt, s"#${p(3)}"))
        case "W" => val e = elems.last; elems = elems.init :+ e.copy(written = e.written :+ (writtenAs(e.cls, p(1)), p(2).toInt, p(3).toInt))
      }
    }
    if (cur != null) files += cur -> elems
    files
  }

  val t: ClassTable = Metamodel.table

  /** The feature HAMR stores a value under that the source writes for a feature of the pilot's: the one that
    * redefines it in the class (a requirement's declaredShortName is its reqId), or, for isReference, which the
    * pilot does not store, isComposite (PilotHooks). */
  def writtenAs(cls: Predef.String, feature: Predef.String): Predef.String =
    t.featureId(t.classId(String(cls)).get, String(feature)) match {
      case Some(f) => t.features(f).name.value
      case _ => if (feature == "isReference") "isComposite" else feature
    }

  /** (class name, feature name) to the feature's default value as EMF has it: the implementation's
    * (Initialization), the metamodel's default literal, or a primitive type's (false, 0, 0.0) */
  lazy val defaults: Predef.Map[(Predef.String, Predef.String), Predef.String] =
    (for (c <- 0 until t.classes.size.toInt; f <- t.classFeatures(c).elements.map(_.toInt).toList;
          d <- (Initialization.default(c, f) match {
            case Some(v) => scala.Some(show(v, f))
            case _ => t.features(f).default match {
            case Some(v) => scala.Some(v.value)
            case _ => t.features(f).kind match {
              case FeatureKind.Bool => scala.Some("false")
              case FeatureKind.Int => scala.Some("0")
              case FeatureKind.Real => scala.Some("0.0")
              case _ => scala.None
            }
          }
          }).toList)
      yield (t.classes(c).name.value, t.features(f).name.value) -> d).toMap

  /** A value as the pilot's dump writes it; a value of another kind than its feature's is marked, so that it
    * does not match (text where the pilot has an enumeration literal, say). */
  def show(v: Value, feature: Int): Predef.String = (v, t.features(feature).kind) match {
    case (_: Value.Str, FeatureKind.Str) | (_: Value.Bool, FeatureKind.Bool) | (_: Value.Int, FeatureKind.Int) |
         (_: Value.Real, FeatureKind.Real) | (_: Value.Enum, FeatureKind.Enum) => showValue(v, feature)
    case (_, k) => s"(${v.getClass.getSimpleName} for a $k feature) ${showValue(v, feature)}"
  }

  def showValue(v: Value, feature: Int): Predef.String = v match {
    case v: Value.Str => v.value.value
    case v: Value.Bool => if (v.value) "true" else "false"
    case v: Value.Int => v.value.toString
    case v: Value.Real => v.value.value.toString
    case v: Value.Enum => t.enums(t.features(feature).typ).literals(v.literal).value
  }

  def ours(f: ElementFile): Vector[PElem] = (for (i <- 0 until f.size.toInt) yield {
    val values = for (k <- f.valueStart(i).value until f.valueStart(i + 1).value) yield {
      val feat = f.valueFeature(k).value
      (t.features(feat).name.value, show(f.values(k), feat))
    }
    var counts = Predef.Map[Predef.String, Int]()
    val refs = for (k <- f.refStart(i).value until f.refStart(i + 1).value) yield {
      val name = t.features(f.refFeature(k).value).name.value
      val n = counts.getOrElse(name, 0)
      counts += name -> (n + 1)
      f.refs(k) match {
        case r: Ref.Name => ((name, n, r.spelling.value), scala.Some((name, n, f.refOffset(k).value, f.refLength(k).value)))
        case r: Ref.Known => ((name, n, s"#${r.target}"), scala.None)
      }
    }
    // where the source writes values: those with a position
    val written = for (k <- f.valueStart(i).value until f.valueStart(i + 1).value if f.valueOffset(k).value >= 0)
      yield (t.features(f.valueFeature(k).value).name.value, f.valueOffset(k).value, f.valueLength(k).value)
    val c = f.container(i).value
    PElem(t.classes(f.cls(i).value).name.value, c, if (c < 0) "-" else t.features(f.containment(i).value).name.value,
      f.containmentIndex(i).value, f.offset(i).value, f.length(i).value, values, refs.map(_._1), refs.flatMap(_._2),
      written)
  }).toVector

  lazy val pilotDir: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources")

  type Files = scala.collection.immutable.Set[Predef.String]

  def Set(fs: Predef.String*): Files = scala.collection.immutable.Set(fs: _*)

  /** Compares the files of a folder with the dump of what the pilot makes of them (after the post-processors if
    * post). The dump has to cover the folder's files, but for those in notInDump (which the pilot rejects, so
    * PilotDump skips); HAMR's parser has to read them all, but for those in unparsed (meant not to parse). */
  def compare(dump: Os.Path, dir: Os.Path, notInDump: Files, unparsed: Files, post: B): Unit = {
    assert(dump.exists, s"$dump does not exist")
    val pilot = readDump(dump.value.value)
    assert(pilot.nonEmpty, s"$dump lists no files")
    val files = Os.Path.walk(dir, F, F, p => p.ext == String("sysml") || p.ext == String("kerml")).elements
      .map(_.value.value.substring(dir.value.value.length + 1)).filter(!_.contains(".git/")).toSet
    var problems = Predef.Map[Predef.String, Vector[Predef.String]]()
    def problem(kind: Predef.String, msg: => Predef.String): Unit = {
      val v = problems.getOrElse(kind, Vector())
      problems += kind -> (if (v.size < 6) v :+ msg else v :+ "")
    }
    for (f <- (files -- pilot.keySet -- notInDump).toSeq.sorted) problem("not in the pilot's dump", f)
    for (f <- (notInDump -- files).toSeq.sorted) problem("listed as not in the dump, but not in the folder", f)
    for (f <- (notInDump & pilot.keySet).toSeq.sorted) problem("listed as not in the dump, but in it", f)
    for (f <- (unparsed -- pilot.keySet).toSeq.sorted) problem("listed as not parsed, but not in the dump", f)
    var valueKinds = Predef.Map[Predef.String, Int]()
    var total = 0
    var matched = 0
    val t0 = System.nanoTime()
    for ((path, expected) <- pilot) {
      val file = Os.path(dir.value.value + "/" + path)
      val reporter = message.Reporter.create
      val content = file.read
      val treeOpt = Parser.parse(Some(file.toUri), content, file.ext == String("sysml"), reporter)
      if (treeOpt.isEmpty || reporter.hasError) {
        // HAMR's grammar reads GUMBO, which the pilot reads as a comment: HAMR can reject what the pilot does not
        val kind = if (unparsed.contains(path)) "not parsed by HAMR's parser, as listed (allowed)" else "not parsed by HAMR's parser"
        problem(kind, s"$path: ${reporter.messages.elements.headOption.map(_.text.value).getOrElse("")}")
      } else {
      if (unparsed.contains(path)) problem("listed as not parsed, but parsed", path)
      val tree = treeOpt.get
      val built =
        if (post) Builder.load(file.toUri, content, tree, file.ext == String("sysml"), reporter)
        else Builder.build(file.toUri, content, tree, file.ext == String("sysml"), reporter)
      for (m <- reporter.messages.elements.take(3)) problem("builder error", s"$path: ${m.text}")
      val got = ours(built)
      total += expected.size
      if (got.size != expected.size) problem("element count", s"$path: ${got.size} built, ${expected.size} in the pilot")
      var ok = true
      for (i <- 0 until scala.math.min(got.size, expected.size) if ok) {
        val (g, e) = (got(i), expected(i))
        if (g.cls != e.cls || g.container != e.container || g.feature != e.feature || g.index != e.index) {
          problem("structure", s"$path #$i: built ${g.cls} in ${g.container}.${g.feature}[${g.index}], pilot ${e.cls} in ${e.container}.${e.feature}[${e.index}]")
          ok = false
        } else {
          // the pilot lists the values EMF considers set: a value equal to the feature's default is not
          val gv = g.values.filter { case (f, v) => !defaults.get(e.cls -> f).contains(v) }
          if (gv.sorted != e.values.sorted) {
            problem("values", s"$path #$i ${e.cls}: built ${g.values}, pilot ${e.values}")
            val kinds = (gv.diff(e.values).map(x => s"built ${e.cls}.${x._1}") ++ e.values.diff(gv).map(x => s"pilot ${e.cls}.${x._1}")).distinct
            for (k <- kinds) valueKinds += k -> (valueKinds.getOrElse(k, 0) + 1)
          }
          if (g.refs.sorted != e.refs.sorted) problem("references", s"$path #$i ${e.cls}: built ${g.refs}, pilot ${e.refs}")
          if (g.offset != e.offset || g.length != e.length) problem("positions", s"$path #$i ${e.cls}: built (${g.offset}, ${g.length}), pilot (${e.offset}, ${e.length})")
          if (g.refPositions.sorted != e.refPositions.sorted) problem("reference positions", s"$path #$i ${e.cls}: built ${g.refPositions}, pilot ${e.refPositions}")
          if (g.written.sorted != e.written.sorted) problem("where values are written", s"$path #$i ${e.cls}: built ${g.written}, pilot ${e.written}")
          if (gv.sorted == e.values.sorted && g.refs.sorted == e.refs.sorted && g.offset == e.offset && g.length == e.length &&
            g.refPositions.sorted == e.refPositions.sorted && g.written.sorted == e.written.sorted) matched += 1
        }
      }
      }
    }
    println(f"${dir.name}${if (post) " (post-processed)" else ""}: ${pilot.size} files, $total elements; $matched match in structure, values (and where they are written), references and positions; ${(System.nanoTime() - t0) / 1e6}%.0f ms")
    for ((k, n) <- valueKinds.toSeq.sortBy(-_._2).take(25)) println(s"   value only $k: $n")
    for ((k, v) <- problems) {
      println(s"== ${dir.name}${if (post) " (post-processed)" else ""}: $k: ${v.size} files or elements")
      for (m <- v.filter(_.nonEmpty)) println(s"   $m")
    }
    assert(total > 0, s"${dir.name}: no elements compared")
    assert(problems.keys.forall(k => k.endsWith("(allowed)")), dir.name)
  }

  // KERML_PILOT_DUMPS names a folder with PilotDump's listings: library.txt (of sysml.library), kerml.txt and
  // sysml.txt (of the pilot's KerML and SysML examples), and, if there, codegen.txt and frontend.txt (of
  // HAMR's test models)

  def dumps: scala.Option[Os.Path] = {
    val r = scala.Option(System.getenv("KERML_PILOT_DUMPS")).map(d => Os.path(d))
    if (r.isEmpty) println("skipped: KERML_PILOT_DUMPS is not set")
    r
  }

  /** The dump, if it is there (it may be left out for a folder that is not always there). */
  def optional(d: Os.Path, name: Predef.String): scala.Option[Os.Path] = {
    val r = if ((d / name).exists) scala.Some(d / name) else scala.None
    if (r.isEmpty) println(s"skipped: no $name in $d")
    r
  }

  lazy val hamrDir: Os.Path = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up.up

  // each comparison right after parsing, and after the post-processors (<name>-post.txt)
  for (post <- Seq(F, T)) {
    val (when, suffix) = if (post) (" after post-processing", "-post") else ("", "")

    s"the standard library's elements match the pilot's$when" in {
      for (d <- dumps) compare(d / s"library$suffix.txt", pilotDir / "sysml.library", Set(), Set(), post)
    }

    s"the KerML examples' elements match the pilot's$when" in {
      for (d <- dumps) compare(d / s"kerml$suffix.txt", pilotDir / "kerml", Set(), Set(), post)
    }

    s"the SysML examples' elements match the pilot's$when" in {
      for (d <- dumps) compare(d / s"sysml$suffix.txt", pilotDir / "sysml", Set(), Set(), post)
    }

    // HAMR's models (codegen.txt, frontend.txt), with GUMBO blocks, which the pilot reads as comments

    s"HAMR's code generator models' elements match the pilot's$when" in {
      for (d <- dumps; dump <- optional(d, s"codegen$suffix.txt"))
        compare(dump, hamrDir / "codegen" / "jvm" / "src" / "test" / "resources" / "models",
          // AGREE's own syntax inside a language comment, which the pilot does not read as SysML
          Set("INSPECTA-models/AGREE-SysMLv2/agree-in-language-comment/Integer_Toy.sysml"), Set(), post)
    }

    s"HAMR's front end models' elements match the pilot's$when" in {
      for (d <- dumps; dump <- optional(d, s"frontend$suffix.txt"))
        compare(dump, hamrDir / "sysml" / "frontend" / "jvm" / "src" / "test" / "resources" / "models", Set(),
          // a lint test that is meant not to parse
          Set("internal/gumbo/lints/keyword-as-parameter/Keyword_As_Parameter.sysml"), post)
    }
  }
}
