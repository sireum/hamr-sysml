package org.sireum.hamr.sysml

import org.sireum._
import org.sireum.hamr.ir
import org.sireum.hamr.sysml.FrontEnd.Input
import org.sireum.hamr.sysml.stipe.TypeHierarchy
import org.sireum.hamr.sysml.symbol.TypeInfo
import org.sireum.message.Reporter

/** Name resolution as SysML v2 orders it (stipe's symbol.Lookup): a name's first segment is looked up in the
  * namespaces around it, innermost first (own members and aliases, then what imports bring), then at the root; the
  * first namespace where it is found decides; an import's target is looked up from the importing namespace; only
  * public aliases are seen from outside; an alias sees all of its namespace's imports; cycles end. Each model is type
  * checked with the AADL libraries, and the specialization of a part def it declares is checked. */
class TestFrontEnd_NameResolution extends TestFrontEnd {

  /** The type hierarchy for content (with the AADL libraries), or None if it has errors (printed if expectErrors is
    * false) other than that it has no system to instantiate. */
  def check(content: String, expectErrors: B): Option[TypeHierarchy] = {
    val reporter = Reporter.create
    val (thOpt, _, _) = FrontEnd.typeCheck(par = par, inputs = libDefs :+ Input(content = content,
      fileUri = Some("file:///name-resolution.sysml")), store = Map.empty, reporter = reporter)
    val errors = reporter.errors.filter(m => !ops.StringOps(m.text).contains("Could not find any system roots"))
    if (errors.nonEmpty) {
      if (!expectErrors) {
        reporter.printMessages()
      }
      return None()
    }
    assert(thOpt.nonEmpty, "no type hierarchy")
    return thOpt
  }

  /** Whether part def name (a full name, "::"-separated) specializes general (likewise). */
  def specializes(th: TypeHierarchy, name: String, general: String): B = {
    val n = ops.StringOps(name).split((c: C) => c == C(':'))
    val g = ops.StringOps(general).split((c: C) => c == C(':'))
    th.typeMap.get(n) match {
      case Some(p: TypeInfo.PartDefinition) => return ops.ISZOps(p.ancestors).contains(ir.Typed.Name(g))
      case x => halt(s"$name is no part def: $x")
    }
  }

  "the built-in SysML library resolves without errors (FrontEnd.typeCheck returns nothing, silently, if not)" in {
    val (_, rep) = FrontEnd.libraryReporter(par)
    if (rep.hasError) {
      rep.printMessages()
    }
    assert(!rep.hasError)
  }

  "an alias cycle ends, with an error" in {
    val m =
      st"""package Cycle {
          |  alias A for B;
          |  alias B for A;
          |  alias C for C;
          |  part def X :> A;
          |}""".render
    assert(check(m, T).isEmpty)
  }

  "a re-exporting package's import is looked up from that package, not from the root" in {
    val m =
      st"""package A { part def T; }
          |package P {
          |  package A { part def T; }
          |  package B { public import A::*; }
          |  part def U :> B::T;
          |  private import B::*;
          |  part def V :> T;
          |}""".render
    val th = check(m, F).get
    assert(specializes(th, "P::U", "P::A::T"))
    assert(specializes(th, "P::V", "P::A::T"))
  }

  "an owned namespace hides an imported one of the same name, even when it lacks the rest of the name" in {
    val hidden =
      st"""package L { package N { part def T; } }
          |package P {
          |  package N { part def S; }
          |  private import L::*;
          |  part def U :> N::T;
          |}""".render
    assert(check(hidden, T).isEmpty)
    val found =
      st"""package L { package N { part def T; } }
          |package P {
          |  package N { part def T; }
          |  private import L::*;
          |  part def U :> N::T;
          |}""".render
    assert(specializes(check(found, F).get, "P::U", "P::N::T"))
  }

  "an alias sees its namespace's imports wherever they are declared" in {
    val before =
      st"""package L { part def T; }
          |package P {
          |  alias X for T;
          |  private import L::*;
          |  part def U :> X;
          |}""".render
    assert(specializes(check(before, F).get, "P::U", "L::T"))
    val after =
      st"""package L { part def T; }
          |package P {
          |  private import L::*;
          |  alias X for T;
          |  part def U :> X;
          |}""".render
    assert(specializes(check(after, F).get, "P::U", "L::T"))
  }

  "only a public alias is seen through an import" in {
    val shown =
      st"""package L { part def T; }
          |package A { private alias Hidden for L::T; alias Shown for L::T; }
          |package P {
          |  private import A::*;
          |  part def V :> Shown;
          |}""".render
    assert(specializes(check(shown, F).get, "P::V", "L::T"))
    val hidden =
      st"""package L { part def T; }
          |package A { private alias Hidden for L::T; alias Shown for L::T; }
          |package P {
          |  private import A::*;
          |  part def U :> Hidden;
          |}""".render
    assert(check(hidden, T).isEmpty)
  }

  "an alias in a definition names a definition nested in it" in {
    val m =
      st"""package P {
          |  part def O {
          |    part def N;
          |    alias X for N;
          |    part f : X;
          |  }
          |}""".render
    val th = check(m, F).get
    th.typeMap.get(ISZ("P", "O")) match {
      case Some(o: TypeInfo.PartDefinition) =>
        val t = o.members.partUsages.get("f").get.typedOpt
        assert(t == Some(ir.Typed.Name(ISZ("P", "O", "N"))), t.string)
      case x => halt(s"P::O: $x")
    }
  }

  "an enclosing namespace's member comes before a root namespace of the same name" in {
    val m =
      st"""package Root { part def T; }
          |package P {
          |  package Root { part def T; }
          |  part def U :> Root::T;
          |}""".render
    assert(specializes(check(m, F).get, "P::U", "P::Root::T"))
  }
}
