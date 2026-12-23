package org.sireum.hamr.sysml.adapter

import org.sireum._
import org.sireum.hamr.codegen.common.parsers.{SourceText, Span}
import org.sireum.hamr.codegen.common.parsers.gumbo.{GumboAnnex, GumboClause, GumboClauseKind}
import org.sireum.hamr.ir._

/** Criterion 4 for the SysML adapter (`RobustParsers-requirements.md` §10): an index's GUMBO, re-read by the GUMBO
  * parser, against the GUMBO the front end's own AST holds for the same file. For each annex, paired in source order:
  * its host (the qualified name of the declaration holding it, the import's or alias's holder for one in their
  * annotations) and kind (library or subclause); its clauses by kind, id (or what a clause is named by), and owner path,
  * each exactly once; each clause's span (the AST's normalized position), descriptor, predicate spans (an invariant's,
  * assume's, guarantee's, binding's; a case's assume and guarantee), infoflow endpoints; per owner, the expressions
  * `modifies` lists; per composition, the schema's labels and component references. The AST walk enumerates every
  * container of annotations itself (definitions, usages, packages, imports, aliases, enumeration values). */
object SysmlGumboCrossCheck {

  /** a GUMBO clause as the front end's AST has it */
  case class AstClause(kind: GumboClauseKind.Type, name: Predef.String, owner: Predef.String,
                       posOpt: Option[message.Position], descriptor: scala.Option[Predef.String],
                       preds: Seq[Option[message.Position]],
                       from: Seq[Option[message.Position]], to: Seq[Option[message.Position]])

  /** what an annex holds besides its clauses: `modifies` expressions by owner, schema elements (each described, with
    * its position) by composition */
  case class AstExtras(modifies: scala.collection.immutable.Map[Predef.String, Seq[Option[message.Position]]],
                       schema: scala.collection.immutable.Map[Predef.String, Seq[(Predef.String, Option[message.Position])]])

  def desc(d: Option[String]): scala.Option[Predef.String] = if (d.isEmpty) scala.None else scala.Some(d.get.value)

