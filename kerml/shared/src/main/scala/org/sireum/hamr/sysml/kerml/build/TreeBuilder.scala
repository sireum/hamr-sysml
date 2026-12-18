// #Sireum
package org.sireum.hamr.sysml.kerml.build

import org.sireum._
import org.sireum.message.{Position, Reporter}
import org.sireum.parser.ParseTree
import org.sireum.S32._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xtext._

// Builds a file's elements from its parse tree, as the parser Xtext generates from the grammars does
// (doc/SysmlResolver-design.md, phase 1 plan). Each parser and fragment rule becomes an automaton over its
// parse tree children (a keyword, a terminal or a rule), each transition annotated with what the child
// means: an assignment, a cross reference, a rule call or nothing; actions sit on transitions that consume
// nothing. A rule node's children are read through its automaton, keeping each path, and the one path that
// accepts them is then carried out:
//   - an element is created when its rule first needs it (an assignment, or a fragment call), as the rule's
//     return class; an action {T} creates a T, and {T.f += current} creates a T and adds the current
//     element to its f;
//   - an unassigned call of a parser rule makes that rule's element the current one; a fragment call fills
//     the current one;
//   - assignments set values, add contained elements or record references (names to resolve later).
// The metamodel comes in as a ClassTable; features the table does not store (such as operand) go to Hooks.

@enum object ReadingKind {
  "Skip"
  "Call"
  "Fragment"
  "Assign"
  "XRef"
}

/** What a child means: kind; for Assign and XRef the feature and operator; for Call, Fragment and Assign of
  * a rule the called rule (its grammar name), for XRef the referenced type. */
@datatype class Reading(val kind: ReadingKind.Type, val feature: String, val op: String, val callee: String,
                        val xrefType: String)

@datatype class SymEdge(val to: Z, val symbol: String, val reading: Reading)

@datatype class EpsEdge(val to: Z, val actionOpt: Option[GElem.Action])

@datatype class Automaton(val start: Z, val accept: Z, val eps: ISZ[ISZ[EpsEdge]], val syms: ISZ[ISZ[SymEdge]])

/** A rule as the builder uses it: isDatatype for parser rules that only produce text. */
@datatype class RuleInfo(val rule: GRule, val isDatatype: B, val returnClass: String, val automaton: Automaton)

/** The rules of a language (its grammar and those it is declared "with"; its own win), by grammar name. */
@datatype class Language(val rules: HashMap[String, RuleInfo], val terminals: HashSet[String]) {

  @pure def ruleOfNode(name: String): Option[RuleInfo] = {
    if (ops.StringOps(name).startsWith("rule")) {
      return rules.get(ops.StringOps(name).substring(4, name.size))
    }
    return None()
  }
}

/** Assignments of features the class table does not store, which the pilot implements in code. */
@msig trait Hooks {
  /** Handles adding element value to owner's feature; returns whether it did. */
  def addElement(b: ElementFileBuilder, owner: Z, feature: String, value: Z): B

  /** Handles setting owner's feature to v; returns whether it did. */
  def setValue(b: ElementFileBuilder, owner: Z, feature: String, v: Value, offset: Z, length: Z): B
}

object Language {

  @pure def stripPackage(name: String): String = {
    val i = ops.StringOps(name).lastIndexOf(':')
    return if (i < 0) name else ops.StringOps(name).substring(i + 1, name.size)
  }

  /** The language of a grammar and the grammars it uses, in order of precedence (the grammar first). */
  def create(grammars: ISZ[Grammar]): Language = {
    var all = HashMap.empty[String, GRule]
    for (k <- grammars.size - 1 to 0 by -1; r <- grammars(k).rules) {
      all = all + r.name ~> r
    }
    // datatype rules: parser rules with no assignment or action, which call only terminals and datatype rules
    var dt = HashSet.empty[String]
    var changed = T
    while (changed) {
      changed = F
      for (r <- all.values if r.kind == RuleKind.Parser && !dt.contains(r.name)) {
        var ok = T
        for (e <- Xtext.elements(r.body)) {
          e match {
            case _: GElem.Assign => ok = F
            case _: GElem.Action => ok = F
            case e: GElem.Call =>
              all.get(e.rule) match {
                case Some(c) => if (c.kind != RuleKind.Terminal && !dt.contains(c.name)) {
                  ok = F
                }
                case _ => ok = F
              }
            case _ =>
          }
        }
        if (ok) {
          dt = dt + r.name
          changed = T
        }
      }
    }
    var terminals = HashSet.empty[String]
    var rules = HashMap.empty[String, RuleInfo]
    for (r <- all.values) {
      if (r.kind == RuleKind.Terminal) {
        terminals = terminals + r.name
      }
      val ret: String = r.returnsOpt match {
        case Some(t) => stripPackage(t)
        case _ => r.name
      }
      val a: Automaton =
        if ((r.kind == RuleKind.Parser && !dt.contains(r.name)) || r.kind == RuleKind.Fragment) NfaBuilder.build(r.body, all, dt)
        else Automaton(0, 0, ISZ(), ISZ())
      rules = rules + r.name ~> RuleInfo(r, dt.contains(r.name), ret, a)
    }
    return Language(rules, terminals)
  }
}

