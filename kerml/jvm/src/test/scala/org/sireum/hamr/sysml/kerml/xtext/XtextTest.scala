package org.sireum.hamr.sysml.kerml.xtext

import org.sireum._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.test._

/** The Xtext grammar reader, on the pilot's three grammars. */
class XtextTest extends TestSuite {

  lazy val pilot: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up / "resources")

  def grammar(i: Int): Grammar = Xtext.parse(Os.path(pilot.value.value + "/" + XpectTestUtil.pilotFiles(i)).read) match {
    case Either.Left(g) => g
    case Either.Right(e) => halt(e)
  }

  /** rules by kind, and elements by kind, as the Python prototype (grammar/xtext_analyze.py) counts them */
  def counts(g: Grammar): (Predef.Map[Predef.String, Int], Predef.Map[Predef.String, Int]) = {
    val kinds = g.rules.elements.groupBy(_.kind.string.value.toLowerCase).map { case (k, v) => k -> v.size }
    val elems = (for (r <- g.rules.elements if r.kind == RuleKind.Parser || r.kind == RuleKind.Fragment;
                      e <- Xtext.elements(r.body).elements) yield e match {
      case _: GElem.Alt => "alt"
      case _: GElem.Group => "group"
      case _: GElem.Card => "card"
      case _: GElem.Keyword => "kw"
      case _: GElem.Call => "call"
      case _: GElem.Assign => "assign"
      case _: GElem.XRef => "xref"
      case _: GElem.Action => "action"
    }).groupBy(identity).map { case (k, v) => k -> v.size }
    (kinds, elems)
  }

  "the three grammars are read as the prototype reads them" in {
    val expected = Seq(
      ("org.omg.kerml.expressions.xtext.KerMLExpressions", 108, Predef.Map("fragment" -> 4, "parser" -> 95, "terminal" -> 9),
        Predef.Map("action" -> 33, "alt" -> 27, "assign" -> 119, "call" -> 155, "card" -> 25, "group" -> 178, "kw" -> 74, "xref" -> 7)),
      ("org.omg.kerml.xtext.KerML", 176, Predef.Map("enum" -> 3, "fragment" -> 61, "parser" -> 112),
        Predef.Map("action" -> 1, "alt" -> 99, "assign" -> 244, "call" -> 431, "card" -> 145, "group" -> 464, "kw" -> 220, "xref" -> 44)),
      ("org.omg.sysml.xtext.SysML", 443, Predef.Map("enum" -> 11, "fragment" -> 89, "parser" -> 343),
        Predef.Map("action" -> 19, "alt" -> 116, "assign" -> 408, "call" -> 1065, "card" -> 233, "group" -> 837, "kw" -> 284, "xref" -> 20)))
    for (i <- 0 until 3) {
      val g = grammar(i)
      val (name, n, kinds, elems) = expected(i)
      assert(g.name.value == name)
      assert(g.rules.size == n)
      val (k, e) = counts(g)
      assert(k == kinds, s"$name: $k")
      assert(e == elems, s"$name: $e")
    }
    assert(grammar(2).withs == ISZ(String("org.omg.kerml.expressions.xtext.KerMLExpressions")))
  }

  "rules keep their assignments, cross references, actions and enum literals" in {
    val kerml = grammar(1)
    val sysml = grammar(2)
    val dir = sysml.rule("FeatureDirection").get
    assert(dir.kind == RuleKind.Enum && dir.literals == ISZ((String("in"), String("in")), (String("out"), String("out")), (String("inout"), String("inout"))))
    def assigns(rule: Predef.String, feature: Predef.String, typ: Predef.String): Boolean =
      Xtext.elements(kerml.rule(rule).get.body).elements.exists {
        case GElem.Assign(f, op, GElem.XRef(t, r)) => f.value == feature && op.value == "=" && t.value == typ && r.value == "QualifiedName"
        case _ => false
      }
    assert(kerml.rule("FeatureType").get.kind == RuleKind.Fragment && assigns("FeatureType", "type", "SysML::Type"))
    assert(assigns("FeatureTyping", "typedFeature", "SysML::Feature"))
    val exprs = grammar(0)
    // ConditionalExpression creates {SysML::OperatorExpression}; NullCoalescingExpression wraps with {... .operand += current}
    assert(Xtext.elements(exprs.rule("ConditionalExpression").get.body).elements.exists {
      case GElem.Action(t, None(), None()) => t.value == "SysML::OperatorExpression"
      case _ => false
    })
    assert(Xtext.elements(exprs.rule("NullCoalescingExpression").get.body).elements.exists {
      case GElem.Action(t, Some(f), Some(op)) => t.value == "SysML::OperatorExpression" && f.value == "operand" && op.value == "+="
      case _ => false
    })
  }

  "syntax errors are reported" in {
    assert(Xtext.parse("grammar a.B X: 'x' ").isRight)
    assert(Xtext.parse("grammar a.B X: (a=Y;").isRight)
  }
}