  def astClauses(n: GclSymbol): (Vector[AstClause], AstExtras) = {
    val r = scala.collection.mutable.ArrayBuffer[AstClause]()
    val mods = scala.collection.mutable.LinkedHashMap[Predef.String, Seq[Option[message.Position]]]()
    val schema = scala.collection.mutable.LinkedHashMap[Predef.String, Seq[(Predef.String, Option[message.Position])]]()
    def c(kind: GumboClauseKind.Type, name: String, owner: Predef.String, posOpt: Option[message.Position],
          d: Option[String], preds: Seq[Option[message.Position]]): Unit =
      r += AstClause(kind, name.value, owner, posOpt, desc(d), preds, Nil, Nil)
    def spec(s: GclSpec, owner: Predef.String): Unit = s match {
      case a: GclAssume => c(GumboClauseKind.Assume, a.id, owner, a.posOpt, a.descriptor, Seq(a.exp.posOpt))
      case g: GclGuarantee => c(GumboClauseKind.Guarantee, g.id, owner, g.posOpt, g.descriptor, Seq(g.exp.posOpt))
      case i: GclInvariant => c(GumboClauseKind.Invariant, i.id, owner, i.posOpt, i.descriptor, Seq(i.exp.posOpt))
      case _ =>
    }
    def cas(k: GclCaseStatement, owner: Predef.String): Unit =
      c(GumboClauseKind.Case, k.id, owner, k.posOpt, k.descriptor, k.assumes.toIS.elements.map(_.posOpt) :+ k.guarantees.posOpt)
    def flow(f: InfoFlowClause, owner: Predef.String): Unit =
      r += AstClause(GumboClauseKind.InfoFlow, f.id.value, owner, f.posOpt, desc(f.descriptor), Nil,
        f.from.elements.map(_.posOpt), f.to.elements.map(_.posOpt))
    def method(m: GclMethod, owner: Predef.String): Unit =
      c(GumboClauseKind.Function, m.id, owner, m.posOpt, None(), Nil)
    def modifies(owner: Predef.String, es: ISZ[lang.ast.Exp]): Unit =
      if (es.nonEmpty) mods(owner) = mods.getOrElse(owner, Seq()) ++ es.elements.map(_.posOpt)
    def schemaElems(comp: Predef.String, es: ISZ[GclSchemaElement]): Unit = for (e <- es) e match {
      case l: GclSchemaLabel => schema(comp) = schema.getOrElse(comp, Seq()) :+ ((s"label ${l.id.value}", l.posOpt))
      case cr: GclSchemaComponentRef =>
        val lbl = if (cr.occurrenceLabelOpt.isEmpty) "" else s" @ ${cr.occurrenceLabelOpt.get.value}"
        schema(comp) = schema.getOrElse(comp, Seq()) :+
          ((s"ref ${cr.component.name.elements.map(_.value).mkString("::")}$lbl", cr.posOpt))
      case sj: GclSchemaSplitJoin => for (b <- sj.branches) schemaElems(comp, b.elements)
      case _ =>
    }
    n match {
      case l: GclLib => for (m <- l.methods) method(m, "functions")
      case s: GclSubclause =>
        for (v <- s.state) c(GumboClauseKind.StateVar, v.name, "state", v.posOpt, None(), Nil)
        for (m <- s.methods) method(m, "functions")
        for (i <- s.invariants) spec(i, "invariants")
        for (i <- s.integration.toIS; sp <- i.specs) spec(sp, "integration")
        for (i <- s.initializes.toIS) {
          modifies("initialize", i.modifies)
          for (g <- i.guarantees) spec(g, "initialize")
          for (f <- i.flows) flow(f, "initialize")
        }
        for (k <- s.compute.toIS) {
          modifies("compute", k.modifies)
          for (a <- k.assumes) spec(a, "compute")
          for (g <- k.guarantees) spec(g, "compute")
          for (cs <- k.cases) cas(cs, "compute")
          for (h <- k.handlers) {
            val port = h.port match {
              case id: lang.ast.Exp.Ident => id.id.value.value
              case e => e.string.value
            }
            c(GumboClauseKind.Handler, String(port), "compute", h.posOpt, None(), Nil)
            val o = s"compute/handle $port"
            modifies(o, h.modifies)
            for (a <- h.assumes) spec(a, o)
            for (g <- h.guarantees) spec(g, o)
            for (cs <- h.cases) cas(cs, o)
          }
          for (f <- k.flows) flow(f, "compute")
        }
        for (m <- s.monitor.toIS) {
          for (g <- m.guarantees) spec(g, "monitor")
          for (a <- m.alerts) c(GumboClauseKind.Alert, a.guaranteeId, "monitor", a.posOpt, None(), Nil)
        }
        for (cp <- s.compositions) {
          c(GumboClauseKind.Composition, cp.id, "", cp.posOpt, None(), Nil)
          val o = s"composition ${cp.id.value}"
          for (a <- cp.componentAliases) c(GumboClauseKind.ComponentAlias, a.name, o, a.posOpt, None(), Nil)
          for (a <- cp.portAliases) c(GumboClauseKind.PortAlias, a.name, o, a.posOpt, None(), Nil)
          for (a <- cp.stateVarAliases) c(GumboClauseKind.StateAlias, a.name, o, a.posOpt, None(), Nil)
          schemaElems(o, cp.schema)
          for (p <- cp.properties) {
            c(GumboClauseKind.Property, p.id, o, p.posOpt, p.descriptor, Nil)
            for (b <- p.bindings) {
              val point: Predef.String = b.point match {
                case a: GclPointAt => a.label.value
                case bf: GclPointBefore => bf.occurrence.value
                case af: GclPointAfter => af.occurrence.value
                case _: GclPointStart => "START"
                case _: GclPointEnd => "END"
                case x => x.prettyST.render.value
              }
              c(GumboClauseKind.Binding, String(point), s"Property:${p.id.value}", b.posOpt, b.descriptor, Seq(b.exp.posOpt))
            }
          }
        }
      case _ =>
    }
    (r.toVector, AstExtras(mods.toMap, schema.toMap))
  }

