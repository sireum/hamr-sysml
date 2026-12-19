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
  * a rule the called rule (its grammar name, and its index in the language's rules, -1 if none), for XRef
  * the referenced type. */
@datatype class Reading(val kind: ReadingKind.Type, val feature: String, val op: String, val callee: String,
                        val xrefType: String, val calleeIndex: Z)

@datatype class SymEdge(val to: Z, val symbol: String, val reading: Reading)

@datatype class EpsEdge(val to: Z, val actionOpt: Option[GElem.Action])

@datatype class Automaton(val start: Z, val accept: Z, val eps: ISZ[ISZ[EpsEdge]], val syms: ISZ[ISZ[SymEdge]])

/** A rule as the builder uses it: isDatatype for parser rules that only produce text. */
@datatype class RuleInfo(val rule: GRule, val isDatatype: B, val returnClass: String, val automaton: Automaton,
                        val dfa: Dfa)

/** The rules of a language (its grammar and those it is declared "with"; its own win): in ruleList, and
  * their indices there by grammar name and by the name of their parse tree nodes ("rule" and the grammar
  * name); and the child symbols its automata read, numbered (symbolIds). */
@datatype class Language(val rules: HashMap[String, RuleInfo],
                         val ruleList: ISZ[RuleInfo],
                         val nodeIndex: HashMap[String, Z],
                         val symbolIds: HashMap[String, Z],
                         val terminals: HashSet[String]) {

  @pure def ruleOfNode(name: String): Option[RuleInfo] = {
    nodeIndex.get(name) match {
      case Some(k) => return Some(ruleList(k))
      case _ => return None()
    }
  }

  /** Where a rule's DFA could read children otherwise than its grammar does (Dfa.ambiguities), by rule. */
  @pure def ambiguities: ISZ[String] = {
    var r = ISZ[String]()
    for (info <- ruleList; m <- Dfa.ambiguities(info.automaton, info.dfa)) {
      r = r :+ s"${info.rule.name}: $m"
    }
    return r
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
    val names: ISZ[String] = all.keys
    var ruleIndex = HashMap.empty[String, Z]
    var nodeIndex = HashMap.empty[String, Z]
    var terminals = HashSet.empty[String]
    for (k <- names.indices) {
      ruleIndex = ruleIndex + names(k) ~> k
      nodeIndex = nodeIndex + s"rule${names(k)}" ~> k
      if (all.get(names(k)).get.kind == RuleKind.Terminal) {
        terminals = terminals + names(k)
      }
    }
    val automata: ISZ[Automaton] = for (n <- names) yield automatonOf(r = all.get(n).get, all = all, dt = dt, ruleIndex = ruleIndex)
    var symbolIds = HashMap.empty[String, Z]
    for (a <- automata; es <- a.syms; e <- es if !symbolIds.contains(e.symbol)) {
      symbolIds = symbolIds + e.symbol ~> symbolIds.size
    }
    val ruleList: ISZ[RuleInfo] = for (k <- names.indices) yield
      RuleInfo(rule = all.get(names(k)).get, isDatatype = dt.contains(names(k)),
        returnClass = returnClassOf(all.get(names(k)).get), automaton = automata(k), dfa = Dfa.build(automata(k), symbolIds))
    var rules = HashMap.empty[String, RuleInfo]
    for (r <- ruleList) {
      rules = rules + r.rule.name ~> r
    }
    return Language(rules = rules, ruleList = ruleList, nodeIndex = nodeIndex, symbolIds = symbolIds, terminals = terminals)
  }

  @pure def returnClassOf(r: GRule): String = {
    r.returnsOpt match {
      case Some(t) => return stripPackage(t)
      case _ => return r.name
    }
  }

  /** A parser rule's or fragment's automaton (empty for data type, enum and terminal rules). */
  def automatonOf(r: GRule, all: HashMap[String, GRule], dt: HashSet[String], ruleIndex: HashMap[String, Z]): Automaton = {
    if ((r.kind == RuleKind.Parser && !dt.contains(r.name)) || r.kind == RuleKind.Fragment) {
      return NfaBuilder.build(body = r.body, rules = all, dt = dt, ruleIndex = ruleIndex)
    }
    return Automaton(start = 0, accept = 0, eps = ISZ(), syms = ISZ())
  }
}

object NfaBuilder {

  def build(body: GElem, rules: HashMap[String, GRule], dt: HashSet[String], ruleIndex: HashMap[String, Z]): Automaton = {
    val b = NfaBuilder(rules = rules, dt = dt, ruleIndex = ruleIndex, eps = MSZ(), syms = MSZ())
    val (s, t) = b.elem(body, None())
    val eps: ISZ[ISZ[EpsEdge]] = b.eps.toIS
    val syms: ISZ[ISZ[SymEdge]] = b.syms.toIS
    return Automaton(start = s, accept = t, eps = eps, syms = syms)
  }
}

@record class NfaBuilder(val rules: HashMap[String, GRule], val dt: HashSet[String], val ruleIndex: HashMap[String, Z],
                         var eps: MSZ[ISZ[EpsEdge]], var syms: MSZ[ISZ[SymEdge]]) {

  @pure def index(rule: String): Z = {
    return ruleIndex.get(rule).getOrElse(-1)
  }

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
        epsEdge(s, t, Some(e(typ = Language.stripPackage(e.typ))))
        return (s, t)
      case e: GElem.Assign => return elem(e.terminal, Some((e.feature, e.op)))
      case e: GElem.Keyword =>
        val reading: Reading = ctx match {
          case Some((f, op)) => Reading(kind = ReadingKind.Assign, feature = f, op = op, callee = "", xrefType = "", calleeIndex = -1)
          case _ => Reading(kind = ReadingKind.Skip, feature = "", op = "", callee = "", xrefType = "", calleeIndex = -1)
        }
        return symEdge(s"'${e.text}'", reading)
      case e: GElem.XRef =>
        val (f, op): (String, String) = ctx match {
          case Some((cf, cop)) => (cf, cop)
          case _ => halt(s"cross reference [${e.typ}] outside an assignment")
        }
        return symEdge(symbolOf(e.rule), Reading(kind = ReadingKind.XRef, feature = f, op = op, callee = e.rule,
          xrefType = Language.stripPackage(e.typ), calleeIndex = index(e.rule)))
      case e: GElem.Call =>
        val reading: Reading = ctx match {
          case Some((f, op)) => Reading(kind = ReadingKind.Assign, feature = f, op = op, callee = e.rule, xrefType = "", calleeIndex = index(e.rule))
          case _ =>
            val kind: ReadingKind.Type = rules.get(e.rule) match {
              case Some(r) =>
                if (r.kind == RuleKind.Fragment) ReadingKind.Fragment
                else if (r.kind == RuleKind.Parser && !dt.contains(e.rule)) ReadingKind.Call
                else ReadingKind.Skip
              case _ => halt(s"unknown rule ${e.rule}")
            }
            Reading(kind = kind, feature = "", op = "", callee = e.rule, xrefType = "", calleeIndex = index(e.rule))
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

object TreeBuilder {

  /** The text of a tree without hidden tokens, tokens joined as written next to each other. */
  @pure def text(t: ParseTree): String = {
    t match {
      case t: ParseTree.Leaf => return if (t.isHidden) "" else t.text
      case t: ParseTree.Node => return concat(for (l <- visibleLeaves(t)) yield l.text)
    }
  }

  /** Strings joined as written (ST.render would drop carriage returns, which a quoted name or a string can
    * have). */
  @pure def concat(parts: ISZ[String]): String = {
    if (parts.size == 1) {
      return parts(0)
    }
    var n: Z = 0
    val cis: ISZ[ISZ[C]] = for (p <- parts) yield conversions.String.toCis(p)
    for (cs <- cis) {
      n = n + cs.size
    }
    val r = MSZ.create(n, ' ')
    var k: Z = 0
    for (cs <- cis; c <- cs) {
      r(k) = c
      k = k + 1
    }
    return conversions.String.fromCms(r)
  }

  /** A reference's spelling as Xtext's NodeModelUtils.getTokenText gives it: the tokens' text, with one space
    * where something hidden (whitespace, a comment) separates two tokens. Hidden tokens are not in the tree,
    * so a gap between tokens' positions is what separates them. */
  @pure def tokenText(t: ParseTree): String = {
    val leaves = visibleLeaves(t)
    var r = ISZ[String]()
    var end: Z = -1
    for (l <- leaves) {
      val (off, len) = offsetLength(l)
      if (r.nonEmpty && off > end) {
        r = r :+ " "
      }
      r = r :+ l.text
      end = off + len
    }
    return concat(r)
  }

  @pure def visibleLeaves(t: ParseTree): ISZ[ParseTree.Leaf] = {
    t match {
      case t: ParseTree.Leaf => return if (t.isHidden) ISZ() else ISZ(t)
      case t: ParseTree.Node =>
        var r = ISZ[ParseTree.Leaf]()
        for (c <- t.children) {
          r = r ++ visibleLeaves(c)
        }
        return r
    }
  }

  /** A tree's span (offset, length): from its first to its last leaf that has a position, as
    * ParseTree.Node.posOpt has it, without that method's memoization (which locks), or (-1, -1). */
  @pure def offsetLength(t: ParseTree): (Z, Z) = {
    firstPos(t) match {
      case Some(f) =>
        val l = lastPos(t).get
        return (f.offset, l.offset + l.length - f.offset)
      case _ => return (-1, -1)
    }
  }

  @pure def firstPos(t: ParseTree): Option[Position] = {
    t match {
      case t: ParseTree.Leaf => return t.posOpt
      case t: ParseTree.Node =>
        for (c <- t.children) {
          val p = firstPos(c)
          if (p.nonEmpty) {
            return p
          }
        }
        return None()
    }
  }

  @pure def lastPos(t: ParseTree): Option[Position] = {
    t match {
      case t: ParseTree.Leaf => return t.posOpt
      case t: ParseTree.Node =>
        var i = t.children.sizeS32 - s32"1"
        while (i >= s32"0") {
          val p = lastPos(t.children.atS32(i))
          if (p.nonEmpty) {
            return p
          }
          i = i - s32"1"
        }
        return None()
    }
  }

  /** The steps of the path that reads children through the rule's DFA, or the index of the first child that
    * no path can read (children.size if none accepts at the end). The DFA is run first, recording each child's
    * transition; then the accepting item's path is traced back through the transitions' moves (each target item
    * has one), so that no path is built for items that do not accept. A Use step's child is the child read (the
    * DFA's steps have -1). */
  @pure def read(d: Dfa, symbols: ISZ[Z]): Either[ISZ[Step], Z] = {
    val n = symbols.size
    val sources = MSZ.create(n, 0) // each child's source state
    val trans = MSZ.create(n, 0) // each child's transition, as an index in its source state's targets
    var s: Z = 0
    var i: Z = 0
    while (i < n) {
      val st = d.states(s)
      val k = st.transitionOf(symbols(i))
      if (k < 0) {
        return Either.Right(i)
      }
      sources(i) = s
      trans(i) = k
      s = st.targets(k).target
      i = i + 1
    }
    val acc = d.states(s).accept
    if (acc < 0) {
      return Either.Right(n)
    }
    // the number of steps, back from the accepting item
    var item = acc
    var size: Z = 0
    var sample: Option[Step] = None() // a step, to create the array with
    i = n - 1
    while (i >= 0) {
      val m = d.states(sources(i)).targets(trans(i)).moves(item)
      size = size + m.steps.size
      if (sample.isEmpty && m.steps.nonEmpty) {
        sample = Some(m.steps(0))
      }
      item = m.from
      i = i - 1
    }
    val first = d.init(item)
    size = size + first.size
    if (size == 0) {
      return Either.Left(ISZ())
    }
    // the steps, filled last to first
    val steps = MSZ.create[Step](size, if (sample.nonEmpty) sample.get else first(0))
    var k = size
    item = acc
    i = n - 1
    while (i >= 0) {
      val m = d.states(sources(i)).targets(trans(i)).moves(item)
      var j = m.steps.size - 1
      while (j >= 0) {
        k = k - 1
        steps(k) = m.steps(j) match {
          case st: Step.Use => Step.Use(i, st.reading)
          case st => st
        }
        j = j - 1
      }
      item = m.from
      i = i - 1
    }
    var j = first.size - 1
    while (j >= 0) {
      k = k - 1
      steps(k) = first(j)
      j = j - 1
    }
    return Either.Left(steps.toIS)
  }
}

/** A move of a DFA transition: from an item (an NFA state) of the source state to one of the target state,
  * with the steps on the way: the child's reading (a Use whose child is -1) and the actions after it. */
@datatype class Move(val from: Z, val to: Z, val steps: ISZ[Step])

/** A DFA transition: its target state, and a move for each of the target's items, in order. */
@datatype class DTrans(val target: Z, val moves: ISZ[Move])

/** A DFA state: its items (NFA states), its transitions (symbols(k), the language's id of a child symbol,
  * to targets(k)), and the index of the accepting item (-1 if none). transitionOf(sym) is the k for symbol
  * sym, or -1 (a table, so that reading a child is one lookup). */
@datatype class DState(val items: ISZ[Z], val symbols: ISZ[Z], val targets: ISZ[DTrans], val accept: Z,
                       val table: ISZ[Z]) {

  @strictpure def transitionOf(sym: Z): Z = if (0 <= sym && sym < table.size) table(sym) else -1
}

object DState {

  /** The table of transitionOf, for a state's symbols: indexed by symbol, up to the largest. */
  @pure def tableOf(symbols: ISZ[Z]): ISZ[Z] = {
    var max: Z = -1
    for (sym <- symbols if sym > max) {
      max = sym
    }
    val r = MSZ.create(max + 1, -1)
    for (k <- symbols.indices) {
      r(symbols(k)) = k
    }
    return r.toIS
  }
}

/** A rule's automaton made deterministic over child symbols: init has the steps (actions) to each item of the
  * first state. Each item keeps one path to it, whichever the construction reaches first, so that a child is
  * read with one lookup. That is the reading Xtext's parser makes only if every path that reads the same
  * children has the same steps: Dfa.ambiguities checks that the grammars have no rule where two do not. */
@datatype class Dfa(val states: ISZ[DState], val init: ISZ[ISZ[Step]])

object Dfa {

  /** The items reached from configs (NFA state, source item, steps) by transitions that read nothing, with
    * the actions added to the steps; a state is kept with the first config to reach it (configs taken last
    * first). Also the configs that reached a kept state again (dropped), for Dfa.ambiguities. */
  @pure def closure(a: Automaton, configs: ISZ[(Z, Z, ISZ[Step])]): (ISZ[(Z, Z, ISZ[Step])], ISZ[(Z, Z, ISZ[Step])]) = {
    var seen = HashSet.empty[Z]
    var out = ISZ[(Z, Z, ISZ[Step])]()
    var dropped = ISZ[(Z, Z, ISZ[Step])]()
    var stack = configs
    while (stack.nonEmpty) {
      val (s, from, steps) = stack(stack.size - 1)
      stack = ops.ISZOps(stack).dropRight(1)
      if (!seen.contains(s)) {
        seen = seen + s
        out = out :+ ((s, from, steps))
        for (e <- a.eps(s)) {
          val ns: ISZ[Step] = e.actionOpt match {
            case Some(act) => steps :+ Step.Act(act)
            case _ => steps
          }
          stack = stack :+ ((e.to, from, ns))
        }
      } else {
        dropped = dropped :+ ((s, from, steps))
      }
    }
    return (out, dropped)
  }

  @pure def acceptIndex(items: ISZ[Z], accept: Z): Z = {
    val x = ops.ISZOps(items).indexOf(accept)
    return if (x < items.size) x else -1
  }

  /** The symbols the items read, in order. */
  @pure def symbolsOf(a: Automaton, its: ISZ[Z]): ISZ[String] = {
    var symbols = ISZ[String]()
    for (s <- its; e <- a.syms(s) if !ops.ISZOps(symbols).contains(e.symbol)) {
      symbols = symbols :+ e.symbol
    }
    return symbols
  }

  /** The configs a symbol leads to from the items of a state. */
  @pure def movesOn(a: Automaton, its: ISZ[Z], sym: String): ISZ[(Z, Z, ISZ[Step])] = {
    var next = ISZ[(Z, Z, ISZ[Step])]()
    for (k <- its.indices; e <- a.syms(its(k)) if e.symbol == sym) {
      next = next :+ ((e.to, k, ISZ[Step](Step.Use(-1, e.reading))))
    }
    return next
  }

  /** The subset construction, keeping for each item one path to it (none for an empty automaton, which data
    * type rules have). */
  def build(a: Automaton, symbolIds: HashMap[String, Z]): Dfa = {
    if (a.eps.isEmpty) {
      return Dfa(ISZ(), ISZ())
    }
    val init = closure(a, ISZ((a.start, -1, ISZ[Step]())))._1
    var index = HashMap.empty[ISZ[Z], Z]
    var items = ISZ[ISZ[Z]]()
    var transSymbols = ISZ[ISZ[Z]]()
    var transTargets = ISZ[ISZ[DTrans]]()
    val first: ISZ[Z] = for (c <- init) yield c._1
    index = index + first ~> 0
    items = items :+ first
    var d: Z = 0
    while (d < items.size) {
      val its = items(d)
      var tsyms = ISZ[Z]()
      var ttargets = ISZ[DTrans]()
      for (sym <- symbolsOf(a, its)) {
        val cl = closure(a, movesOn(a, its, sym))._1
        val target: ISZ[Z] = for (c <- cl) yield c._1
        val ti: Z = index.get(target) match {
          case Some(x) => x
          case _ =>
            index = index + target ~> items.size
            items = items :+ target
            items.size - 1
        }
        val moves: ISZ[Move] = for (j <- cl.indices) yield Move(cl(j)._2, j, cl(j)._3)
        tsyms = tsyms :+ symbolIds.get(sym).get
        ttargets = ttargets :+ DTrans(ti, moves)
      }
      transSymbols = transSymbols :+ tsyms
      transTargets = transTargets :+ ttargets
      d = d + 1
    }
    val states: ISZ[DState] = for (k <- items.indices) yield
      DState(items = items(k), symbols = transSymbols(k), targets = transTargets(k), accept = acceptIndex(items(k), a.accept),
        table = DState.tableOf(transSymbols(k)))
    val initSteps: ISZ[ISZ[Step]] = for (c <- init) yield c._3
    return Dfa(states, initSteps)
  }

  /** Where the DFA's choice of one path per item could differ from the grammar's reading: a path that the
    * construction dropped, because another reached its NFA state first, with different steps (actions and
    * readings) for the same children, at a state from which the rule can still end. None in the pilot's
    * grammars; a grammar change that brings one in has to say which reading it means. */
  @pure def ambiguities(a: Automaton, dfa: Dfa): ISZ[String] = {
    if (a.eps.isEmpty) {
      return ISZ()
    }
    val n = a.eps.size
    // the NFA states from which the rule can still end
    val preds = MSZ.create(n, ISZ[Z]())
    for (s <- 0 until n) {
      for (e <- a.eps(s)) {
        preds(e.to) = preds(e.to) :+ s
      }
      for (e <- a.syms(s)) {
        preds(e.to) = preds(e.to) :+ s
      }
    }
    val live = MSZ.create(n, F)
    var work = ISZ[Z](a.accept)
    live(a.accept) = T
    while (work.nonEmpty) {
      val s = work(work.size - 1)
      work = ops.ISZOps(work).dropRight(1)
      for (p <- preds(s) if !live(p)) {
        live(p) = T
        work = work :+ p
      }
    }
    // the transitions into each DFA state
    val into = MSZ.create(dfa.states.size, ISZ[(Z, Z)]())
    for (d <- dfa.states.indices; k <- dfa.states(d).targets.indices) {
      val t = dfa.states(d).targets(k).target
      into(t) = into(t) :+ ((d, k))
    }

    // whether some children lead to DFA state d with different steps on the paths kept for items x and y
    @pure def distinct(d: Z, x: Z, y: Z): B = {
      var seen = HashSet.empty[(Z, Z, Z)]
      var stack = ISZ[(Z, Z, Z)]((d, x, y))
      while (stack.nonEmpty) {
        val (d1, x1, y1) = stack(stack.size - 1)
        stack = ops.ISZOps(stack).dropRight(1)
        if (x1 != y1 && !seen.contains((d1, x1, y1))) {
          seen = seen + ((d1, x1, y1))
          if (d1 == 0 && dfa.init(x1) != dfa.init(y1)) {
            return T
          }
          for (p <- into(d1)) {
            val moves = dfa.states(p._1).targets(p._2).moves
            if (moves(x1).steps != moves(y1).steps) {
              return T
            }
            val (f1, f2) = (moves(x1).from, moves(y1).from)
            stack = stack :+ ((p._1, if (f1 < f2) f1 else f2, if (f1 < f2) f2 else f1))
          }
        }
      }
      return F
    }

    var r = ISZ[String]()
    for (c <- closure(a, ISZ((a.start, -1, ISZ[Step]())))._2 if live(c._1)) {
      val j = ops.ISZOps(dfa.states(0).items).indexOf(c._1)
      if (dfa.init(j) != c._3) {
        r = r :+ s"at the start, NFA state ${c._1} is reached with different actions"
      }
    }
    for (d <- dfa.states.indices; sym <- symbolsOf(a, dfa.states(d).items)) {
      val (kept, dropped) = closure(a, movesOn(a, dfa.states(d).items, sym))
      for (c <- dropped if live(c._1)) {
        var j: Z = 0
        while (kept(j)._1 != c._1) {
          j = j + 1
        }
        if (kept(j)._3 != c._3 || (kept(j)._2 != c._2 && distinct(d, kept(j)._2, c._2))) {
          r = r :+ s"after $sym (DFA state $d), NFA state ${c._1} is reached by readings with different steps"
        }
      }
    }
    return r
  }
}

/** Builds one file's elements from its parse tree into b. */
@record class TreeBuilder(val lang: Language, val table: ClassTable, val hooks: Hooks, val b: ElementFileBuilder,
                          val reporter: Reporter, val source: ISZ[C], var leafSymbols: MSZ[Z],
                          var nodeSymbols: MSZ[Z], var nodeRules: MSZ[Z], var lastEnd: Z) {

  // source: the file's text as code points (parse tree offsets count code points)

  // lastEnd: where the last token read ends (an element with no tokens of its own is placed there, as Xtext
  // places an empty node after the tokens before it; the hidden tokens that follow are not added yet)

  // leafSymbols(t) and nodeSymbols(t): 1 + the symbol id of leaves or nodes of ANTLR type t (0: not known yet);
  // nodeRules(t): 2 + the rule index of nodes of type t (1: not a rule of the language, 0: not known yet)

  @pure def grown(m: MSZ[Z], t: Z): MSZ[Z] = {
    val r = MSZ.create(t * 2 + 16, 0)
    for (i <- m.indices) {
      r(i) = m(i)
    }
    return r
  }

  /** The language's id of a child's symbol (its token or rule name), or -1. */
  def symbolId(c: ParseTree): Z = {
    val t = c.tipe.toZ
    c match {
      case _: ParseTree.Leaf =>
        if (0 <= t && t < leafSymbols.size && leafSymbols(t) != 0) {
          return leafSymbols(t) - 1
        }
        val id = lang.symbolIds.get(c.ruleName).getOrElse(-1)
        if (t >= 0) {
          if (t >= leafSymbols.size) {
            leafSymbols = grown(leafSymbols, t)
          }
          leafSymbols(t) = id + 1
        }
        return id
      case _ =>
        if (0 <= t && t < nodeSymbols.size && nodeSymbols(t) != 0) {
          return nodeSymbols(t) - 1
        }
        val id = lang.symbolIds.get(c.ruleName).getOrElse(-1)
        if (t >= 0) {
          if (t >= nodeSymbols.size) {
            nodeSymbols = grown(nodeSymbols, t)
          }
          nodeSymbols(t) = id + 1
        }
        return id
    }
  }

  /** The index of a node's rule in the language, or -1 if the language has no such rule. */
  def ruleIndexOf(n: ParseTree.Node): Z = {
    val t = n.tipe.toZ
    if (0 <= t && t < nodeRules.size && nodeRules(t) != 0) {
      return nodeRules(t) - 2
    }
    val k = lang.nodeIndex.get(n.ruleName).getOrElse(-1)
    if (t >= 0) {
      if (t >= nodeRules.size) {
        nodeRules = grown(nodeRules, t)
      }
      nodeRules(t) = k + 2
    }
    return k
  }

  /** The non-hidden children of a node, with HAMR's pass-through rules (rules the grammars do not have,
    * with a single node child, such as the temporal expression levels) replaced by what they pass on. */
  def children(n: ParseTree.Node): ISZ[ParseTree] = {
    if (n.ruleName == "ruleTextualRepresentation") {
      return gumboAsComment(n)
    }
    val r = MSZ.create[ParseTree](n.children.size, n) // filled from the start; k of them
    var k: Z = 0
    for (c <- n.children) {
      c match {
        case c: ParseTree.Leaf =>
          if (!c.isHidden && c.ruleName != "EOF") {
            r(k) = c
            k = k + 1
          }
        case c: ParseTree.Node =>
          val p = passThrough(c)
          if (c.ruleName == "ruleBinaryTemporalExpressionReference" && p.ruleName == "ruleEqualityExpression") {
            // HAMR's AndExpression reads the operand after 'and' as BinaryTemporalExpressionReference; without
            // temporal operators, it is the pilot's EqualityExpressionReference (a member holding the operand)
            r(k) = ParseTree.Node(IS[S32, ParseTree](ParseTree.Node(IS[S32, ParseTree](p), "ruleEqualityExpressionMember",
              s32"-1")), "ruleEqualityExpressionReference", s32"-1")
            k = k + 1
          } else {
            r(k) = p
            k = k + 1
          }
      }
    }
    if (k == r.size) {
      return r.toIS
    }
    return ops.MSZOps(r).slice(0, k).toIS
  }

  /** A TextualRepresentation's children, with a GUMBO block (HAMR's grammar reads language "GUMBO" /*{ ... }*/
    * as GUMBO) as the pilot reads it: the language, a string, and the body, a comment whose text is the source
    * from /*{ to }*/. The GUMBO itself is translated to AIR later (doc/SysmlResolver-design.md, D8). */
  def gumboAsComment(n: ParseTree.Node): ISZ[ParseTree] = {
    var r = ISZ[ParseTree]()
    var inBlock = F
    var startOpt: Option[Position] = None()
    for (c <- n.children) {
      c match {
        case c: ParseTree.Leaf if c.ruleName == "'\"GUMBO\"'" =>
          r = r :+ ParseTree.Leaf(text = c.text, ruleName = "RULE_STRING_VALUE", tipe = s32"-1", isHidden = F, posOpt = c.posOpt)
        case c: ParseTree.Leaf if c.ruleName == "'/*{'" =>
          inBlock = T
          startOpt = c.posOpt
        case c: ParseTree.Leaf if c.ruleName == "'}*/'" =>
          (startOpt, c.posOpt) match {
            case (Some(start), Some(end)) =>
              val p = start.to(end)
              val text = conversions.String.fromCis(ops.ISZOps(source).slice(p.offset, p.offset + p.length))
              r = r :+ ParseTree.Leaf(text = text, ruleName = "RULE_REGULAR_COMMENT", tipe = s32"-1", isHidden = F, posOpt = Some(p))
            case _ => error(n, "a GUMBO block without the positions of its /*{ and }*/")
          }
          inBlock = F
          startOpt = None()
        case c: ParseTree.Leaf =>
          if (!inBlock && !c.isHidden) {
            r = r :+ c
          }
        case c: ParseTree.Node =>
          if (!inBlock) {
            r = r :+ passThrough(c)
          }
      }
    }
    return r
  }

  def passThrough(n: ParseTree.Node): ParseTree = {
    if (ruleIndexOf(n) >= 0) {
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
    return if (count == 1 && only.nonEmpty) passThrough(only.get) else n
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

  /** A new element of a class; its position is set when its node closes (close). */
  def create(cls: String): Z = {
    return b.newElement(classId(cls), -1, -1)
  }

  /** Sets the position of an element that a rule created (lazily or by an action) when its node in Xtext's
    * node model closes: at the rule's end, or at the next action, which makes a new node the parent of the
    * rule's node so far (AbstractInternalAntlrParser.insertCompositeNode), so that the rule's later tokens
    * go into the new node. The span is from the rule's first token to the last token of the children read
    * (children up to last); with no tokens, where the last token read ends, with length 0. */
  def close(e: Z, children: ISZ[ParseTree], last: Z): Unit = {
    var i: Z = 0
    var firstOpt: Option[Position] = None()
    while (firstOpt.isEmpty && i <= last) {
      firstOpt = TreeBuilder.firstPos(children(i))
      i = i + 1
    }
    firstOpt match {
      case Some(f) =>
        var j = last
        var lastOpt = TreeBuilder.lastPos(children(j))
        while (lastOpt.isEmpty) {
          j = j - 1
          lastOpt = TreeBuilder.lastPos(children(j))
        }
        val l = lastOpt.get
        b.setPosition(e, f.offset, l.offset + l.length - f.offset)
      case _ => b.setPosition(e, lastEnd, 0)
    }
  }

  /** Whether a reading builds its child's rule (whose reading moves lastEnd). */
  @pure def recurses(reading: Reading, child: ParseTree): B = {
    reading.kind match {
      case ReadingKind.Call => return T
      case ReadingKind.Fragment => return T
      case ReadingKind.Assign =>
        child match {
          case _: ParseTree.Node =>
            val callee = lang.ruleList(reading.calleeIndex)
            return callee.rule.kind == RuleKind.Parser && !callee.isDatatype && reading.op != "?="
          case _ => return F
        }
      case _ => return F
    }
  }

  /** Builds the root of a file's parse tree (the entry rule's node); returns the root element or -1. */
  def buildRoot(root: ParseTree): Z = {
    root match {
      case root: ParseTree.Node =>
        for (c <- children(root)) {
          c match {
            case c: ParseTree.Node =>
              val k = ruleIndexOf(c)
              if (k >= 0) {
                val e = buildRule(c, lang.ruleList(k), -1)
                if (e >= 0 && TreeBuilder.firstPos(c).isEmpty) {
                  // no visible tokens: Xtext's root node then has the file's hidden tokens, and a node with no
                  // visible tokens spans its hidden ones (AbstractNode.getLength gives the total length)
                  b.setPosition(e, 0, source.size)
                }
                return e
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
    val children = this.children(n)
    val symbols: ISZ[Z] = for (c <- children) yield symbolId(c)
    TreeBuilder.read(r.dfa, symbols) match {
      case Either.Left(steps) =>
        var current = current0
        var open: Z = -1 // the element this rule created last, whose node is still open
        var last: Z = -1 // the last child read
        for (step <- steps) {
          step match {
            case step: Step.Act =>
              if (open >= 0) {
                close(open, children, last)
              }
              val e = create(step.action.typ)
              open = e
              step.action.featureOpt match {
                case Some(f) =>
                  if (current >= 0) {
                    addElement(value = current, feature = f, owner = e, at = n) // the current element goes into the new one's f
                  }
                case _ =>
              }
              current = e
            case step: Step.Use =>
              val child = children(step.child)
              val before = current
              current = use(n = n, r = r, current0 = current, child = child, reading = step.reading)
              if (before < 0 && current >= 0 && step.reading.kind != ReadingKind.Call) {
                open = current // created as the rule's return class
              }
              last = step.child
              if (!recurses(step.reading, child)) {
                TreeBuilder.lastPos(child) match {
                  case Some(p) => lastEnd = p.offset + p.length
                  case _ =>
                }
              }
          }
        }
        if (open >= 0) {
          close(open, children, last)
        }
        return current
      case Either.Right(i) =>
        if (i < children.size) {
          error(children(i), s"rule ${r.rule.name} cannot read ${children(i).ruleName} here (the builder does not support this yet)")
        } else {
          error(n, s"rule ${r.rule.name} cannot end after ${st"${(for (c <- children) yield c.ruleName, " ")}".render}")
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
          case child: ParseTree.Node => return buildRule(child, lang.ruleList(reading.calleeIndex), -1)
          case _ => halt("infeasible")
        }
      case ReadingKind.Fragment =>
        if (current < 0) {
          current = create(r.returnClass)
        }
        child match {
          case child: ParseTree.Node => return buildRule(child, lang.ruleList(reading.calleeIndex), current)
          case _ => halt("infeasible")
        }
      case ReadingKind.XRef =>
        if (current < 0) {
          current = create(r.returnClass)
        }
        val (off, len) = TreeBuilder.offsetLength(child)
        val spelling = TreeBuilder.tokenText(child)
        table.featureId(b.classOf(current), reading.feature) match {
          case Some(f) => b.addRef(e = current, feature = f, r = Ref.Name(spelling, Names.segments(spelling)), off = off, len = len)
          case _ => error(child, s"${table.classes(b.classOf(current)).name} has no feature ${reading.feature}")
        }
        return current
      case ReadingKind.Assign =>
        if (current < 0) {
          current = create(r.returnClass)
        }
        child match {
          case child: ParseTree.Node =>
            val callee = lang.ruleList(reading.calleeIndex)
            if (callee.rule.kind == RuleKind.Parser && !callee.isDatatype) {
              if (reading.op == "?=") {
                setValue(e = current, feature = reading.feature, v = Value.Bool(T), child = child)
              } else {
                val e = buildRule(child, callee, -1)
                if (e >= 0) {
                  addElement(value = e, feature = reading.feature, owner = current, at = child)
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
                    setValue(e = current, feature = reading.feature, v = Value.Enum(k), child = child)
                  } else {
                    error(child, s"$name is not a literal of ${table.enums(table.features(f).typ).name}")
                  }
                case _ => setValue(e = current, feature = reading.feature, v = Value.Str(name), child = child)
              }
            } else {
              assignText(current = current, reading = reading, text = Values.ofRule(reading.callee, TreeBuilder.text(child)), child = child)
            }
          case child: ParseTree.Leaf =>
            val name = child.ruleName
            if (ops.StringOps(name).startsWith("RULE_")) {
              assignText(current = current, reading = reading, text = Values.ofTerminal(ops.StringOps(name).substring(5, name.size), child.text), child = child)
            } else {
              assignText(current = current, reading = reading, text = child.text, child = child)
            }
        }
        return current
    }
  }

  /** Assigns text: ?= sets the flag; otherwise the value as the feature's kind (for an enumeration, the
    * literal the text names). */
  def assignText(current: Z, reading: Reading, text: String, child: ParseTree): Unit = {
    if (reading.op == "?=") {
      setValue(e = current, feature = reading.feature, v = Value.Bool(T), child = child)
      return
    }
    table.featureId(b.classOf(current), reading.feature) match {
      case Some(f) if table.features(f).kind == FeatureKind.Enum =>
        // a data type rule that returns an enumeration (such as EntryActionKind, of StateSubactionKind): the
        // value converter takes the text as the literal (the pilot's literals are written as they are named)
        val lits = table.enums(table.features(f).typ).literals
        val k = ops.ISZOps(lits).indexOf(text)
        if (k < lits.size) {
          setValue(e = current, feature = reading.feature, v = Value.Enum(k), child = child)
        } else {
          error(child, s"$text is not a literal of ${table.enums(table.features(f).typ).name}")
        }
      case Some(f) =>
        val v: Value = table.features(f).kind match {
          case FeatureKind.Bool => Value.Bool(text == "true")
          case FeatureKind.Int => Values.int(text)
          case FeatureKind.Real => Values.real(text)
          case _ => Value.Str(text)
        }
        setValue(e = current, feature = reading.feature, v = v, child = child)
      case _ => setValue(e = current, feature = reading.feature, v = Value.Str(text), child = child)
    }
  }

  /** Sets a value; the hooks come first, since the pilot implements some assignments of stored features in
    * code too. */
  def setValue(e: Z, feature: String, v: Value, child: ParseTree): Unit = {
    val (off, len) = TreeBuilder.offsetLength(child)
    if (hooks.setValue(b = b, owner = e, feature = feature, v = v, offset = off, length = len)) {
      return
    }
    table.featureId(b.classOf(e), feature) match {
      case Some(f) => b.addValue(e = e, feature = f, v = v, off = off, len = len)
      case _ => error(child, s"${table.classes(b.classOf(e)).name} has no feature $feature")
    }
  }

  /** Adds element value to owner's feature: attaches it for a containment, refers to it otherwise. If neither
    * the owner's class nor the hooks have the feature (the grammar and the metamodel disagree), reports it and
    * discards value. */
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
          b.addRef(e = owner, feature = f, r = Ref.Known(value), off = -1, len = -1)
        }
      case _ =>
        if (!hooks.addElement(b = b, owner = owner, feature = feature, value = value)) {
          error(at, s"${table.classes(b.classOf(owner)).name} has no feature $feature")
          b.discard(value)
        }
    }
  }
}
