// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.message.Reporter
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.{Xpect, XpectTestUtil}
import org.sireum.hamr.sysml.pilot.Loader
import org.sireum.hamr.sysml.pilot.metamodel.Metamodel
import org.sireum.test._

/** The pilot's own `scope` and `linkedName` Xpect tests, run on the port. Each test file is set up as the pilot's
  * Xpect runner does (the archive's XpectCheck.java, checked against the pilot): the resources its setup lists, in
  * order (each a KerML or SysML file by its name's extension), and a global scope whose root filter leaves out the
  * root package Base (the Xpect tests' runtime modules). The test file is resolved as Xpect's validating setup
  * does: every reference of the file in content order (EcoreUtil.resolveAll), then the validator's transformation
  * and resolution (resolveFile). A statement's reference is the one at its target (with `at`) or the first after it
  * (Xpect's EStructuralFeatureAndEObjectProvider):
  *  - `scope`: every name the scope lists (Scopes.allElements, names joined by "."), and the listed names that
  *    resolve in it (getSingleElementIn, after the test file's language's qualified name converter), asked of the
  *    same scope after the listing, which can leave a frame shadowing (Scopes.searchesFor);
  *  - `linkedName`: the fully qualified name of the reference's target (a reference with many values fails, as
  *    XpectCheck's cast of its value does).
  * They are compared with the expectations as the pilot's results were (XpectTestUtil.evaluate). The other methods
  * (errors, warnings, exportedObjects) are phase 4's. The tests in queryx/failing are left out, as the pilot leaves
  * them out (XpectReaderTest), as are files with XPECT_IGNORE and statements with `XPECT!`; an `XPECT FIXME`
  * statement must fail. */
class XpectResolveTest extends TestSuite {

  val t: ClassTable = Metamodel.table

  lazy val pilotDir: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources")

  def rel(f: Os.Path): Predef.String = XpectTestUtil.relative(pilotDir, f)

  /** The root names the Xpect tests' global scope providers leave out (KerMLXpectGlobalScopeProvider). */
  val rootExcluded: ISZ[String] = ISZ("Base")

  lazy val tests: Vector[(Os.Path, Xpect.Test)] = {
    val dirs = Seq(pilotDir / "org.omg.kerml.xpect.tests", pilotDir / "org.omg.sysml.xpect.tests")
    val files = for (d <- dirs; f <- Os.Path.walk(d / "src", F, F, p => ops.StringOps(p.name).endsWith(".xt")).elements) yield f
    for (f <- files.toVector if !rel(f).contains("/queryx/failing/")) yield {
      val reporter = Reporter.create
      val test = Xpect.read(String(rel(f)), f.read, reporter)
      assert(!reporter.hasIssue, s"${rel(f)}: reader messages")
      (f, test.get)
    }
  }

  def isRun(s: Xpect.Statement): Boolean = !s.ignore.value && (s.method.value == "scope" || s.method.value == "linkedName")

  def esc(s: Predef.String): Predef.String = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

  def join(vs: Seq[Predef.String]): Predef.String = vs.map(esc).mkString("\u001f")

  def nameString(q: QName): Predef.String = q.segments.elements.map(_.value).mkString(".")

  /** A setup path: relative to the test project if it starts with '/', else to the test file's folder. */
  def setupPath(project: Os.Path, xt: Os.Path, p: Predef.String): Os.Path =
    (if (p.startsWith("/")) project / p.substring(1) else xt.up / p).canon