  /** the GUMBO annotations of `top` in source order, each with its host's qualified name and position (none at file
    * level) */
  def astAnnexes(top: SysmlAst.TopUnit): Vector[(GclSymbol, Predef.String, Option[message.Position])] = {
    val r = scala.collection.mutable.ArrayBuffer[(GclSymbol, Predef.String, Option[message.Position])]()
    def nameOf(idOpt: Option[SysmlAst.Identification]): Predef.String = idOpt match {
      case Some(i) => if (i.name.nonEmpty) i.name.get.value.value else if (i.shortName.nonEmpty) s"<${i.shortName.get.value.value}>" else ""
      case _ => ""
    }
    def q(host: Predef.String, n: Predef.String): Predef.String = if (host.isEmpty) n else s"$host::$n"
    def items(es: Seq[SysmlAst.AttrNode], host: Predef.String, hp: Option[message.Position]): Unit = for (e <- es) e match {
      case g: SysmlAst.GumboAnnotation => r += ((g.gumboNode, host, hp))
      case p: SysmlAst.Package => items(p.packageElements.elements, q(host, nameOf(p.identification)), p.posOpt)
      case d: SysmlAst.PartDefinition => items(d.bodyItems.elements, q(host, nameOf(d.identification)), d.posOpt)
      case d: SysmlAst.PortDefinition => items(d.bodyItems.elements, q(host, nameOf(d.identification)), d.posOpt)
      case d: SysmlAst.ConnectionDefinition => items(d.bodyItems.elements, q(host, nameOf(d.identification)), d.posOpt)
      case d: SysmlAst.AttributeDefinition => items(d.bodyItems.elements, q(host, nameOf(d.identification)), d.posOpt)
      case d: SysmlAst.InterfaceDefinition => items(d.bodyItems.elements, q(host, nameOf(d.identification)), d.posOpt)
      case d: SysmlAst.AllocationDefinition => items(d.bodyItems.elements, q(host, nameOf(d.identification)), d.posOpt)
      case d: SysmlAst.MetadataDefinition => items(d.bodyItems.elements, q(host, nameOf(d.identification)), d.posOpt)
      case d: SysmlAst.EnumerationDefinition =>
        val h = q(host, nameOf(d.identification))
        items(d.annotations.elements, h, d.posOpt)
        for (v <- d.enumValues) items(v.definitionBodyItems.elements, h, d.posOpt)
      case i: SysmlAst.Import => items(i.annotations.elements, host, hp)
      case a: SysmlAst.AliasMember => items(a.annotations.elements, host, hp)
      case u: SysmlAst.UsageElement =>
        items(u.commonUsageElements.definitionBodyItems.elements, q(host, nameOf(u.commonUsageElements.identification)),
          u.commonUsageElements.attr.posOpt)
      case _ =>
    }
    items(top.packageBodyElements.elements, "", None())
    r.toVector
  }

  /** the re-scan's owner path of clause `c` (as `astClauses` writes it) */
  def ownerPath(a: GumboAnnex, c: GumboClause): Predef.String = {
    if (c.owner < 0) return ""
    val o = a.clauses(c.owner)
    o.kind match {
      case GumboClauseKind.Section => o.key.value
      case GumboClauseKind.Handler => s"compute/handle ${o.name.value}"
      case GumboClauseKind.Composition => s"composition ${o.name.value}"
      case GumboClauseKind.Schema => ownerPath(a, o)
      case _ => s"${o.kind}:${o.name.value}"
    }
  }

  /** the kinds compared clause by clause (schema elements are compared as a list per composition, `modifies` as the
    * expressions per owner) */
  val compared: scala.collection.immutable.Set[GumboClauseKind.Type] = scala.collection.immutable.Set(
    GumboClauseKind.StateVar, GumboClauseKind.Function, GumboClauseKind.Invariant, GumboClauseKind.Assume,
    GumboClauseKind.Guarantee, GumboClauseKind.Case, GumboClauseKind.Handler, GumboClauseKind.InfoFlow,
    GumboClauseKind.Alert, GumboClauseKind.Composition, GumboClauseKind.ComponentAlias, GumboClauseKind.PortAlias,
    GumboClauseKind.StateAlias, GumboClauseKind.Property, GumboClauseKind.Binding)

  /** `sp` without the whitespace at its ends */
  def trim(src: SourceText, sp: Span): Span = {
    def ws(o: Z): Boolean = { val c = src.cis(o).value; c == ' ' || c == '\t' || c == '\n' || c == '\r' }
    var b = sp.offset
    var e = sp.end
    while (b < e && ws(b)) b = b + 1
    while (e > b && ws(e - 1)) e = e - 1
    Span(b, e - b)
  }

