package org.sireum.hamr.sysml.air

import org.sireum._
import org.sireum.message.{Message, Reporter}
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.{Xpect, XpectTestUtil}
import org.sireum.hamr.sysml.pilot.Loader
import org.sireum.hamr.sysml.pilot.metamodel.Metamodel
import org.sireum.hamr.sysml.pilot.resolve.Resolver
import org.sireum.test._

/** The new front end's entry point and its diagnostics bridge (phase 3, step 3). */
class NewFrontEndTest extends TestSuite {

  val par: Z = Z(Runtime.getRuntime.availableProcessors)

  def run(text: Predef.String, uri: Predef.String = "file:///m.sysml"): (NewFrontEnd.Result, ISZ[Message]) = {
    val reporter = Reporter.create
    val r = NewFrontEnd.run(ISZ(NewFrontEnd.Input(uri = String(uri), content = String(text))), par, reporter)
    (r, reporter.messages)
  }

  def errors(ms: ISZ[Message]): Seq[Message] = ms.elements.filter(_.isError.value)

  "a model without errors and without an AADL system root: Ok, no messages, no models" in {
    val (r, ms) = run("package P {\n  part def A {\n    attribute x : ScalarValues::Integer;\n  }\n  part a : A;\n}\n")
    assert(r.status == NewFrontEnd.Status.Ok && r.models.isEmpty && ms.isEmpty, ms.string)
  }

  "an unresolved name: one error, worded as the pilot's linker, at the name" in {
    val (r, ms) = run("package P {\n  part def A {\n    attribute x : Nope;\n  }\n}\n")
    val es = errors(ms)
    assert(r.status == NewFrontEnd.Status.ModelError && es.size == 1, ms.string)
    val e = es.head
    assert(e.text == String("Couldn't resolve reference to Type 'Nope'.") && e.kind == Diagnostics.linkerKind, e.string)
    val p = e.posOpt.get
    assert(p.beginLine == Z(3) && p.beginColumn == Z(19) && p.endLine == Z(3) && p.endColumn == Z(22) &&
      p.offset == Z(45) && p.length == Z(4) && p.uriOpt == Some(String("file:///m.sysml")), p.string)
  }

  "positions count code points and lines end at line feeds: CRLF, and a character outside the BMP" in {
    // CRLF: the carriage return is the line's last character, so the column is as with LF
    val (_, crlf) = run("package P {\r\n  part def A {\r\n    attribute x : Nope;\r\n  }\r\n}\r\n")
    val pc = errors(crlf).head.posOpt.get
    assert(pc.beginLine == Z(3) && pc.beginColumn == Z(19) && pc.offset == Z(47), pc.string)
    // U+1D49C (two UTF-16 code units) earlier on the line counts as one character, as the parser counts it
    val (_, astral) = run("package P {\n  part def A {\n    doc /* \uD835\uDC9C */ attribute x : Nope;\n  }\n}\n")
    val pa = errors(astral).head.posOpt.get
    assert(pa.beginLine == Z(3) && pa.beginColumn == Z(31) && pa.length == Z(4), pa.string)
  }

  "a syntax error: InputError with the parser's message, nothing resolved" in {
    val (r, ms) = run("package P {\n  part def A {\n    attribute x : ;\n  }\n}\n")
    assert(r.status == NewFrontEnd.Status.InputError && r.models.isEmpty, ms.string)
    assert(errors(ms).nonEmpty && errors(ms).forall(_.kind == String("SysMLv2Parser")), ms.string)
  }

  "D6's fix for a usage named like its type (F5): the pilot's error, then where and how to fix it" in {
    // nested in a definition, the usage's type name is looked up from inside S, where the nearest p is the usage
    val (r, ms) = run("package P {\n  part def p {\n    attribute x : ScalarValues::Integer;\n  }\n  part def S {\n    part p : p;\n    attribute y = p.x;\n  }\n}\n")
    assert(r.status == NewFrontEnd.Status.ModelError, ms.string)
    assert(errors(ms).exists(m => m.text.value.contains("Couldn't resolve reference") && m.text.value.contains("'x'")), ms.string)
    val hints = ms.elements.filter(m => m.isWarning.value && m.text.value.contains("is typed by itself"))
    assert(hints.size == 1 && hints.head.text.value.contains("(for example P::p)") && hints.head.posOpt.get.beginLine == Z(6) &&
      hints.head.posOpt.get.beginColumn == Z(14), ms.string)
    // qualified, the type is the definition: no error, no hint
    val (ok, okMs) = run("package P {\n  part def p {\n    attribute x : ScalarValues::Integer;\n  }\n  part def S {\n    part p : P::p;\n    attribute y = p.x;\n  }\n}\n")
    assert(ok.status == NewFrontEnd.Status.Ok && okMs.isEmpty, okMs.string)
  }

