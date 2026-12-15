package org.sireum.hamr.sysml

import org.sireum._
import org.sireum.hamr.codegen.common.symbols.GclAnnexClauseInfo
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
    assert(assumes.get("bracket") == Some(String("g(1).apply(2) >= s8\"-128\"")), assumes.string)
    assert(assumes.get("mixed") == Some(String("g(1).apply(2) >= s8\"-128\"")), assumes.string)
    println(assumes)

    // the resolved forms: ports through api., indices through the index helpers (whose names are
    // fingerprints, so only their presence is checked), functions called as themselves
    var resolved = Map.empty[String, String]
    for (m <- modelElements; infos <- m.symbolTable.annexClauseInfos.values; info <- infos) {
      info match {
        case g: GclAnnexClauseInfo =>
          for (cmp <- g.annex.compute.toIS) {
            for (a <- cmp.assumes) {
              resolved = resolved + a.id ~> a.exp.prettyST.render
            }
            for (x <- cmp.guarantees) {
              resolved = resolved + x.id ~> x.exp.prettyST.render
            }
          }
        case _ =>
      }
    }
    println(resolved)
    def has(id: String, parts: String*): Unit = {
      val e: String = resolved.get(id).getOrElse("")
      for (p <- parts) {
        assert(ops.StringOps(e).contains(p), s"$id: '$p' not in '$e'")
      }
    }
    has("chained", "api.g(", "))(")
    has("chainedField", "api.c(", ")).cells(")
    has("bracket", "api.g(", "))(")
    has("mixed", "api.g(", "))(")
    has("viaFn", ".getRow(api.g(", ")))(")
    has("viaFnField", ".getCell(api.c(", "))).cells(")
    has("inQuant", "api.g(", "(i))(")
    has("viaFnLast", ".getCellK(api.c(", "), api.a).cells(")
    has("twoQuants", "(i))(", "(0))(")
    has("stateIdx", "api.g(", "In(k)")
    has("eventIdx", "api.e.get(", "In(k)")
    has("sizeElem", "api.g(", ")).size")
    // byParam's parameter g is a Row: its index uses Row's helper (the second helper of chained)
    val chained: String = resolved.get("chained").get
    val rowHelper: String = String(chained.value.substring(chained.value.indexOf("))(") + 3).takeWhile(_ != '('))
    var byParamBody: String = ""
    for (m <- modelElements; infos <- m.symbolTable.annexClauseInfos.values; info <- infos) {
      info match {
        case g: GclAnnexClauseInfo =>
          for (x <- g.annex.methods) {
            x match {
              case bm: ir.GclBodyMethod if bm.method.sig.id.value == String("byParam") =>
                for (b <- bm.method.bodyOpt.toIS; st <- b.stmts) {
                  byParamBody = st.prettyST.render
                }
              case _ =>
            }
          }
        case _ =>
      }
    }
    assert(ops.StringOps(byParamBody).contains(s"g($rowHelper(0))"), s"byParam: '$byParamBody', Row's helper $rowHelper")
    has("sendIdx", "api.o", "api.g(", "))(")
    // every index goes through a helper: no index is left bare
    for (e <- resolved.entries; bare <- ISZ[String]("g(1)", "g(i)", "c(1)", ".apply(0)", ".apply(2)", ".cells(2)")) {
      assert(!ops.StringOps(e._2).contains(bare), s"${e._1}: a bare index $bare in ${e._2}")
    }
  }
}