  /** whether `rescan` is `ast` and the `;` token right after it */
  def endsWithSemi(src: SourceText, toks: SysmlTokens, ast: Span, rescan: Span): Boolean = {
    val k = toks.firstAtOrAfter(ast.end)
    k < toks.size && rescan.offset == ast.offset && src.text(toks.span(k)) == String(";") && toks.ends(k) == rescan.end
  }

  def abbrev(s: String): Predef.String = {
    val t = s.value.replace("\n", "⏎")
    if (t.length <= 60) t else t.substring(0, 28) + " … " + t.substring(t.length - 28)
  }

  /** Compares `ix` with `top` (the AST it was built from): `diffs(category, detail)` for each difference,
    * `counts(category, n)` for what agrees. */
  def check(ix: SysmlIndex, top: SysmlAst.TopUnit, diffs: (Predef.String, Predef.String) => Unit,
            counts: (Predef.String, Int) => Unit): Unit = {
    val src = ix.source
    val toks = ix.tokens
    def norm(p: message.Position): (Span, Boolean) = {
      val (sp, ok, _) = SysmlIndex.normalize(src, toks, p)
      (sp, ok.value)
    }
    val asts = astAnnexes(top)
    val annexSyms = ix.symbols.elements.filter(_.isAnnex)
    if (asts.size != annexSyms.size) diffs("annex count", s"AST ${asts.size}, index ${annexSyms.size}")
    for (((g, host, hostPos), s) <- asts.zip(annexSyms)) {
      val hostIx = if (s.owner < 0) "" else ix.symbols(s.owner).qualifiedName.value
      if (hostIx != host) diffs("annex host", s"AST '$host', index '$hostIx'") else counts("annex hosts equal", 1)
      // (the host by where it is, not only by name; the annex's own qualified name)
      (hostPos, (s.owner >= 0).value) match {
        case (Some(hp), true) =>
          val (hs, ok) = norm(hp)
          if (!ok || hs != ix.symbols(s.owner).span) diffs("annex host position", s"$host: AST ${src.pos(hs)}, index ${src.pos(ix.symbols(s.owner).span)}")
          else counts("annex host positions equal", 1)
        case (None(), false) =>
        case _ => diffs("annex host position", s"$host: AST ${hostPos.nonEmpty}, index owner ${s.owner}")
      }
      val qn = if (host.isEmpty) "GUMBO" else s"$host::GUMBO"
      if (s.qualifiedName.value != qn || s.name.value != "GUMBO") diffs("annex qualified name", s"AST host '$host', index '${s.qualifiedName}' ('${s.name}')")
      else counts("annex qualified names equal", 1)
      val isLib = g.isInstanceOf[GclLib]
      if (isLib != (s.kind == SysmlSymbolKind.GumboLibrary)) diffs("annex kind", s"${s.qualifiedName}: AST library $isLib")
      ix.gumboOf(s.id) match {
        case Some(a) =>
          if (a.isLibrary.value != isLib) diffs("annex kind", s"${s.qualifiedName}: re-scan library ${a.isLibrary}")
          val (ast, extras) = astClauses(g)
          clauses(src, toks, a, ast, norm, diffs, counts)
          extrasCheck(src, toks, a, extras, norm, diffs, counts)
        case _ => diffs("annex not re-scanned", s.qualifiedName.value)
      }
    }
  }

  /** the R2U2 temporal operators of the pinned grammar (`ruleTemporalUnaryOperator`, `ruleTemporalBinaryOperator`),
    * each followed by its interval `[` lo `,` hi `]` */
  val temporalOps: scala.collection.immutable.Set[Predef.String] = scala.collection.immutable.Set(
    "Future", "Eventually", "Globally", "Always", "Once", "Historically", "Until", "Release", "Since", "Trigger")

  /** the texts of the default-channel tokens from `b` to `e`, regular comments left out */
  def tokTexts(src: SourceText, toks: SysmlTokens, b: Z, e: Z): Vector[Predef.String] = {
    val r = scala.collection.mutable.ArrayBuffer[Predef.String]()
    var k = toks.firstAtOrAfter(b)
    while (k < toks.size && toks.ends(k) <= e) {
      if (toks.kinds(k) != SysmlTokenKind.RegularComment) r += src.text(toks.span(k)).value
      k = k + 1
    }
    r.toVector
  }

