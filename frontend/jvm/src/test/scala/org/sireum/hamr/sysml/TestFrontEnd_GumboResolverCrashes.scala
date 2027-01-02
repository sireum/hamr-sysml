package org.sireum.hamr.sysml

import org.sireum._
import org.sireum.hamr.codegen.common.symbols.GclAnnexClauseInfo
import org.sireum.message.Reporter

// GUMBO shapes that once crashed the resolver: each now resolves, or is rejected with a positioned
// error.
class TestFrontEnd_GumboResolverCrashes extends TestFrontEnd {

  /** the reporter, each compute assume's resolved expression by its id, and each composition property's resolved
    * binding expressions (joined by " ; ") by the property's id */
  def resolveHP(name: String): (Reporter, Map[String, String], Map[String, String]) = {
    val root = w_internal_models / "gumbo" / "resolver-crashes" / name
    assert(root.exists, root.value)
    val inputs = libDefs ++ (for (f <- getSysmlFiles(root, F)) yield toInput(f))
    val reporter = Reporter.create
    val (_, modelElements, _) = FrontEnd.typeCheck(par = par, inputs = inputs, store = Map.empty, reporter = reporter)
    var assumes = Map.empty[String, String]
    var properties = Map.empty[String, String]
    for (m <- modelElements; infos <- m.symbolTable.annexClauseInfos.values; info <- infos) {
      info match {
        case g: GclAnnexClauseInfo =>
          for (c <- g.annex.compute.toIS; a <- c.assumes) {
            assumes = assumes + a.id ~> a.exp.prettyST.render
          }
          for (c <- g.annex.compositions; p <- c.properties) {
            properties = properties + p.id ~> st"${(for (b <- p.bindings) yield b.exp.prettyST.render, " ; ")}".render
          }
        case _ =>
      }
    }
    return (reporter, assumes, properties)
  }

  /** the reporter, and each compute assume's resolved expression by its id */
  def resolveH(name: String): (Reporter, Map[String, String]) = {
    val (reporter, assumes, _) = resolveHP(name)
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
    assert(ops.ISZOps(es).exists(m => ops.StringOps(m.text).contains("MaySend(p) is not supported")), es.string)
  }

  "MaySend in a datatype invariant is rejected with a positioned error" in {
    val r = resolve("may-send-invariant")
    val es = for (m <- r.messages if m.isError) yield m
    assert(ops.ISZOps(es).forall(m => m.posOpt.nonEmpty), es.string)
    assert(ops.ISZOps(es).exists(m => ops.StringOps(m.text).contains("MaySend(p) is not supported")), es.string)
  }

  "MustSend with an event port as its value is a positioned error, not a crash" in {
    val r = resolve("must-send-event")
    println(s"must-send-event: ${r.messages}")
    assert(r.hasError, "MustSend(o, ev) must be rejected")
    val es = for (m <- r.messages if m.isError) yield m
    assert(ops.ISZOps(es).forall(m => m.posOpt.nonEmpty), es.string)
  }

  "an error inside a Select's receiver is reported once" in {
    val r = resolve("dup-error")
    val es = errors(r)
    println(s"dup-error: $es")
    assert(ops.ISZOps(es).exists(e => ops.StringOps(e).contains("nofield")), es.string)
    for (e <- es) {
      assert(ops.ISZOps(es).filter(x => x == e).size == 1, s"reported more than once: $e")
    }
  }

  "two features after an index" in {
    val (r, assumes) = resolveH("feature-chain")
    assert(!r.hasError, errors(r).string)
    println(assumes)
    assert(assumes.get("twoFeatures").map(e => ops.StringOps(e).startsWith("api.os(") && ops.StringOps(e).contains(").inner.v")).getOrElse(F), assumes.string)
  }

  "a datatype invariant indexing an array field gets the index helpers" in {
    val root = w_internal_models / "gumbo" / "resolver-crashes" / "invariant-index"
    val inputs = libDefs ++ (for (f <- getSysmlFiles(root, F)) yield toInput(f))
    val reporter = Reporter.create
    val (_, modelElements, _) = FrontEnd.typeCheck(par = par, inputs = inputs, store = Map.empty, reporter = reporter)
    assert(!reporter.hasError, errors(reporter).string)
    var invs = ISZ[String]()
    for (m <- modelElements; infos <- m.symbolTable.annexClauseInfos.values; info <- infos) {
      info match {
        case g: GclAnnexClauseInfo => invs = invs ++ (for (i <- g.annex.invariants) yield i.exp.prettyST.render)
        case _ =>
      }
    }
    // (this).a(H(0)) <= (this).a(H(1)): both indices through the array's helper, never a bare Z
    assert(invs.size == 1 && !ops.StringOps(invs(0)).contains("a(0)") && !ops.StringOps(invs(0)).contains("a(1)") &&
      ops.StringOps(invs(0)).startsWith("(this).a(") && ops.StringOps(invs(0)).contains(" <= (this).a("), invs.string)
  }

  "function result types and quantifier scope in the index rewriter" in {
    val (r, assumes) = resolveH("scoping")
    assert(!r.hasError, errors(r).string)
    println(assumes)
    def has(id: String, part: String): Unit =
      assert(assumes.get(id).map(e => ops.StringOps(e).contains(part)).getOrElse(F), s"$id: '$part' not in ${assumes.get(id)}")
    // a scalar function result keeps its type: S8's conversion
    has("scalarResult", "conversions.S8.toS16(")
    // the bound reads the port a; the body's a is the binder
    has("boundsScope", "conversions.S8.toZ(api.a)")
    has("boundsScope", "a => a >= 0")
    // an S8 binder's conversion is S8's, not Z's
    has("typedBinder", "conversions.S8.toS16(j)")
  }