object NfaBuilder {

  def build(body: GElem, rules: HashMap[String, GRule], dt: HashSet[String]): Automaton = {
    val b = NfaBuilder(rules, dt, MSZ(), MSZ())
    val (s, t) = b.elem(body, None())
    val eps: ISZ[ISZ[EpsEdge]] = b.eps.toIS
    val syms: ISZ[ISZ[SymEdge]] = b.syms.toIS
    return Automaton(s, t, eps, syms)
  }
}

@record class NfaBuilder(val rules: HashMap[String, GRule], val dt: HashSet[String], var eps: MSZ[ISZ[EpsEdge]],
                         var syms: MSZ[ISZ[SymEdge]]) {

  def newState(): Z = {
    eps = eps :+ ISZ()
    syms = syms :+ ISZ()
    return eps.size - 1
  }

  def epsEdge(from: Z, to: Z, actionOpt: Option[GElem.Action]): Unit = {
    eps(from) = eps(from) :+ EpsEdge(to, actionOpt)
  }

  /** The automaton fragment for e, as (start, end); ctx is the enclosing assignment (feature, op). */
  def elem(e: GElem, ctx: Option[(String, String)]): (Z, Z) = {
    e match {
      case e: GElem.Group =>
        val s = newState()
        var cur = s
        for (x <- e.elems) {
          val (a, b) = elem(x, ctx)
          epsEdge(cur, a, None())
          cur = b
        }
        return (s, cur)
      case e: GElem.Alt =>
        val s = newState()
        val t = newState()
        for (g <- e.alts) {
          val (a, b) = elem(g, ctx)
          epsEdge(s, a, None())
          epsEdge(b, t, None())
        }
        return (s, t)
      case e: GElem.Card =>
        val (a, b) = elem(e.elem, ctx)
        val s = newState()
        val t = newState()
        epsEdge(s, a, None())
        epsEdge(b, t, None())
        if (e.card == "?" || e.card == "*") {
          epsEdge(s, t, None())
        }
        if (e.card == "*" || e.card == "+") {
          epsEdge(b, a, None())
        }
        return (s, t)
      case e: GElem.Action =>
        val s = newState()
        val t = newState()
        epsEdge(s, t, Some(e))
        return (s, t)
      case e: GElem.Assign => return elem(e.terminal, Some((e.feature, e.op)))
      case e: GElem.Keyword =>
        val reading: Reading = ctx match {
          case Some((f, op)) => Reading(ReadingKind.Assign, f, op, "", "")
          case _ => Reading(ReadingKind.Skip, "", "", "", "")
        }
        return symEdge(s"'${e.text}'", reading)
      case e: GElem.XRef =>
        val (f, op): (String, String) = ctx match {
          case Some((cf, cop)) => (cf, cop)
          case _ => halt(s"cross reference [${e.typ}] outside an assignment")
        }
        return symEdge(symbolOf(e.rule), Reading(ReadingKind.XRef, f, op, e.rule, Language.stripPackage(e.typ)))
      case e: GElem.Call =>
        val reading: Reading = ctx match {
          case Some((f, op)) => Reading(ReadingKind.Assign, f, op, e.rule, "")
          case _ =>
            rules.get(e.rule) match {
              case Some(r) =>
                if (r.kind == RuleKind.Fragment) Reading(ReadingKind.Fragment, "", "", e.rule, "")
                else if (r.kind == RuleKind.Parser && !dt.contains(e.rule)) Reading(ReadingKind.Call, "", "", e.rule, "")
                else Reading(ReadingKind.Skip, "", "", e.rule, "")
              case _ => halt(s"unknown rule ${e.rule}")
            }
        }
        return symEdge(symbolOf(e.rule), reading)
    }
  }

  /** The parse tree name of a rule's nodes or a terminal's leaves. */
  @pure def symbolOf(rule: String): String = {
    rules.get(rule) match {
      case Some(r) => return if (r.kind == RuleKind.Terminal) s"RULE_$rule" else s"rule$rule"
      case _ => halt(s"unknown rule $rule")
    }
  }

  def symEdge(symbol: String, reading: Reading): (Z, Z) = {
    val s = newState()
    val t = newState()
    syms(s) = syms(s) :+ SymEdge(t, symbol, reading)
    return (s, t)
  }
}