  /** the default-channel tokens from `b` to `e` with their spans, regular comments left out */
  def tokSpans(src: SourceText, toks: SysmlTokens, b: Z, e: Z): Vector[(Predef.String, Span)] = {
    val r = scala.collection.mutable.ArrayBuffer[(Predef.String, Span)]()
    var k = toks.firstAtOrAfter(b)
    while (k < toks.size && toks.ends(k) <= e) {
      if (toks.kinds(k) != SysmlTokenKind.RegularComment) r += ((src.text(toks.span(k)).value, toks.span(k)))
      k = k + 1
    }
    r.toVector
  }

  /** The expressions of the clause at `clause` (the AST's normalized span, or the re-scan's for `modifies`), from its
    * delimiters alone (Codex p5c #1): `… : e ;` (an invariant, assume, guarantee, or binding: after its first `:` at
    * bracket depth 0, through the token before its last `;`), `case … : (assume e1 ;)? guarantee e2 ;`, and
    * `modifies e1, …, en ;` (split at the commas at depth 0). `Left` says why the clause does not have that shape. */
  def clauseExprs(src: SourceText, toks: SysmlTokens, kind: GumboClauseKind.Type, clause: Span): scala.util.Either[Predef.String, Vector[Span]] = {
    val ts = tokSpans(src, toks, clause.offset, clause.end)
    if (ts.isEmpty || ts.last._1 != ";" || ts.last._2.end != clause.end) return scala.util.Left("does not end with its ';'")
    val open = scala.collection.immutable.Set("(", "[", "{")
    val close = scala.collection.immutable.Set(")", "]", "}")
    val depth = ts.scanLeft(0)((d, t) => if (open.contains(t._1)) d + 1 else if (close.contains(t._1)) d - 1 else d)
    // (`depth(i)`: the depth before token i)
    def at0(i: Int): Boolean = depth(i) == 0
    def range(a: Int, b: Int): scala.util.Either[Predef.String, Span] =
      if (a >= b) scala.util.Left("an empty expression") else scala.util.Right(Span(ts(a)._2.offset, ts(b - 1)._2.end - ts(a)._2.offset))
    val last = ts.size - 1
    if (kind == GumboClauseKind.Modifies) {
      if (ts.head._1 != "modifies") return scala.util.Left("does not start with 'modifies'")
      val cuts = (1 until last).filter(i => at0(i) && (ts(i)._1 == "," || ts(i)._1 == ";"))
      if (cuts.exists(i => ts(i)._1 == ";")) return scala.util.Left("a ';' inside")
      val bounds = (0 +: cuts) :+ last
      val es = bounds.sliding(2).map(w => range(w(0) + 1, w(1))).toVector
      return es.collectFirst { case scala.util.Left(m) => scala.util.Left(m) }.getOrElse(scala.util.Right(es.collect { case scala.util.Right(x) => x }))
    }
    val colon = (0 until last).find(i => at0(i) && ts(i)._1 == ":")
    if (colon.isEmpty) return scala.util.Left("no ':'")
    val c = colon.get
    if (kind == GumboClauseKind.Case) {
      val hasAssume = c + 1 < last && ts(c + 1)._1 == "assume"
      val g0 = if (hasAssume) (c + 2 until last).find(i => at0(i) && ts(i)._1 == ";").map(_ + 1) else scala.Some(c + 1)
      if (g0.isEmpty || g0.get >= last || ts(g0.get)._1 != "guarantee") return scala.util.Left("no 'guarantee' after its ':' (or assume)")
      val es = (if (hasAssume) Vector(range(c + 2, g0.get - 1)) else Vector()) :+ range(g0.get + 1, last)
      return es.collectFirst { case scala.util.Left(m) => scala.util.Left(m) }.getOrElse(scala.util.Right(es.collect { case scala.util.Right(x) => x }))
    }
    range(c + 1, last).map(x => Vector(x))
  }