  "D6's fix, continued: a nested definition's qualified name, quoted names, and KerML's explicit typing" in {
    def hint(text: Predef.String, uri: Predef.String = "file:///m.sysml"): Seq[Predef.String] =
      run(text, uri)._2.elements.filter(m => m.isWarning.value && m.text.value.contains("is typed by itself")).map(_.text.value)
    // the example is the one definition of that name, qualified as written from the file's root namespace
    val nested = hint("package P {\n  part def Outer {\n    part def p { attribute x : ScalarValues::Integer; }\n    part def S {\n      part p : p;\n      attribute y = p.x;\n    }\n  }\n}\n")
    assert(nested.size == 1 && nested.head.contains("(for example P::Outer::p)"), nested.toString)
    // names that are not identifiers are quoted, as the pilot writes them
    val quoted = hint("package 'my package' {\n  part def 'my type' { attribute x : ScalarValues::Integer; }\n  part def S {\n    part 'my type' : 'my type';\n  }\n}\n")
    assert(quoted.size == 1 && quoted.head.contains("(for example 'my package'::'my type')"), quoted.toString)
    // two definitions of that name: no example
    val two = hint("package P {\n  part def A { part def p; }\n  part def B { part def p; }\n  part def S {\n    part p : p;\n  }\n}\n")
    assert(two.size == 1 && !two.head.contains("for example"), two.toString)
    // KerML: an explicit typing relationship, owned by a membership, typed by its own feature
    val kerml = hint("package P {\n  feature a;\n  typing a : a;\n}\n", "file:///m.kerml")
    assert(kerml.size == 1, kerml.toString)
  }

  "references to the standard library resolve, in KerML too" in {
    val (r, ms) = run("package P {\n  classifier C specializes Base::Anything;\n}\n", "file:///m.kerml")
    assert(r.status == NewFrontEnd.Status.Ok && ms.isEmpty, ms.string)
  }

  // ---------------------------------------------------------------- the pilot's linker expectations

  lazy val pilotDir: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources")

  def rel(f: Os.Path): Predef.String = XpectTestUtil.relative(pilotDir, f)

  def setupPath(project: Os.Path, xt: Os.Path, p: Predef.String): Os.Path =
    (if (p.startsWith("/")) project / p.substring(1) else xt.up / p).canon

  val unresolved: Predef.String = "Couldn't resolve reference"

  /** The parser's messages (ANTLR's, as the pilot words them). */
  val syntaxErrors: Seq[Predef.String] = Seq("no viable alternative", "mismatched input", "extraneous input", "missing ")