/** A step of a path through a rule's automaton. */
@datatype trait Step

object Step {

  @datatype class Act(val action: GElem.Action) extends Step

  @datatype class Use(val child: Z, val reading: Reading) extends Step

}

@datatype class PathNode(val step: Step, val prevOpt: Option[PathNode])

object TreeBuilder {

  /** The non-hidden children of a node, with HAMR's pass-through rules (rules the grammars do not have,
    * with a single node child, such as the temporal expression levels) replaced by what they pass on. */
  @pure def children(lang: Language, n: ParseTree.Node): ISZ[ParseTree] = {
    var r = ISZ[ParseTree]()
    for (c <- n.children) {
      c match {
        case c: ParseTree.Leaf =>
          if (!c.isHidden && c.ruleName != "EOF") {
            r = r :+ c
          }
        case c: ParseTree.Node =>
          val p = passThrough(lang, c)
          if (c.ruleName == "ruleBinaryTemporalExpressionReference" && p.ruleName == "ruleEqualityExpression") {
            // HAMR's AndExpression reads the operand after 'and' as BinaryTemporalExpressionReference; without
            // temporal operators, it is the pilot's EqualityExpressionReference (a member holding the operand)
            r = r :+ ParseTree.Node(IS[S32, ParseTree](ParseTree.Node(IS[S32, ParseTree](p), "ruleEqualityExpressionMember",
              s32"-1")), "ruleEqualityExpressionReference", s32"-1")
          } else {
            r = r :+ p
          }
      }
    }
    return r
  }

  @pure def passThrough(lang: Language, n: ParseTree.Node): ParseTree = {
    if (lang.ruleOfNode(n.ruleName).nonEmpty) {
      return n
    }
    var only: Option[ParseTree.Node] = None()
    var count: Z = 0
    for (c <- n.children) {
      c match {
        case c: ParseTree.Node =>
          only = Some(c)
          count = count + 1
        case c: ParseTree.Leaf => if (!c.isHidden) {
          count = count + 1
        }
      }
    }
    return if (count == 1 && only.nonEmpty) passThrough(lang, only.get) else n
  }

  /** The text of a tree without hidden tokens, tokens joined as written next to each other. */
  @pure def text(t: ParseTree): String = {
    t match {
      case t: ParseTree.Leaf => return if (t.isHidden) "" else t.text
      case t: ParseTree.Node => return st"${(for (c <- t.children) yield text(c), "")}".render
    }
  }

  @pure def offsetLength(t: ParseTree): (Z, Z) = {
    t.posOpt match {
      case Some(p) => return (p.offset, p.length)
      case _ => return (-1, -1)
    }
  }

  /** The paths through a rule's automaton from its start, after following transitions that consume
    * nothing; a path is not extended through a state it has already reached in this closure. */
  @pure def closure(a: Automaton, configs: ISZ[(Z, Option[PathNode])]): ISZ[(Z, Option[PathNode])] = {
    var seen = HashSet.empty[Z]
    var out = ISZ[(Z, Option[PathNode])]()
    var stack = configs
    while (stack.nonEmpty) {
      val (s, p) = stack(stack.size - 1)
      stack = ops.ISZOps(stack).dropRight(1)
      if (!seen.contains(s)) {
        seen = seen + s
        out = out :+ ((s, p))
        for (e <- a.eps(s)) {
          val np: Option[PathNode] = e.actionOpt match {
            case Some(act) => Some(PathNode(Step.Act(act), p))
            case _ => p
          }
          stack = stack :+ ((e.to, np))
        }
      }
    }
    return out
  }