  /** Why the re-scan's expression `rp` is right, checked against the source alone: it starts and ends at token
    * boundaries, its brackets balance, and the token after it ends the expression (`;`, or `,` between `modifies`
    * expressions). `None` if it holds, else what fails. */
  def rescanExprFault(src: SourceText, toks: SysmlTokens, rp: Span): scala.Option[Predef.String] = {
    if (rp.length <= 0) return scala.Some("empty")
    if (toks.indexAt(rp.offset) < 0 || toks.endsAt(rp.end) < 0) return scala.Some("not at token boundaries")
    // the bracket depth after each token: never below 0, 0 at the end
    val depths = tokTexts(src, toks, rp.offset, rp.end).scanLeft(0)((d, t) =>
      if (t == "(" || t == "[" || t == "{") d + 1 else if (t == ")" || t == "]" || t == "}") d - 1 else d)
    if (depths.exists(_ < 0)) return scala.Some("a bracket closed that it did not open")
    if (depths.last != 0) return scala.Some("an unclosed bracket")
    val k = toks.firstAtOrAfter(rp.end)
    val next = if (k < toks.size) src.text(toks.span(k)).value else "<end>"
    if (next != ";" && next != ",") return scala.Some(s"followed by '$next'")
    scala.None
  }

  /** Compares the AST's expression position `ap` with the re-scan's expression span `rp`. The front end positions an
    * expression imprecisely (hamr/sysml's `SysMLAstBuilder`): it leaves out the parentheses at an expression's ends
    * (`(a) & (b)` is at `a) & (b`), a leading unary minus (`-128` is at `128`), the head of a feature chain
    * (`ra#(0).g == x` is at `g == x`), positions an `if c ? a else b` operand at its last operand's literal or none at
    * all, and an R2U2 temporal expression (`Globally[0,3] e`, `a Release[0,5] b`) at its operator's keyword. Those are counted as allowances, each only when the re-scan's span is right by `rescanExprFault`, the
    * AST's span normalizes and lies within it, and the text outside it is that construct's; any other difference is a
    * diff. */
  def predicate(src: SourceText, toks: SysmlTokens, what: Predef.String, key: Predef.String,
                ap: Option[message.Position], rp: Span, norm: message.Position => (Span, Boolean),
                diffs: (Predef.String, Predef.String) => Unit, counts: (Predef.String, Int) => Unit): Unit = {
    rescanExprFault(src, toks, rp) match {
      case scala.Some(f) => diffs(s"$what: re-scan span not an expression", s"$key: $f: ${src.pos(rp)} '${abbrev(src.text(rp))}'"); return
      case _ =>
    }
    val all = tokTexts(src, toks, rp.offset, rp.end)
    ap match {
      case Some(p) =>
        val (sp, ok) = norm(p)
        val shown = s"$key: AST ${src.pos(sp)} '${abbrev(src.text(sp))}', re-scan ${src.pos(rp)} '${abbrev(src.text(rp))}'"
        if (!ok) { diffs(s"$what: AST position does not normalize", shown); return }
        if (sp == rp) { counts(s"$what equal", 1); return }
        if (sp.offset < rp.offset || sp.end > rp.end) { diffs(s"$what differs (AST span outside the re-scan's)", shown); return }
        val pre = tokTexts(src, toks, rp.offset, sp.offset)
        val post = tokTexts(src, toks, sp.end, rp.end)
        val paren = (t: Predef.String) => t == "(" || t == ")"
        val pre1 = pre.dropWhile(paren)
        val opTok = toks.indexAt(sp.offset)
        val category: scala.Option[Predef.String] =
          if (opTok >= 0 && toks.ends(opTok) == sp.end && temporalOps.contains(src.text(sp).value) &&
            opTok + 1 < toks.size && src.text(toks.span(opTok + 1)) == String("["))
            scala.Some("a temporal expression positioned at its operator")
          else if (!post.forall(paren)) {
            if (all.contains("if")) scala.Some("an if-expression positioned at an operand") else scala.None
          }
          else if (pre1.isEmpty) scala.Some("the parentheses at its ends left out")
          else if (pre1.forall(t => t == "-" || paren(t))) scala.Some("a leading unary minus left out")
          else if (pre1.last == "." && !pre1.contains("if")) scala.Some("a feature chain's head left out")
          else if (all.contains("if")) scala.Some("an if-expression positioned at an operand")
          else scala.None
        category match {
          case scala.Some(cat) => counts(s"$what within the re-scan's, AST imprecise: $cat", 1)
          case _ => diffs(s"$what differs", shown)
        }
      case _ =>
        if (all.dropWhile(t => t == "(").headOption.contains("if")) counts(s"$what without an AST position (an if-expression)", 1)
        else diffs(s"$what without an AST position", s"$key")
    }
  }