  "invalid indexing is a positioned error, not a crash" in {
    for (m <- ISZ[String]("halt-invariant", "halt-fn-index", "halt-input-port")) {
      val r = resolve(m)
      val es = for (x <- r.messages if x.isError) yield x
      assert(es.nonEmpty, s"$m: no error")
      assert(ops.ISZOps(es).forall(x => x.posOpt.nonEmpty), s"$m: ${es.string}")
    }
  }

  "a port named like an indexed record field" in {
    val (r, assumes) = resolveH("port-field-name")
    assert(!r.hasError, errors(r).string)
    println(assumes)
    // the field vals of the port r on the left, the port vals on the right
    assert(assumes.get("fieldNotPort").map(e => ops.StringOps(e).startsWith("api.r.vals(")).getOrElse(F), assumes.string)
    assert(assumes.get("fieldNotPort").map(e => ops.StringOps(e).contains("== api.vals(")).getOrElse(F), assumes.string)
  }

  "conversions in a model without arrays: a library body (also resolved in System_Instance) and a thread's assumes" in {
    val (r, assumes) = resolveH("conversion-noarray")
    // no "'toS32' is not a member of type 'Z'": the library resolves in every root, the thread's assumes in top_impl
    assert(!r.hasError, errors(r).string)
    assert(assumes.get("widen").map(e => ops.StringOps(e).contains("conversions.S8.toS16(api.v)")).getOrElse(F), assumes.string)
    assert(assumes.get("binder").map(e => ops.StringOps(e).contains("conversions.Z.toS32(j + 1)")).getOrElse(F), assumes.string)
  }

  "conversions in composition properties, without arrays: aliases of ports, of a state variable and of event data ports, two systems" in {
    val (r, _, props) = resolveHP("composition-conversion")
    // no "'toS16' is not a member of type 'S8'": the resolver knows each alias's type
    assert(!r.hasError, errors(r).string)
    def has(id: String, part: String): Unit =
      assert(props.get(id).map(e => ops.StringOps(e).contains(part)).getOrElse(F), s"$id: $part is not in ${props.get(id)}")
    def hasNot(id: String, part: String): Unit =
      assert(props.get(id).map(e => !ops.StringOps(e).contains(part)).getOrElse(F), s"$id: $part is in ${props.get(id)}")
    // each system's `a` has its own type
    has("TopWiden", "conversions.S8.toS16(a)")
    has("SubWiden", "conversions.S16.toS32(a)")
    has("StVar", "conversions.S8.toS32(k)")
    // the event data port alias is unwrapped inside the conversion
    has("EvIn", "conversions.S16.toS32(e_in.get)")
    has("EvOut", "e_out.get == conversions.S8.toS16(a)")
    has("Binder", "conversions.Z.toS8(j + 1)")
    has("SysFn", "conversions.S8.toS32(")
    has("Reuse", "conversions.S8.toS64(a)")
    // a quantified variable spelled like an event data port alias stays the variable
    has("Shadow", "conversions.Z.toS8(e_in + 1)")
    hasNot("Shadow", "e_in.get")
  }

  "composition aliases of two systems are each system's own: a reused component alias name, a port alias name with the other kind of port" in {
    val (r, _, props) = resolveHP("composition-per-system")
    // no "Could not resolve port alias 'a' to a port at path sub.sprodp.sprod.n": Top's `a = prod.n` resolves
    // through Top's own `prod`
    assert(!r.hasError, errors(r).string)
    def has(id: String, part: String): Unit =
      assert(props.get(id).map(e => ops.StringOps(e).contains(part)).getOrElse(F), s"$id: $part is not in ${props.get(id)}")
    def hasNot(id: String, part: String): Unit =
      assert(props.get(id).map(e => !ops.StringOps(e).contains(part)).getOrElse(F), s"$id: $part is in ${props.get(id)}")
    // only a system's own event data port aliases are unwrapped
    has("TopA", "conversions.S8.toS16(a)")
    hasNot("TopA", "a.get")
    has("TopEOut", "e_out.get == conversions.S8.toS16(a)")
    has("SubA", "conversions.S16.toS32(a.get)")
    has("SubEOut", "conversions.S16.toS32(e_out)")
    hasNot("SubEOut", "e_out.get")
  }

  "a composition alias named like a function of its system is a positioned error" in {
    val r = resolve("composition-alias-clash")
    val errs = for (m <- r.messages if m.isError) yield m
    assert(errs.elements.exists(m => ops.StringOps(m.text).contains("Alias 'level' in composition 'nominal' has the name of another declaration of system") &&
      m.posOpt.nonEmpty), errors(r).string)
  }

  "a data type's GUMBO subclause naming its own type, or one that holds it, is a positioned error, not a stack overflow" in {
    // an array's state variable and functions (its own type, and Reading, which holds it), a struct's function
    val r = resolve("self-typed-subclause")
    val errs = for (m <- r.messages if m.isError) yield m
    assert(errs.size == 2, errors(r).string)
    def at(text: String, line: Z): B = errs.elements.exists(m => ops.StringOps(m.text).contains(text) &&
      m.posOpt.nonEmpty && m.posOpt.get.beginLine == line)
    assert(at("A data invariant on the array type Self_Typed_Subclause::Temps is not supported", Z(9)), errors(r).string)
    assert(at("Not expecting a data component to have GUMBO methods", Z(29)), errors(r).string)
  }
}
