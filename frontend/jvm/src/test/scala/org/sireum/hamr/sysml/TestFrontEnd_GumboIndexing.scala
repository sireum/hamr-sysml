package org.sireum.hamr.sysml

import org.sireum._
import org.sireum.hamr.ir
import org.sireum.message.Reporter

// GUMBO indexing chained after an index or a field: x#(i)#(j) and x#(i).f#(j) index what precedes
// them, not the base expression x.
class TestFrontEnd_GumboIndexing extends TestFrontEnd {

  "chained-indexing" in {
    val root = w_internal_models / "gumbo" / "chained-indexing"
    assert(root.exists, root.value)
    val inputs = libDefs ++ (for (f <- getSysmlFiles(root, F)) yield toInput(f))
    val reporter = Reporter.create
    val (_, modelElements, _) = FrontEnd.typeCheck(par = par, inputs = inputs, store = Map.empty, reporter = reporter)
    reporter.printMessages()
    assert(!reporter.hasError, "the chained indexing must type check")

    var assumes = Map.empty[String, String]
    def walk(c: ir.Component): Unit = {
      for (a <- c.annexes) {
        a.clause match {
          case g: ir.GclSubclause =>
            for (cmp <- g.compute.toIS; x <- cmp.assumes) {
              assumes = assumes + x.id ~> x.exp.prettyST.render
            }
          case _ =>
        }
      }
      for (s <- c.subComponents) {
        walk(s)
      }
    }
    for (m <- modelElements; c <- m.model.components) {
      walk(c)
    }
    // the builder's forms (before resolution): the second index applies to the first's element
    assert(assumes.get("chained") == Some(String("g(1).apply(2) >= s8\"-128\"")), assumes.string)
    assert(assumes.get("chainedField") == Some(String("c(1).cells(2) >= s8\"-128\"")), assumes.string)
    println(assumes)
  }
}