  def clauses(src: SourceText, toks: SysmlTokens, a: GumboAnnex, ast: Vector[AstClause],
              norm: message.Position => (Span, Boolean),
              diffs: (Predef.String, Predef.String) => Unit, counts: (Predef.String, Int) => Unit): Unit = {
    val rescan = a.clauses.elements.filter(c => compared.contains(c.kind))
    val byKey = rescan.groupBy(c => (c.kind, c.key.value, ownerPath(a, c)))
    val astKeys = ast.groupBy(c => (c.kind, c.name, c.owner))
    for ((k, cs) <- astKeys) {
      val rs = byKey.getOrElse(k, Vector())
      if (rs.size != cs.size) diffs("count", s"$k: AST ${cs.size}, re-scan ${rs.size}")
    }
    for ((k, rs) <- byKey if !astKeys.contains(k)) diffs("count", s"$k: AST 0, re-scan ${rs.size}")
    for ((k, cs) <- astKeys; rs = byKey.getOrElse(k, Vector()) if rs.size == cs.size; (c, r) <- cs.zip(rs)) {
      counts("clauses compared", 1)
      c.posOpt match {
        case Some(p) =>
          val (sp, ok) = norm(p)
          if (!ok) diffs(s"${c.kind} position does not normalize", s"$k")
          else if (sp == r.span) counts(s"${c.kind} span equal", 1)
          else if (c.kind == GumboClauseKind.Function && endsWithSemi(src, toks, sp, r.span))
            counts("Function span equal but for its ';' (the AST's function is ruleSlangDefDef, without ruleFuncSpec's ';')", 1)
          else diffs(s"${c.kind} span differs", s"$k: AST ${src.pos(sp)} '${abbrev(src.text(sp))}', re-scan ${src.pos(r.span)} '${abbrev(src.text(r.span))}'")
        case _ => diffs(s"${c.kind} without position", s"$k")
      }
      val rd: scala.Option[Predef.String] = r.descriptorSpanOpt match {
        case Some(d) => val t = src.text(d).value; scala.Some(t.substring(1, t.length - 1))
        case _ => scala.None
      }
      if (rd != c.descriptor) diffs(s"${c.kind} descriptor differs", s"$k: AST ${c.descriptor}, re-scan $rd")
      else if (rd.nonEmpty) counts("descriptors equal", 1)
      // predicates: the re-scan's opaque expression spans (without the whitespace at their ends) against the AST's
      if (c.preds.nonEmpty) {
        val rps = r.exprs.elements.map(e => trim(src, e)).toVector
        val clauseSpan: scala.Option[Span] = c.posOpt match {
          case Some(p) => val (sp, ok) = norm(p); if (ok) scala.Some(sp) else scala.None
          case _ => scala.None
        }
        val expected = clauseSpan.map(cs => clauseExprs(src, toks, c.kind, cs))
        if (rps.size != c.preds.size) diffs(s"${c.kind} predicate count", s"$k: AST ${c.preds.size}, re-scan ${rps.size}")
        else expected match {
          case scala.Some(scala.util.Left(why)) => diffs(s"${c.kind} clause not of its shape", s"$k: $why")
          case scala.Some(scala.util.Right(es)) if es != rps =>
            diffs(s"${c.kind} predicate is not the clause's expression", s"$k: from its delimiters ${es.map(e => abbrev(src.text(e)))}, re-scan ${rps.map(e => abbrev(src.text(e)))}")
          case scala.Some(scala.util.Right(_)) =>
            counts("predicates the clause's delimiters give", rps.size)
            for ((ap, rp) <- c.preds.zip(rps)) predicate(src, toks, s"${c.kind} predicate", s"$k", ap, rp, norm, diffs, counts)
          case _ => diffs(s"${c.kind} predicate without a clause span", s"$k")
        }
      }
      if (c.kind == GumboClauseKind.InfoFlow) {
        for ((as, rs2) <- Seq((c.from, r.fromEnds.elements.map(_._2)), (c.to, r.toEnds.elements.map(_._2)))) {
          if (as.size != rs2.size) diffs("infoflow endpoint count", s"$k")
          else for ((ap, rsp) <- as.zip(rs2)) ap match {
            case Some(p) =>
              val (sp, _) = norm(p)
              if (sp == rsp) counts("infoflow endpoints equal", 1) else diffs("infoflow endpoint differs", s"$k: AST ${src.pos(sp)}, re-scan ${src.pos(rsp)}")
            case _ => diffs("infoflow endpoint without position", s"$k")
          }
        }
      }
    }
  }