  /** The steps of the path that reads children through the automaton, or the index of the first child
    * that no path can read (children.size if none accepts at the end). */
  @pure def read(a: Automaton, symbols: ISZ[String]): Either[ISZ[Step], Z] = {
    var configs = closure(a, ISZ((a.start, None[PathNode]())))
    for (i <- symbols.indices) {
      var next = ISZ[(Z, Option[PathNode])]()
      for (c <- configs; e <- a.syms(c._1) if e.symbol == symbols(i)) {
        next = next :+ ((e.to, Some(PathNode(Step.Use(i, e.reading), c._2))))
      }
      if (next.isEmpty) {
        return Either.Right(i)
      }
      configs = closure(a, next)
    }
    for (c <- configs if c._1 == a.accept) {
      var steps = ISZ[Step]()
      var p = c._2
      while (p.nonEmpty) {
        steps = p.get.step +: steps
        p = p.get.prevOpt
      }
      return Either.Left(steps)
    }
    return Either.Right(symbols.size)
  }
}

/** Builds one file's elements from its parse tree into b. */
@record class TreeBuilder(val lang: Language, val table: ClassTable, val hooks: Hooks, val b: ElementFileBuilder,
                          val reporter: Reporter) {

  @pure def symbolOf(t: ParseTree): String = {
    return t.ruleName
  }

  def error(t: ParseTree, msg: String): Unit = {
    reporter.error(t.posOpt, "kerml", msg)
  }

  def classId(name: String): Z = {
    table.classId(name) match {
      case Some(c) => return c
      case _ => halt(s"no metamodel class $name")
    }
  }

  def create(cls: String, t: ParseTree): Z = {
    val (off, len) = TreeBuilder.offsetLength(t)
    return b.newElement(classId(cls), off, len)
  }

  /** Builds the root of a file's parse tree (the entry rule's node); returns the root element or -1. */
  def buildRoot(root: ParseTree): Z = {
    root match {
      case root: ParseTree.Node =>
        for (c <- TreeBuilder.children(lang, root)) {
          c match {
            case c: ParseTree.Node =>
              lang.ruleOfNode(c.ruleName) match {
                case Some(r) => return buildRule(c, r, -1)
                case _ =>
              }
            case _ =>
          }
        }
      case _ =>
    }
    error(root, "no root rule")
    return -1
  }

  /** Builds a rule's node with current as the current element (-1 if none); returns the current element at
    * the end. */
  def buildRule(n: ParseTree.Node, r: RuleInfo, current0: Z): Z = {
    val children = TreeBuilder.children(lang, n)
    val symbols: ISZ[String] = for (c <- children) yield symbolOf(c)
    TreeBuilder.read(r.automaton, symbols) match {
      case Either.Left(steps) =>
        var current = current0
        for (step <- steps) {
          step match {
            case step: Step.Act =>
              val e = create(Language.stripPackage(step.action.typ), n)
              step.action.featureOpt match {
                case Some(f) =>
                  if (current >= 0) {
                    addElement(current, f, e, n) // the current element goes into the new one's f
                  }
                case _ =>
              }
              current = e
            case step: Step.Use => current = use(n, r, current, children(step.child), step.reading)
          }
        }
        return current
      case Either.Right(i) =>
        if (i < children.size) {
          error(children(i), s"rule ${r.rule.name} cannot read ${symbols(i)} here (the builder does not support this yet)")
        } else {
          error(n, s"rule ${r.rule.name} cannot end after ${st"${(symbols, " ")}".render}")
        }
        return current0
    }
  }

  /** Carries out a child's reading in rule r; returns the current element. */
  def use(n: ParseTree.Node, r: RuleInfo, current0: Z, child: ParseTree, reading: Reading): Z = {
    var current = current0
    reading.kind match {
      case ReadingKind.Skip => return current
      case ReadingKind.Call =>
        child match {
          case child: ParseTree.Node => return buildRule(child, lang.rules.get(reading.callee).get, -1)
          case _ => halt("infeasible")
        }
      case ReadingKind.Fragment =>
        if (current < 0) {
          current = create(r.returnClass, n)
        }
        child match {
          case child: ParseTree.Node => return buildRule(child, lang.rules.get(reading.callee).get, current)
          case _ => halt("infeasible")
        }
      case ReadingKind.XRef =>
        if (current < 0) {
          current = create(r.returnClass, n)
        }
        val (off, len) = TreeBuilder.offsetLength(child)
        val spelling = TreeBuilder.text(child)
        table.featureId(b.classOf(current), reading.feature) match {
          case Some(f) => b.addRef(current, f, Ref.Name(spelling, Names.segments(spelling)), off, len)
          case _ => error(child, s"${table.classes(b.classOf(current)).name} has no feature ${reading.feature}")
        }
        return current
      case ReadingKind.Assign =>
        if (current < 0) {
          current = create(r.returnClass, n)
        }
        child match {
          case child: ParseTree.Node =>
            val callee = lang.rules.get(reading.callee).get
            if (callee.rule.kind == RuleKind.Parser && !callee.isDatatype) {
              if (reading.op == "?=") {
                setValue(current, reading.feature, Value.Bool(T), child)
              } else {
                val e = buildRule(child, callee, -1)
                if (e >= 0) {
                  addElement(e, reading.feature, current, child)
                }
              }
            } else if (callee.rule.kind == RuleKind.Enum) {
              // the keyword's literal, by name, among the metamodel enumeration's literals (the grammar may
              // list them in another order)
              val kw = TreeBuilder.text(child)
              var name: String = kw
              for (l <- callee.rule.literals if l._2 == kw) {
                name = l._1
              }
              table.featureId(b.classOf(current), reading.feature) match {
                case Some(f) if table.features(f).kind == FeatureKind.Enum =>
                  val lits = table.enums(table.features(f).typ).literals
                  val k = ops.ISZOps(lits).indexOf(name)
                  if (k < lits.size) {
                    setValue(current, reading.feature, Value.Enum(k), child)
                  } else {
                    error(child, s"$name is not a literal of ${table.enums(table.features(f).typ).name}")
                  }
                case _ => setValue(current, reading.feature, Value.Str(name), child)
              }
            } else {
              assignText(current, reading, Values.ofRule(reading.callee, TreeBuilder.text(child)), child)
            }
          case child: ParseTree.Leaf =>
            val name = child.ruleName
            if (ops.StringOps(name).startsWith("RULE_")) {
              assignText(current, reading, Values.ofTerminal(ops.StringOps(name).substring(5, name.size), child.text), child)
            } else {
              assignText(current, reading, child.text, child)
            }
        }
        return current
    }
  }

  /** Assigns text: ?= sets the flag; otherwise the value as the feature's kind. */
  def assignText(current: Z, reading: Reading, text: String, child: ParseTree): Unit = {
    if (reading.op == "?=") {
      setValue(current, reading.feature, Value.Bool(T), child)
      return
    }
    table.featureId(b.classOf(current), reading.feature) match {
      case Some(f) =>
        val v: Value = table.features(f).kind match {
          case FeatureKind.Bool => Value.Bool(text == "true")
          case FeatureKind.Int => Values.int(text)
          case FeatureKind.Real => Values.real(text)
          case _ => Value.Str(text)
        }
        setValue(current, reading.feature, v, child)
      case _ => setValue(current, reading.feature, Value.Str(text), child)
    }
  }

  def setValue(e: Z, feature: String, v: Value, child: ParseTree): Unit = {
    val (off, len) = TreeBuilder.offsetLength(child)
    table.featureId(b.classOf(e), feature) match {
      case Some(f) => b.addValue(e, f, v, off, len)
      case _ =>
        if (!hooks.setValue(b, e, feature, v, off, len)) {
          error(child, s"${table.classes(b.classOf(e)).name} has no feature $feature")
        }
    }
  }

  def addElement(value: Z, feature: String, owner: Z, at: ParseTree): Unit = {
    if (b.containerOf(value) >= 0) {
      error(at, s"${table.classes(b.classOf(value)).name} would be added to ${table.classes(b.classOf(owner)).name}.$feature, but it is already contained (the builder does not support this yet)")
      return
    }
    table.featureId(b.classOf(owner), feature) match {
      case Some(f) =>
        if (table.features(f).kind == FeatureKind.Containment) {
          b.attach(value, owner, f)
        } else {
          b.addRef(owner, f, Ref.Known(value), -1, -1)
        }
      case _ =>
        if (!hooks.addElement(b, owner, feature, value)) {
          error(at, s"${table.classes(b.classOf(owner)).name} has no feature $feature")
        }
    }
  }
}
