package org.sireum.hamr.sysml.kerml.xpect

import org.sireum._
import org.sireum.message.Reporter
import org.sireum.test.TestSuite

/** Reads every Xpect test file of the SysML v2 pilot implementation with [[Xpect.read]], and checks the
  * reader on small cases.
  *
  * Environment variables:
  *  - XPECT_DUMP=<file>: also write what was read, as JSON, for checking it with the pilot;
  *  - XPECT_ACTUAL=<file>: compare the pilot's results (written by that check) with the expectations. */
class XpectReaderTest extends TestSuite {

  val resourceDir: Os.Path = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up / "resources"

  val pilotDir: Os.Path = XpectTestUtil.fetchPilotTests(resourceDir)

  val testDirs: ISZ[Os.Path] = ISZ(pilotDir / "org.omg.kerml.xpect.tests", pilotDir / "org.omg.sysml.xpect.tests")

  val files: ISZ[Os.Path] = for (d <- testDirs; f <- Os.Path.walk(d / "src", F, F, p => ops.StringOps(p.name).endsWith(".xt"))) yield f

  def rel(f: Os.Path): Predef.String = XpectTestUtil.relative(pilotDir, f)

  lazy val tests: scala.collection.immutable.Vector[(Os.Path, Xpect.Test)] = {
    val r = for (f <- files.elements.toVector) yield {
      val reporter = Reporter.create
      val t = Xpect.read(String(rel(f)), f.read, reporter)
      reporter.printMessages()
      assert(!reporter.hasIssue, s"${rel(f)}: reader messages")
      (f, t.get)
    }
    Os.env("XPECT_DUMP") match {
      case Some(out) => Os.path(out).writeOver(XpectTestUtil.toJson(pilotDir, r))
      case _ =>
    }
    r
  }

  def read(content: Predef.String): (scala.Option[Xpect.Test], Seq[Predef.String]) = {
    val reporter = Reporter.create
    val t = Xpect.read(String("test.kerml.xt"), String(content), reporter)
    (if (t.nonEmpty) scala.Some(t.get) else scala.None, reporter.messages.elements.map(_.text.value))
  }

  val setup: Predef.String =
    """//* XPECT_SETUP org.omg.kerml.xpect.tests.validation.KerMLValidationTest
      |	ResourceSet {
      |		ThisFile {}
      |		File {from ="/library/Base.kerml"}
      |	}
      |END_SETUP */
      |""".stripMargin

  "the pilot's Xpect files are found" in {
    assert(files.size == 432)
  }

  "every file is read, with the statements a text search finds" in {
    // what a plain text search counts, per method: `XPECT <method>`
    def count(method: Predef.String): Int =
      files.elements.map(f => s"XPECT $method\\b".r.findAllMatchIn(f.read.value).size).sum
    val methods = Seq("errors", "noErrors", "scope", "linkedName", "warnings", "exportedObjects")
    val byMethod = tests.flatMap(_._2.statements.elements).groupBy(_.method.value).map(p => (p._1, p._2.size))
    for (m <- methods) {
      assert(byMethod.getOrElse(m, 0) == count(m), s"$m: read ${byMethod.getOrElse(m, 0)}, text search ${count(m)}")
    }
    assert(byMethod.keySet == methods.toSet, s"methods: ${byMethod.keySet}")
    assert(tests.map(_._2.statements.size.toInt).sum == methods.map(count).sum)
    assert(!tests.exists(_._2.ignore))
  }

  "every statement with an expectation has items, and every target and next line is in its file" in {
    for ((f, t) <- tests; s <- t.statements.elements) {
      val where = s"${rel(f)}:${s.region.offset} ${s.method}"
      val size = f.read.value.length
      if (Xpect.hasOffset(s.method)) assert(s.target >= 0 && s.target < size, where)
      if (s.consumes.nonEmpty) assert(s.nextLine.offset >= 0 && s.nextLine.end <= size, where)
      s.shape match {
        case Xpect.Shape.NoExpectation =>
        case _ => assert(s.items.nonEmpty, s"$where: no items")
      }
    }
  }

  "the pilot's results match the expectations" in {
    Os.env("XPECT_ACTUAL") match {
      case Some(actualFile) =>
        // The pilot does not run the tests in queryx/failing: AllSysMLXpectTests leaves their suite out, and
        // they fail. Every other test file is in a suite that AllKerMLXpectTests or AllSysMLXpectTests runs.
        val run = tests.filter(t => !rel(t._1).contains("/queryx/failing/"))
        assert(tests.size - run.size == 3)
        val failures = XpectTestUtil.compare(run, Os.path(actualFile), rel)
        for (m <- failures) println(m)
        assert(failures.isEmpty, s"${failures.size} mismatches")
      case _ => println("XPECT_ACTUAL is not set: skipped")
    }
  }