  def extrasCheck(src: SourceText, toks: SysmlTokens, a: GumboAnnex, extras: AstExtras,
                  norm: message.Position => (Span, Boolean),
                  diffs: (Predef.String, Predef.String) => Unit, counts: (Predef.String, Int) => Unit): Unit = {
    // `modifies`: the expressions per owner
    val rmodClauses = a.clauses.elements.filter(_.kind == GumboClauseKind.Modifies)
    for (m <- rmodClauses) clauseExprs(src, toks, GumboClauseKind.Modifies, m.span) match {
      case scala.util.Right(es) if es == m.exprs.elements.map(e => trim(src, e)).toVector => counts("modifies expressions the clause's delimiters give", es.size)
      case scala.util.Right(es) => diffs("modifies expression is not the clause's", s"${ownerPath(a, m)}: from its delimiters ${es.map(e => abbrev(src.text(e)))}")
      case scala.util.Left(why) => diffs("modifies clause not of its shape", s"${ownerPath(a, m)}: $why")
    }
    val rmods = rmodClauses.groupBy(c => ownerPath(a, c))
      .map(p => (p._1, p._2.flatMap(_.exprs.elements.map(e => trim(src, e)))))
    for (o <- (rmods.keySet ++ extras.modifies.keySet).toSeq.sorted) {
      val as = extras.modifies.getOrElse(o, Seq())
      val rs = rmods.getOrElse(o, Seq())
      if (as.size != rs.size) diffs("modifies count", s"$o: AST ${as.size}, re-scan ${rs.size}")
      else for ((ap, rp) <- as.zip(rs)) predicate(src, toks, "modifies expression", o, ap, rp, norm, diffs, counts)
    }
    // schema elements: per composition, in order
    val rschemaCs = a.clauses.elements.filter(c => c.kind == GumboClauseKind.SchemaLabel || c.kind == GumboClauseKind.SchemaRef)
    def described(c: GumboClause): Predef.String =
      if (c.kind == GumboClauseKind.SchemaLabel) s"label ${c.name.value}"
      else {
        val lbl = if (c.refs.size > 1) s" @ ${c.refs(1)._1.value}" else ""
        s"ref ${c.name.value}$lbl"
      }
    val rschema = rschemaCs.groupBy(c => ownerPath(a, c))
    for (o <- (rschema.keySet ++ extras.schema.keySet).toSeq.sorted) {
      val as = extras.schema.getOrElse(o, Seq())
      val rs = rschema.getOrElse(o, Vector())
      if (as.map(_._1) != rs.map(described)) diffs("schema elements differ", s"$o: AST ${as.map(_._1).mkString(", ")}; re-scan ${rs.map(described).mkString(", ")}")
      else {
        counts("schema elements equal", as.size)
        for (((d, ap), r) <- as.zip(rs)) ap match {
          case Some(p) =>
            val (sp, ok) = norm(p)
            if (ok && sp == r.span) {
              counts("schema element spans equal", 1)
              // (its name and references, from the element's own tokens (Codex p5d #5): `label l`, `c`, `c @ l`)
              val ts = tokSpans(src, toks, sp.offset, sp.end)
              val expected: scala.Option[(Span, Seq[(Predef.String, Span)])] = ts.map(_._1) match {
                case Vector("label", _) => scala.Some((ts(1)._2, Seq()))
                case Vector(c) => scala.Some((ts(0)._2, Seq((c, ts(0)._2))))
                case Vector(c, "@", l) => scala.Some((ts(0)._2, Seq((c, ts(0)._2), (l, ts(2)._2))))
                case _ => scala.None
              }
              val got = (r.nameSpan, r.refs.elements.map(x => (x._1.value, x._2)))
              if (!expected.contains(got)) diffs("schema element name or references differ", s"$o $d: from its tokens $expected, re-scan $got")
              else counts("schema element names and references equal", 1)
            }
            else diffs("schema element span differs", s"$o $d: AST ${src.pos(sp)} '${abbrev(src.text(sp))}', re-scan ${src.pos(r.span)} '${abbrev(src.text(r.span))}'")
          case _ => diffs("schema element without position", s"$o $d")
        }
      }
    }
  }
}
