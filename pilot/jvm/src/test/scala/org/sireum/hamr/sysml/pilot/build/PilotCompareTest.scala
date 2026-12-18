// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.build

import org.sireum._
import org.sireum.hamr.sysml.kerml.Parser
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.pilot.metamodel.Metamodel
import org.sireum.test._

/** Compares the elements built from the standard library with what the pilot's parser makes, as
  * PilotDump (in the archive's layout folder) writes it. Runs only when KERML_PILOT_DUMP names that dump. */
class PilotCompareTest extends TestSuite {

  case class PElem(cls: Predef.String, container: Int, feature: Predef.String, index: Int, offset: Int, length: Int,
                   values: Seq[(Predef.String, Predef.String)], refs: Seq[(Predef.String, Int, Predef.String)])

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
        case "E" => elems :+= PElem(p(1), p(2).toInt, p(3), p(4).toInt, p(5).toInt, p(6).toInt, Seq(), Seq())
        case "V" => val e = elems.last; elems = elems.init :+ e.copy(values = e.values :+ (p(1), unescape(p(2))))
        case "R" => val e = elems.last; elems = elems.init :+ e.copy(refs = e.refs :+ (p(1), p(2).toInt, unescape(p(5))))
      }
    }
    if (cur != null) files += cur -> elems
    files
  }

  val t: ClassTable = Metamodel.table

  /** (class name, feature name) to the feature's default value as EMF has it: the metamodel's default
    * literal, or a primitive type's (false, 0, 0.0) */
  lazy val defaults: Predef.Map[(Predef.String, Predef.String), Predef.String] =
    (for (c <- 0 until t.classes.size.toInt; f <- t.classFeatures(c).elements.map(_.toInt).toList;
          d <- (t.features(f).default match {
            case Some(v) => scala.Some(v.value)
            case _ => t.features(f).kind match {
              case FeatureKind.Bool => scala.Some("false")
              case FeatureKind.Int => scala.Some("0")
              case FeatureKind.Real => scala.Some("0.0")
              case _ => scala.None
            }
          }).toList)
      yield (t.classes(c).name.value, t.features(f).name.value) -> d).toMap

  def show(v: Value, feature: Int): Predef.String = v match {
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
        case r: Ref.Name => (name, n, r.spelling.value)
        case r: Ref.Known => (name, n, s"#${r.target}")
      }
    }
    val c = f.container(i).value
    PElem(t.classes(f.cls(i).value).name.value, c, if (c < 0) "-" else t.features(f.containment(i).value).name.value,
      f.containmentIndex(i).value, f.offset(i).value, f.length(i).value, values, refs)
  }).toVector

  "the standard library's elements match the pilot's" in {
    val dump = System.getenv("KERML_PILOT_DUMP")
    if (dump != null) {
      val pilot = readDump(dump)
      val lib = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up /
        "kerml" / "jvm" / "src" / "test" / "resources") / "sysml.library"
      var problems = Predef.Map[Predef.String, Vector[Predef.String]]()
      def problem(kind: Predef.String, msg: => Predef.String): Unit = {
        val v = problems.getOrElse(kind, Vector())
        problems += kind -> (if (v.size < 6) v :+ msg else v :+ "")
      }
      var valueKinds = Predef.Map[Predef.String, Int]()
      var total = 0
      var matched = 0
      val t0 = System.nanoTime()
      for ((path, expected) <- pilot) {
        val file = Os.path(lib.value.value + "/" + path)
        val reporter = message.Reporter.create
        val tree = Parser.parse(Some(file.toUri), file.read, file.ext == String("sysml"), reporter).get
        val built = Builder.build(file.toUri, tree, file.ext == String("sysml"), reporter)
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
            if (g.offset != e.offset || g.length != e.length) problem("positions (not required yet)", s"$path #$i ${e.cls}: built (${g.offset}, ${g.length}), pilot (${e.offset}, ${e.length})")
            if (gv.sorted == e.values.sorted && g.refs.sorted == e.refs.sorted) matched += 1
          }
        }
      }
      println(f"${pilot.size} files, $total elements; $matched match in structure, values and references; ${(System.nanoTime() - t0) / 1e6}%.0f ms")
      for ((k, n) <- valueKinds.toSeq.sortBy(-_._2).take(25)) println(s"   value only $k: $n")
      for ((k, v) <- problems) {
        println(s"== $k: ${v.size} files or elements")
        for (m <- v.filter(_.nonEmpty)) println(s"   $m")
      }
      assert(problems.keys.forall(_.startsWith("positions")))
    }
  }
}
