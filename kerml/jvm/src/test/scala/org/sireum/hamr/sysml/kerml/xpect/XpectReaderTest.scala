package org.sireum.hamr.sysml.kerml.xpect

import org.sireum._
import org.sireum.message.Reporter
import org.sireum.test.TestSuite

/** Reads every Xpect test file of the SysML v2 pilot implementation with [[Xpect.read]].
  *
  * Environment variables:
  *  - XPECT_DUMP=<file>: also write what was read, as JSON, for checking it with the pilot;
  *  - XPECT_ACTUAL=<file>: compare the pilot's results for each statement (written by that check) with the
  *    expectations, using [[Xpect.matches]]. */
class XpectReaderTest extends TestSuite {

  val resourceDir: Os.Path = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up / "resources"

  val pilotDir: Os.Path = XpectTestUtil.fetchPilotTests(resourceDir)

  val testDirs: ISZ[Os.Path] = ISZ(pilotDir / "org.omg.kerml.xpect.tests", pilotDir / "org.omg.sysml.xpect.tests")

  val files: ISZ[Os.Path] = for (d <- testDirs; f <- Os.Path.walk(d / "src", F, F, p => ops.StringOps(p.name).endsWith(".xt"))) yield f

  def rel(f: Os.Path): Predef.String = pilotDir.relativize(f).toString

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
  }

  "every statement with an expectation has items, and every target is in its file" in {
    for ((f, t) <- tests; s <- t.statements.elements) {
      val where = s"${rel(f)}:${s.region.offset} ${s.method}"
      assert(s.target >= 0 && s.target < f.read.size, where)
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
}