  /** The test file's unresolved references as the bridge reports them, each as Xpect formats an issue
    * (`"message" at "covered text"`) with its range, after the test file is set up and resolved as XpectResolveTest
    * sets it up and resolves it; None if it does not load. */
  def bridgeIssues(xt: Os.Path, test: Xpect.Test): scala.Option[Seq[(Long, Long, Predef.String)]] = {
    val project = pilotDir / rel(xt).split('/')(0)
    var inputs = Vector[Loader.Input]()
    var thisIndex = -1
    for (sf <- test.resourceSet.elements) {
      if (sf.isThisFile.value) {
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
    if (thisIndex < 0) return scala.None
    val loaded = Loader.loadAll(FileCache.empty, ISZ(inputs: _*), Z(4))
    if (loaded.elements.exists(_.fileOpt.isEmpty)) return scala.None
    val md = Model.create(ISZ(loaded.elements.map(_.fileOpt.get): _*), ISZ(inputs.map(_.isSysML): _*))
    val r = Resolver.create(md, None(), F)
    val k = Z(thisIndex)
    val t = Metamodel.table
    for (g <- md.fileStart(k).toInt until md.fileStart(k + 1).toInt) {
      val c = md.classOf(g)
      for (f <- t.classFeatures(c).elements) {
        val sf = t.storedFeature(c, f)
        if (sf == f) for (n <- md.refNumbers(g, sf).elements) r.link(n)
      }
    }
    r.resolveFile(k)
    val reporter = Reporter.create
    Diagnostics.reportUnresolved(r, k, xt.read, reporter)
    val text = xt.read.value
    scala.Some(reporter.messages.elements.map { m =>
      val p = m.posOpt.get
      val (o, l) = (p.offset.toLong, p.length.toLong)
      (o, l, s""""${m.text.value}" at "${text.substring(o.toInt, (o + l).toInt)}"""")
    })
  }

  "the bridge reports each unresolved reference the pilot's Xpect tests expect, and no other anywhere in the files" in {
    val dirs = Seq(pilotDir / "org.omg.kerml.xpect.tests", pilotDir / "org.omg.sysml.xpect.tests")
    val files = for (d <- dirs; f <- Os.Path.walk(d / "src", F, F, p => ops.StringOps(p.name).endsWith(".xt")).elements
                     if !rel(f).contains("/queryx/failing/")) yield f
    var expected = 0
    var matched = 0
    var problems = Vector[Predef.String]()
    var syntaxSkipped = Vector[Predef.String]()
    for (f <- files) {
      val reporter = Reporter.create
      val test = Xpect.read(String(rel(f)), f.read, reporter).get
      // every active errors statement: its line's unresolved references are compared with its linker expectations,
      // which may be none (a line expecting only validation errors)
      val stmts = test.statements.elements.filter(s => !test.ignore.value && !s.ignore.value && !s.fixme.value &&
        s.method.value == "errors")
      val expectsLinker = stmts.exists(_.items.elements.exists(_.text.value.contains(unresolved)))
      // every errors statement's line (active, ignored or FIXME): an issue elsewhere is one the pilot does not report
      val errorLines = test.statements.elements.filter(_.method.value == "errors").map(_.nextLine)
      if (!test.ignore.value) {
        bridgeIssues(f, test) match {
          case scala.Some(issues) =>
            if (!test.ignore.value) {
              for (i <- issues if !errorLines.exists(_.overlaps(Z(i._1), Z(i._2)).value)) problems :+= s"${rel(f)}: unexpected ${i._3} (on no errors line)"
            }
            for (s <- stmts) {
              val want = s.items.elements.filter(i => i.isPure.value && i.text.value.contains(unresolved)).map(_.normalized.value)
              val got = issues.filter(i => s.nextLine.overlaps(Z(i._1), Z(i._2)).value)
                .map(i => Xpect.normalize(String(i._3)).value)
              expected += want.size
              matched += want.count(got.contains)
              for (w <- want if !got.contains(w)) problems :+= s"${rel(f)}: missing $w (got ${got.mkString("; ")})"
              // a wildcard item (...) lets other issues occur on the line
              if (!s.items.elements.exists(_.wildcard.value)) {
                for (g <- got if !want.contains(g)) problems :+= s"${rel(f)}: unexpected $g"
              }
            }
          case _ if !expectsLinker => // a file that does not load and expects no linker error: not this test's
          case _ =>
            // a file with syntax errors: the pilot recovers and links the rest; the new front end stops there
            // (InputError), so its unresolved references are not reported
            if (test.statements.elements.exists(_.items.elements.exists(i => syntaxErrors.exists(i.text.value.contains(_)))))
              syntaxSkipped :+= rel(f)
            else problems :+= s"${rel(f)}: does not load"
        }
      }
    }
    println(s"pilot linker expectations: $expected, matched $matched, problems ${problems.size}; files with syntax errors, not resolved: ${syntaxSkipped.mkString(", ")}")
    problems.take(40).foreach(p => println(s"  $p"))
    assert(expected >= 250 && matched == expected && problems.isEmpty && syntaxSkipped.size <= 2, s"${problems.size} problems")
  }
}