  "offsets count UTF-16 code units" in {
    val content = setup + "// \uD83D\uDE00\n// XPECT linkedName at B --> A.B\nclass C :> B;\n"
    val (t, msgs) = read(content)
    assert(msgs.isEmpty, msgs)
    assert(t.get.statements(0).target == Z(content.indexOf("B;")))
  }

  "the setup adds ThisFile when it is missing, keeps File names, and rejects other components" in {
    val (t, _) = read(setup.replace("\t\tThisFile {}\n", "").replace("File {from =", "File \"x.kerml\" {from ="))
    def opt(o: Option[String]): scala.Option[Predef.String] = if (o.nonEmpty) scala.Some(o.get.value) else scala.None
    assert(t.get.resourceSet.elements.map(f => (f.isThisFile.value, opt(f.name), opt(f.from))) ==
      Seq((false, scala.Some("x.kerml"), scala.Some("/library/Base.kerml")), (true, scala.None, scala.None)))
    val (t2, msgs) = read(setup.replace("END_SETUP", "IgnoredIssues {}\nEND_SETUP"))
    assert(t2.isEmpty && msgs.exists(_.contains("Unsupported component 'IgnoredIssues'")), msgs)
  }

  "parameters follow ('at' OFFSET)?, and text after the OFFSET is an error" in {
    val (t, msgs) = read(setup + "// XPECT linkedName atB --> A.B\nclass C :> B;\n")
    assert(msgs.isEmpty, msgs)
    assert(t.get.statements(0).at == Some(String("B")))
    val (_, msgs2) = read(setup + "// XPECT linkedName at B junk --> A.B\nclass C :> B;\n")
    assert(msgs2.exists(_.contains("Invalid parameter")), msgs2)
  }

  "XPECT!, FIXME, ^method and XPECT_IGNORE are read" in {
    val (t, msgs) = read(setup + "// XPECT_IGNORE\n// XPECT ! FIXME ^noErrors\nclass C;\n")
    assert(msgs.isEmpty, msgs)
    val s = t.get.statements(0)
    assert(t.get.ignore && s.ignore && s.fixme && s.method.value == "noErrors")
  }

  "a statement with no token after it, an unterminated block note, and unsupported methods are errors" in {
    assert(read(setup + "class C;\n// XPECT noErrors\n")._2.exists(_.contains("No line")))
    assert(read(setup + "// XPECT noErrors\n//* not closed\nclass C;\n")._2.exists(_.contains("No line")))
    assert(read(setup + "// XPECT linkedFragments --> a\nclass C;\n")._2.exists(_.contains("unsupported")))
  }

  "an ignored statement still consumes issues, and a noErrors line sees all issues mapped to it" in {
    val (t, _) = read(setup + "// XPECT ! errors --> \"e\" at \"C\"\n// XPECT warnings --> \"w\" at \"C\"\n// XPECT noErrors\nclass C;\n")
    val test = t.get
    val line = test.statements(0).nextLine
    val err = Xpect.Issue(severity = Xpect.Severity.Error, offset = line.offset + 6, length = 1, text = String("\"e\" at \"C\""))
    val warn = Xpect.Issue(severity = Xpect.Severity.Warning, offset = line.offset + 6, length = 1, text = String("\"w\" at \"C\""))
    assert(test.consumes(err.severity, err.offset, err.length))
    assert(test.issuesOnLine(line, ISZ(err, warn)).size == 2)
    assert(XpectTestUtil.evaluate(test, test.statements(2), ISZ(err, warn), scala.None).nonEmpty)
    assert(XpectTestUtil.evaluate(test, test.statements(1), ISZ(err, warn), scala.None).isEmpty)
  }

  "items: wildcards, negation, escapes and Unicode whitespace" in {
    val items = Xpect.items(String("A,\u2003 B, ..., !C, \\..."), ',').elements
    assert(items.map(i => (i.text.value, i.negated.value, i.wildcard.value)) ==
      Seq(("A", false, false), ("B", false, false), ("...", false, true), ("C", true, false), ("...", false, false)))
    assert(!Xpect.items(String("..., A"), ',')(0).wildcard)
    val first4 = ISZ(items.take(4): _*)
    assert(Xpect.matches(first4, ISZ(String("A"), String("B"), String("D"))))
    assert(!Xpect.matches(first4, ISZ(String("A"), String("B"), String("C"))))
    assert(!Xpect.matches(ISZ(items: _*), ISZ(String("A"), String("B"))))
    assert(!Xpect.matchesText(String(" "), String("")))
  }
}