  /** The outcome of each scope and linkedName statement of a test file, by statement index: None if it passed (or,
    * for FIXME, failed), else why not. */
  def run(xt: Os.Path, test: Xpect.Test): Seq[(Int, scala.Option[Predef.String])] = {
    val stmts = test.statements.elements.zipWithIndex.filter(p => isRun(p._1))
    def all(m: Predef.String): Seq[(Int, scala.Option[Predef.String])] = stmts.map(p => (p._2, scala.Some(m)))
    val project = pilotDir / rel(xt).split('/')(0)
    var inputs = Vector[Loader.Input]()
    var thisIndex = -1
    for (sf <- test.resourceSet.elements) {
      if (sf.isThisFile.value) {
        // the test file itself, as a .kerml or .sysml resource (its offsets are unchanged)
        val path = Os.path(xt.value.value.stripSuffix(".xt"))
        thisIndex = inputs.size
        inputs = inputs :+ Loader.Input(path.toUri, xt.read, path.ext == String("sysml"))
      } else {
        val source = setupPath(project, xt, sf.source.get.value)
        val target = sf.name match {
          case Some(n) => setupPath(project, xt, n.value)
          case _ => source
        }
        inputs = inputs :+ Loader.Input(target.toUri, source.read, target.ext == String("sysml"))
      }
    }
    if (thisIndex < 0) return all("the setup has no ThisFile")
    val loaded = Loader.loadAll(FileCache.empty, ISZ(inputs: _*), Z(4))
    if (loaded(thisIndex).fileOpt.isEmpty) return all("the test file does not load")
    val ok = inputs.indices.filter(i => loaded(i).fileOpt.nonEmpty)
    if (ok.size != inputs.size) return all(s"setup files do not load: ${inputs.indices.filterNot(ok.contains).map(i => inputs(i).uri.value).mkString(", ")}")
    val md = Model.create(ISZ(ok.map(i => loaded(i).fileOpt.get): _*), ISZ(ok.map(i => inputs(i).isSysML): _*))
    val r = Resolver.create(md, None(), F)
    val k = Z(thisIndex)
    // EcoreUtil.resolveAll(thisResource): every reference, in content order
    for (g <- md.fileStart(k).toInt until md.fileStart(k + 1).toInt) {
      val c = md.classOf(g)
      for (f <- t.classFeatures(c).elements) {
        val sf = t.storedFeature(c, f)
        if (sf == f) for (n <- md.refNumbers(g, sf).elements) r.link(n)
      }
    }
    // the validator: transformation, then resolution
    r.resolveFile(k)
    val file = md.files(k)
    val base = md.refStart(k)
    val refs = (0 until file.refs.size.toInt).map(j =>
      (j, conversions.S32.toZ(file.refOffset(j)).toLong, conversions.S32.toZ(file.refLength(j)).toLong)).filter(_._2 >= 0)
    val isSysML = md.isSysML(k)
    for ((s, idx) <- stmts) yield {
      val target = s.target.toLong
      val found =
        if (s.at.nonEmpty) refs.find(x => x._2 <= target && target < x._2 + x._3)
        else refs.filter(x => x._2 + x._3 > target).sortBy(_._2).headOption
      val result: Array[Predef.String] = found match {
        case scala.None => Array("FAIL", s"no reference ${if (s.at.nonEmpty) "at" else "after"} offset $target")
        case scala.Some((j, _, _)) =>
          val n = base + j
          val g = md.refOwnerOf(n)
          val feature = md.refFeatureOf(n)
          if (s.method.value == "scope") {
            Scopes.getScope(r, g, feature) match {
              case Some(chain) =>
                // one scope, listed and then asked for each name, as XpectCheck asks the pilot's
                val searches = Scopes.searchesFor(chain)
                val names = Scopes.allElements(r = r, chain = chain, i = 0, rootExcluded = rootExcluded,
                  searches = searches).elements.map(e => nameString(e._1))
                val in = for (i <- s.items.elements if !i.wildcard.value &&
                  Scopes.getSingleElementIn(r = r, chain = chain, i = 0,
                    name = if (isSysML) Names.toQualifiedNameSysML(i.text) else Names.toQualifiedName(i.text),
                    searches = searches) >= 0) yield i.text.value
                Array("SCOPE", join(names), join(in))
              case _ => Array("SCOPE", "", "")
            }
          } else if (t.features(feature).many.value) {
            // XpectCheck casts eGet's value to an EObject: a list fails
            Array("FAIL", "ClassCastException: a reference with many values")
          } else {
            val target2 = r.refValue(g, feature)
            if (target2 < 0) Array("FAIL", "Reference is a Proxy")
            else Array("NAME", esc(Names.fullyQualifiedName(md, target2) match {
              case Some(q) => nameString(q)
              case _ => "null"
            }))
          }
      }
      val outcome = XpectTestUtil.evaluate(test, s, ISZ(), scala.Some(result))
      (idx, (outcome, s.fixme.value) match {
        case (scala.Some(m), false) => scala.Some(m)
        case (scala.None, true) => scala.Some("XPECT FIXME passed")
        case _ => scala.None
      })
    }
  }

  "a scope listed and then asked keeps what the listing left, as the pilot's KerMLScope does" in {
    // Codex r28's probe: after the listing, the pilot's scope at C's reference no longer finds Outer (a frame is
    // left shadowing); a new scope does
    val text = "package P {\n  class Outer;\n  package Inner {\n    class X;\n    class C :> Outer;\n  }\n}\n"
    val loaded = Loader.loadAll(FileCache.empty, ISZ(Loader.Input(String("file:///shadowing.kerml"), String(text), F)), Z(1))
    val md = Model.create(ISZ(loaded(0).fileOpt.get), ISZ(F))
    val r = Resolver.create(md, None(), F)
    r.resolveFile(0)
    val n = (0 until md.refCount.toInt).map(Z(_)).find(n => md.ref(n) match {
      case x: Ref.Name => x.spelling == String("Outer")
      case _ => false
    }).get
    val chain = Scopes.getScope(r, md.refOwnerOf(n), md.refFeatureOf(n)).get
    val outer = Names.qname(ISZ("Outer"))
    assert(Scopes.getSingleElement(r = r, chain = chain, i = 0, name = outer) >= 0)
    val searches = Scopes.searchesFor(chain)
    Scopes.allElements(r = r, chain = chain, i = 0, rootExcluded = ISZ(), searches = searches)
    assert(Scopes.getSingleElementIn(r = r, chain = chain, i = 0, name = outer, searches = searches) < 0)
  }

  "the pilot's scope and linkedName Xpect tests pass" in {
    var passed = scala.collection.immutable.Map[Predef.String, Int]().withDefaultValue(0)
    var failures = Vector[Predef.String]()
    var files = 0
    for ((xt, test) <- tests if !test.ignore.value && test.statements.elements.exists(isRun)) {
      files += 1
      for ((idx, outcome) <- run(xt, test)) {
        val s = test.statements(idx)
        outcome match {
          case scala.Some(m) => failures = failures :+ s"${rel(xt)}:${s.region.offset} XPECT ${s.method} at ${s.at.map(_.value).getOrElse("-")}: $m"
          case _ => passed = passed.updated(s.method.value, passed(s.method.value) + 1)
        }
      }
    }
    for (m <- failures) println(m)
    println(s"$files files; passed: ${passed.toSeq.sorted.map(p => s"${p._1} ${p._2}").mkString(", ")}; failed: ${failures.size}")
    assert(failures.isEmpty, s"${failures.size} statements failed")
  }
}
