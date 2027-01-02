package org.sireum.hamr.sysml

import org.sireum._
import org.sireum.message.Reporter

// Negative tests for the GUMBO lints that GclResolver enforces for the SysMLv2
// pipeline (which bypasses the OSATE/Xtext GumboValidator). Each model triggers
// exactly one placement lint; the test asserts the corresponding error is
// reported during front-end type checking.
class TestFrontEnd_GumboLints extends TestFrontEnd {

  def resolve(name: String): Reporter = {
    val root = w_internal_models / "gumbo" / "lints" / name
    assert(root.exists, root.value)
    val sysMlFiles = getSysmlFiles(root, F)
    val inputs = libDefs ++ (for (f <- sysMlFiles) yield toInput(f))
    val reporter = Reporter.create
    FrontEnd.typeCheck(par = par, inputs = inputs, store = Map.empty, reporter = reporter)
    return reporter
  }

  def expectError(name: String, expected: String): Unit = {
    val reporter = resolve(name)
    assert(reporter.hasError, s"$name: expected a resolution error but none was reported")
    val msgs: ISZ[String] = for (m <- reporter.messages) yield m.text
    val found = ops.ISZOps(msgs).exists((t: String) => ops.StringOps(t).contains(expected))
    assert(found,
      st"""$name: expected an error message containing:
          |  $expected
          |but got:
          |  ${(msgs, "\n  ")}""".render)
  }

  def expectNoError(name: String): Unit = {
    val reporter = resolve(name)
    assert(!reporter.hasError,
      st"""$name: expected resolution to succeed but got errors:
          |  ${(for (m <- reporter.messages if m.isError) yield m.text, "\n  ")}""".render)
  }

  "thread-invariants" in {
    expectError("thread-invariants", "Invariants cannot be attached to thread components")
  }

  "array-invariant" in {
    // the front end keeps an Array part def's GUMBO block (it used to drop it without a message): the error is the
    // only one, at the part def
    val reporter = resolve("array-invariant")
    val errs = reporter.errors
    assert(errs.size == 1,
      st"""array-invariant: expected exactly one error but got:
          |  ${(for (m <- errs) yield m.text, "\n  ")}""".render)
    assert(ops.StringOps(errs(0).text).contains(
      "A data invariant on the array type Array_Invariant::Temps is not supported; put it on a record that holds the array"),
      errs(0).text.value)
    assert(errs(0).posOpt.nonEmpty && errs(0).posOpt.get.beginLine == Z(9), errs(0).posOpt)
  }

  "system-state" in {
    expectError("system-state", "State variables cannot be attached to system implementations")
  }

  "system-compute" in {
    expectError("system-compute", "Compute clauses cannot be attached to system implementations")
  }

  "composition-duplicate-alias" in {
    expectError("composition-duplicate-alias", "Duplicate alias name 'dup'")
  }

  "composition-duplicate-component-alias" in {
    expectError("composition-duplicate-component-alias", "Duplicate alias name 'a'")
  }

  "composition-bad-point" in {
    expectError("composition-bad-point", "'nonexistent_label' does not name a schema label")
  }

  "composition-cross-inconsistent" in {
    // the whole message, so the paths must render as the composition writes them (relative to the system)
    expectError("composition-cross-inconsistent",
      "Alias 'oi' in composition 'B' refers to p2.t, but composition 'A' binds it to p1.t; an alias reused across compositions must refer to the same element (bind a different element under a different name)")
  }

  "composition-unresolved-component-alias" in {
    expectError("composition-unresolved-component-alias",
      "Component alias 'oi' does not resolve to a valid component at path p1.nothere")
  }

  "composition-unresolved-port-alias" in {
    // the component alias `a` is resolved to p1.t
    expectError("composition-unresolved-port-alias", "Could not resolve port alias 'v' to a port at path p1.t.nothere")
  }

  "composition-missing-state-var" in {
    expectError("composition-missing-state-var", "Could not find state variable 'nothere' on component at path p1.t")
  }

  "composition-unresolved-state-var-alias" in {
    expectError("composition-unresolved-state-var-alias",
      "Could not resolve state var alias 'c' to a component at path nothere.t")
  }

  "composition-cross-consistent" in {
    expectNoError("composition-cross-consistent")
  }

  "keyword-as-parameter" in {
    expectError("keyword-as-parameter", "'out' is a reserved word, so it cannot be used as a name here; rename it")
  }

  "modifies-parenthesized" in {
    expectError("modifies-parenthesized", "modifies takes its state variables without parentheses: write 'modifies count, total;'")
  }

  "in-of-state-var-in-assume" in {
    expectError("in-of-state-var-in-assume", "In(count) is not needed here")
  }

  "composition-place-bound-twice" in {
    expectError("composition-place-bound-twice", "Property 'twice' binds place 'after_a' more than once")
  }

  "composition-send-alias" in {
    expectNoError("composition-send-alias")
  }

  "composition-send-incoming-alias" in {
    expectError("composition-send-incoming-alias", "Port alias 'a_in' is backed by an incoming port")
  }

  "composition-send-other-system-alias" in {
    // the subsystem's e_in is outgoing, and its MustSend(e_in) is right: each system's aliases are its own
    expectError("composition-send-other-system-alias", "Invalid MustSend expression. Port alias 'e_in' is backed by an incoming port")
  }

  "composition-mustsend-event-value" in {
    // rejected by type checking (the event port's art.Empty payload does not unify with
    // the S32 value) before GclResolver's own "carries no value" check; the resolver's
    // follow-up names MustSend, not its uif__ function, and says what to write
    expectError("composition-mustsend-event-value",
      "Could not resolve expression's type: MustSend(a_tick, s32\"4\"). MustSend(a_tick, v) compares the value sent on a_tick: if a_tick is an event port, which carries no value, write MustSend(a_tick)")
  }
}
