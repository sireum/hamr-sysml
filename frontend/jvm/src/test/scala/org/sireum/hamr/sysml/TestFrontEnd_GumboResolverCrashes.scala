package org.sireum.hamr.sysml

import org.sireum._
import org.sireum.hamr.codegen.common.symbols.GclAnnexClauseInfo
import org.sireum.message.Reporter

// GUMBO shapes that once crashed the resolver: each now resolves, or is rejected with a positioned
// error.
class TestFrontEnd_GumboResolverCrashes extends TestFrontEnd {

  /** the reporter, and each compute assume's resolved expression by its id */
  def resolveH(name: String): (Reporter, Map[String, String]) = {
    val root = w_internal_models / "gumbo" / "resolver-crashes" / name
    assert(root.exists, root.value)
    val inputs = libDefs ++ (for (f <- getSysmlFiles(root, F)) yield toInput(f))
    val reporter = Reporter.create
    val (_, modelElements, _) = FrontEnd.typeCheck(par = par, inputs = inputs, store = Map.empty, reporter = reporter)
    var assumes = Map.empty[String, String]
    for (m <- modelElements; infos <- m.symbolTable.annexClauseInfos.values; info <- infos) {
      info match {
        case g: GclAnnexClauseInfo =>
          for (c <- g.annex.compute.toIS; a <- c.assumes) {
            assumes = assumes + a.id ~> a.exp.prettyST.render
          }
        case _ =>
      }
    }
    return (reporter, assumes)
  }

  def resolve(name: String): Reporter = {
    return resolveH(name)._1
  }

  def errors(r: Reporter): ISZ[String] = for (m <- r.messages if m.isError) yield m.text

  "size of an array and of a String" in {
    val (r, assumes) = resolveH("size")
    assert(!r.hasError, errors(r).string)
    println(assumes)
    assert(assumes.get("arrSize").map(e => ops.StringOps(e).contains("api.arr.size")).getOrElse(F), assumes.string)
    assert(assumes.get("strSize").map(e => ops.StringOps(e).contains("api.nm.size")).getOrElse(F), assumes.string)
  }

  "MaySend is rejected with a positioned error" in {
    val r = resolve("may-send")
    assert(r.hasError, "MaySend must be rejected")
    val es = for (m <- r.messages if m.isError) yield m
    assert(ops.ISZOps(es).forall(m => m.posOpt.nonEmpty), es.string)
    assert(ops.ISZOps(es).exists(m => ops.StringOps(m.text).contains("MaySend")), es.string)
  }

  "a port named like an indexed record field" in {
    val (r, assumes) = resolveH("port-field-name")
    assert(!r.hasError, errors(r).string)
    println(assumes)
    // the field vals of the port r on the left, the port vals on the right
    assert(assumes.get("fieldNotPort").map(e => ops.StringOps(e).startsWith("api.r.vals(")).getOrElse(F), assumes.string)
    assert(assumes.get("fieldNotPort").map(e => ops.StringOps(e).contains("== api.vals(")).getOrElse(F), assumes.string)
  }
}
