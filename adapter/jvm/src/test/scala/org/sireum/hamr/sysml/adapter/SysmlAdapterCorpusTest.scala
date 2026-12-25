package org.sireum.hamr.sysml.adapter

import org.sireum._
import org.sireum.hamr.codegen.common.parsers.{SourceText, Span}
import org.sireum.hamr.codegen.common.parsers.gumbo.{GumboAnnex, GumboClause, GumboClauseKind}
import org.sireum.hamr.ir._
import org.sireum.message.Reporter
import org.sireum.test.TestSuite

/** The SysML adapter over the corpus (`RobustParsers-requirements.md` §7.11 and §10 criteria 2, 4, and 9 for it;
  * `RobustParsers-phase5-plan.md` step 8). Corpora: every `.sysml` file of hamr/codegen's test resources (INSPECTA-models
  * included), which hamr/sysml must accept and the adapter index with no anomaly and no GUMBO error; and, reported only,
  * those of hamr/sysml's front-end test resources (the OMG examples and the standard library among them, much of it
  * beyond the subset hamr/sysml reads). Criterion 2 on the AST: files accepted, declarations indexed, GUMBO annexes
  * re-scanned, AST nodes without positions. Criterion 4: each annex's re-scan holds exactly the GUMBO clauses the front
  * end's AST holds (kind, id, owner), each spanning what the AST's normalized position spans, with the same descriptor,
  * infoflow endpoints, and handler port. Criterion 9: the adapter's time (lexing, normalization, index, re-scan),
  * measured apart from the front end's, and its growth on generated files. */
class SysmlAdapterCorpusTest extends TestSuite {

  type SMap[K, V] = scala.collection.immutable.Map[K, V]

  /** the hamr/sysml checkout (this file is `adapter/jvm/src/test/scala/org/sireum/hamr/sysml/adapter/…`) */
  val sysmlHome: Os.Path = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up

  val codegenResources: Os.Path = sysmlHome.up / "codegen" / "jvm" / "src" / "test" / "resources"

  val frontendResources: Os.Path = sysmlHome / "frontend" / "jvm" / "src" / "test" / "resources"

  /** the `.sysml` files under `root` (symbolic links followed, each directory once), sorted */
  def walk(root: Os.Path): Vector[Os.Path] = {
    val skip = scala.collection.immutable.Set(".git", "target", "out")
    val seen = scala.collection.mutable.HashSet[Predef.String]()
    val r = scala.collection.mutable.ArrayBuffer[Os.Path]()
    def rec(d: java.io.File): Unit = if (seen.add(d.getCanonicalPath)) {
      val es = d.listFiles()
      if (es != null) for (e <- es.sortBy(_.getName)) {
        if (e.isDirectory) {
          if (!skip.contains(e.getName)) rec(e)
        } else if (e.getName.endsWith(".sysml")) r += Os.path(e.getPath)
      }
    }
    if (root.exists) rec(new java.io.File(root.value.value))
    r.toVector
  }

  // ---------------------------------------------------------------------------------------- the AST's GUMBO clauses

  /** a GUMBO clause as the front end's AST has it: kind, id (or what it names), owner path, position, descriptor,
    * infoflow endpoints */
  case class AstClause(kind: GumboClauseKind.Type, name: Predef.String, owner: Predef.String,
                       posOpt: Option[message.Position], descriptor: scala.Option[Predef.String],
                       from: Seq[Option[message.Position]], to: Seq[Option[message.Position]])

  def desc(d: Option[String]): scala.Option[Predef.String] = if (d.isEmpty) scala.None else scala.Some(d.get.value)

  def astClauses(n: GclSymbol): Vector[AstClause] = {
    val r = scala.collection.mutable.ArrayBuffer[AstClause]()
    def spec(s: GclSpec, owner: Predef.String): Unit = s match {
      case a: GclAssume => r += AstClause(GumboClauseKind.Assume, a.id.value, owner, a.posOpt, desc(a.descriptor), Nil, Nil)
      case g: GclGuarantee => r += AstClause(GumboClauseKind.Guarantee, g.id.value, owner, g.posOpt, desc(g.descriptor), Nil, Nil)
      case i: GclInvariant => r += AstClause(GumboClauseKind.Invariant, i.id.value, owner, i.posOpt, desc(i.descriptor), Nil, Nil)
      case _ =>
    }
    def cas(c: GclCaseStatement, owner: Predef.String): Unit =
      r += AstClause(GumboClauseKind.Case, c.id.value, owner, c.posOpt, desc(c.descriptor), Nil, Nil)
    def flow(f: InfoFlowClause, owner: Predef.String): Unit =
      r += AstClause(GumboClauseKind.InfoFlow, f.id.value, owner, f.posOpt, desc(f.descriptor),
        f.from.elements.map(_.posOpt), f.to.elements.map(_.posOpt))
    def method(m: GclMethod, owner: Predef.String): Unit =
      r += AstClause(GumboClauseKind.Function, m.id.value, owner, m.posOpt, scala.None, Nil, Nil)
    n match {
      case l: GclLib => for (m <- l.methods) method(m, "functions")
      case s: GclSubclause =>
        for (v <- s.state) r += AstClause(GumboClauseKind.StateVar, v.name.value, "state", v.posOpt, scala.None, Nil, Nil)
        for (m <- s.methods) method(m, "functions")
        for (i <- s.invariants) spec(i, "invariants")
        for (i <- s.integration.toIS; sp <- i.specs) spec(sp, "integration")
        for (i <- s.initializes.toIS) {
          for (g <- i.guarantees) spec(g, "initialize")
          for (f <- i.flows) flow(f, "initialize")
        }
        for (c <- s.compute.toIS) {
          for (a <- c.assumes) spec(a, "compute")
          for (g <- c.guarantees) spec(g, "compute")
          for (k <- c.cases) cas(k, "compute")
          for (h <- c.handlers) {
            val port = h.port match {
              case id: lang.ast.Exp.Ident => id.id.value.value
              case e => e.string.value
            }
            r += AstClause(GumboClauseKind.Handler, port, "compute", h.posOpt, scala.None, Nil, Nil)
            val o = s"compute/handle $port"
            for (a <- h.assumes) spec(a, o)
            for (g <- h.guarantees) spec(g, o)
            for (k <- h.cases) cas(k, o)
          }
          for (f <- c.flows) flow(f, "compute")
        }
        for (m <- s.monitor.toIS) {
          for (g <- m.guarantees) spec(g, "monitor")
          for (a <- m.alerts) r += AstClause(GumboClauseKind.Alert, a.guaranteeId.value, "monitor", a.posOpt, scala.None, Nil, Nil)
        }
        for (c <- s.compositions) {
          r += AstClause(GumboClauseKind.Composition, c.id.value, "", c.posOpt, scala.None, Nil, Nil)
          val o = s"composition ${c.id.value}"
          for (a <- c.componentAliases) r += AstClause(GumboClauseKind.ComponentAlias, a.name.value, o, a.posOpt, scala.None, Nil, Nil)
          for (a <- c.portAliases) r += AstClause(GumboClauseKind.PortAlias, a.name.value, o, a.posOpt, scala.None, Nil, Nil)
          for (a <- c.stateVarAliases) r += AstClause(GumboClauseKind.StateAlias, a.name.value, o, a.posOpt, scala.None, Nil, Nil)
          for (p <- c.properties) {
            r += AstClause(GumboClauseKind.Property, p.id.value, o, p.posOpt, desc(p.descriptor), Nil, Nil)
          }
        }
      case _ =>
    }
    r.toVector
  }

  /** the GUMBO annotations of `top`, in source order */
  def astAnnexes(top: SysmlAst.TopUnit): Vector[GclSymbol] = {
    val r = scala.collection.mutable.ArrayBuffer[GclSymbol]()
    def items(es: Seq[SysmlAst.AttrNode]): Unit = for (e <- es) e match {
      case g: SysmlAst.GumboAnnotation => r += g.gumboNode
      case p: SysmlAst.Package => items(p.packageElements.elements)
      case d: SysmlAst.PartDefinition => items(d.bodyItems.elements)
      case d: SysmlAst.PortDefinition => items(d.bodyItems.elements)
      case d: SysmlAst.ConnectionDefinition => items(d.bodyItems.elements)
      case d: SysmlAst.AttributeDefinition => items(d.bodyItems.elements)
      case d: SysmlAst.InterfaceDefinition => items(d.bodyItems.elements)
      case d: SysmlAst.AllocationDefinition => items(d.bodyItems.elements)
      case d: SysmlAst.MetadataDefinition => items(d.bodyItems.elements)
      case d: SysmlAst.EnumerationDefinition => items(d.annotations.elements)
      case u: SysmlAst.UsageElement => items(u.commonUsageElements.definitionBodyItems.elements)
      case _ =>
    }
    items(top.packageBodyElements.elements)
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
      case _ => s"${o.kind}:${o.name.value}"
    }
  }

  /** the kinds the AST compares (schema elements and bindings have no id the AST keeps; `modifies` none at all) */
  val compared: scala.collection.immutable.Set[GumboClauseKind.Type] = scala.collection.immutable.Set(
    GumboClauseKind.StateVar, GumboClauseKind.Function, GumboClauseKind.Invariant, GumboClauseKind.Assume,
    GumboClauseKind.Guarantee, GumboClauseKind.Case, GumboClauseKind.Handler, GumboClauseKind.InfoFlow,
    GumboClauseKind.Alert, GumboClauseKind.Composition, GumboClauseKind.ComponentAlias, GumboClauseKind.PortAlias,
    GumboClauseKind.StateAlias, GumboClauseKind.Property)

  /** the differences between annex `a` (re-scanned) and the AST's clauses of the same annex, by category */
  def crossCheck(src: SourceText, toks: SysmlTokens, a: GumboAnnex, ast: Vector[AstClause],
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
      counts(s"clauses compared", 1)
      c.posOpt match {
        case Some(p) =>
          val (sp, ok, why) = SysmlIndex.normalize(src, toks, p)
          if (!ok) diffs(s"${c.kind} position does not normalize", s"$k: $why")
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
      if (c.kind == GumboClauseKind.InfoFlow) {
        val ends = (c.from, r.fromEnds.elements.map(_._2)) :: (c.to, r.toEnds.elements.map(_._2)) :: Nil
        for ((as, rs2) <- ends) {
          if (as.size != rs2.size) diffs("infoflow endpoint count", s"$k")
          else for ((ap, rsp) <- as.zip(rs2)) ap match {
            case Some(p) =>
              val (sp, _, _) = SysmlIndex.normalize(src, toks, p)
              if (sp == rsp) counts("infoflow endpoints equal", 1) else diffs("infoflow endpoint differs", s"$k: AST ${src.pos(sp)}, re-scan ${src.pos(rsp)}")
            case _ => diffs("infoflow endpoint without position", s"$k")
          }
        }
      }
    }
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

  // ---------------------------------------------------------------------------------------------------- the run

  case class FileResult(path: Os.Path, accepted: Boolean, firstError: Predef.String, index: scala.Option[SysmlIndex],
                        frontNanos: Long, adapterNanos: Long, diffs: Vector[(Predef.String, Predef.String)],
                        counts: SMap[Predef.String, Int])

  def run(f: Os.Path): FileResult = {
    val text = f.read
    val uri = Some(f.toUri)
    val t0 = System.nanoTime
    val (topOpt, msgs) = SysmlFrontEnd_Ext.parse(uri, text)
    val t1 = System.nanoTime
    topOpt match {
      case Some(top) =>
        val reporter = Reporter.create
        val t2 = System.nanoTime
        val ix = SysmlIndex.build(SourceText.create(uri, text), top, reporter)
        val t3 = System.nanoTime
        val diffs = scala.collection.mutable.ArrayBuffer[(Predef.String, Predef.String)]()
        val counts = scala.collection.mutable.HashMap[Predef.String, Int]()
        val asts = astAnnexes(top)
        val annexSyms = ix.symbols.elements.filter(_.isAnnex)
        if (asts.size != annexSyms.size) diffs += (("annex count", s"AST ${asts.size}, index ${annexSyms.size}"))
        for ((g, s) <- asts.zip(annexSyms)) ix.gumboOf(s.id) match {
          case Some(a) => crossCheck(ix.source, ix.tokens, a, astClauses(g), (c, d) => diffs += ((c, d)),
            (c, n) => counts(c) = counts.getOrElse(c, 0) + n)
          case _ => diffs += (("annex not re-scanned", s.qualifiedName.value))
        }
        for (m <- reporter.messages) diffs += (("GUMBO re-scan message", m.toString))
        FileResult(f, accepted = true, "", scala.Some(ix), t1 - t0, t3 - t2, diffs.toVector, counts.toMap)
      case _ =>
        val e = msgs.elements.find(_.isError).map(_.toString).getOrElse("(no error message)")
        FileResult(f, accepted = false, e, scala.None, t1 - t0, 0L, Vector(), scala.collection.immutable.Map())
    }
  }

  def report(name: Predef.String, root: Os.Path, rs: Vector[FileResult]): Unit = {
    val acc = rs.filter(_.accepted)
    val ixs = acc.flatMap(_.index)
    println(s"[sysmlcorpus] $name: ${rs.size} files under $root; accepted ${acc.size}; rejected ${rs.size - acc.size}")
    for (r <- rs if !r.accepted) println(s"[sysmlcorpus]   rejected ${root.relativize(r.path)}: ${r.firstError.take(200)}")
    val kinds = ixs.flatMap(_.symbols.elements).groupBy(_.kind.name.value).map(p => s"${p._1} ${p._2.size}").toVector.sorted
    println(s"[sysmlcorpus]   declarations indexed ${ixs.map(_.symbols.size.toInt).sum}: ${kinds.mkString(", ")}")
    println(s"[sysmlcorpus]   AST nodes met ${ixs.map(_.nodes.toInt).sum}, without position ${ixs.map(_.nodesWithoutPosition.toInt).sum}, not indexed (comments, imports, aliases, …) ${ixs.map(_.others.toInt).sum}")
    val annexes = ixs.flatMap(_.gumbo.elements.map(_._2))
    val ck = annexes.flatMap(_.clauses.elements).groupBy(_.kind.name.value).map(p => s"${p._1} ${p._2.size}").toVector.sorted
    println(s"[sysmlcorpus]   GUMBO annexes re-scanned ${annexes.size} (libraries ${annexes.count(_.isLibrary)}), files with GUMBO ${ixs.count(_.gumbo.nonEmpty)}; clauses ${annexes.map(_.clauses.size.toInt).sum}: ${ck.mkString(", ")}")
    println(s"[sysmlcorpus]   anomalies ${ixs.map(_.anomalies.size.toInt).sum}, adapter lexical errors ${ixs.map(_.lexErrors.toInt).sum}, GUMBO errors ${ixs.map(_.gumboErrors.toInt).sum}, tokens ${ixs.map(_.tokens.size.toInt).sum}")
    val counts = acc.flatMap(_.counts.toSeq).groupBy(_._1).map(p => s"${p._1} ${p._2.map(_._2).sum}").toVector.sorted
    println(s"[sysmlcorpus]   cross-check: ${counts.mkString(", ")}")
    val diffs = acc.flatMap(r => r.diffs.map(d => (d._1, s"${root.relativize(r.path)}: ${d._2}"))).groupBy(_._1)
    for ((c, ds) <- diffs.toVector.sortBy(_._1)) {
      println(s"[sysmlcorpus]   DIFF $c: ${ds.size}")
      for (d <- ds.take(5)) println(s"[sysmlcorpus]     ${d._2}")
    }
    for (r <- acc; ix <- r.index; (o, why) <- ix.anomalies.elements.take(3))
      println(s"[sysmlcorpus]   anomaly ${root.relativize(r.path)} ${ix.source.pos(Span(o, 1))}: $why")
    val front = rs.map(_.frontNanos).sum / 1e6
    val adapter = acc.map(_.adapterNanos).sum / 1e6
    println(f"[sysmlcorpus]   time (first pass, cold): front end $front%.0f ms, adapter $adapter%.0f ms")
  }

  /** the corpus files hamr/sysml's front end rejects, with the reason (improving its acceptance is a separate task,
    * §7.11); each must still be rejected, so that the list stays true */
  val excluded: SMap[Predef.String, Predef.String] = scala.collection.immutable.Map(
    "models/INSPECTA-models/AGREE-SysMLv2/agree-in-language-comment/Integer_Toy.sysml" ->
      "an AGREE example (AGREE in language comments), read by no HAMR test; hamr/sysml's parser rejects it at line 2 ('extraneous input import')")

  "codegen test resources: accepted, indexed, and GUMBO equal to the AST" in {
    val files = walk(codegenResources)
    assert(files.size >= 100)
    val rs = files.map(run)
    report("codegen test resources", codegenResources, rs)
    for ((rel, why) <- excluded) println(s"[sysmlcorpus]   excluded $rel: $why")
    for (r <- rs) {
      val rel = codegenResources.relativize(r.path).value.value
      if (excluded.contains(rel)) assert(!r.accepted, s"$rel is accepted now: remove it from the exclusions")
      else assert(r.accepted, s"hamr/sysml rejects $rel: ${r.firstError}")
    }
    val ixs = rs.flatMap(_.index)
    assert(ixs.forall(_.anomalies.isEmpty), "a position did not normalize")
    assert(ixs.forall(_.errorCount == 0), "a lexical or GUMBO error")
    assert(rs.forall(_.diffs.isEmpty), "the re-scan differs from the AST")
    assert(ixs.map(_.gumbo.size.toInt).sum >= 90 && ixs.map(_.symbols.size.toInt).sum >= 5000)
  }

  "hamr/sysml front-end test resources (reported)" in {
    // (without the codegen resources some of its models link to)
    val codegenCanon = new java.io.File(codegenResources.value.value).getCanonicalPath + java.io.File.separator
    val files = walk(frontendResources).filter(f => !new java.io.File(f.value.value).getCanonicalPath.startsWith(codegenCanon))
    val rs = files.map(run)
    report("hamr/sysml front-end test resources", frontendResources, rs)
    val ixs = rs.flatMap(_.index)
    assert(ixs.forall(_.errorCount == 0), "a lexical or GUMBO error in a file the front end accepts")
  }

  // ------------------------------------------------------------------------------------------- criterion 9

  /** a generated package of `parts` part definitions, each with ports, an attribute, and a GUMBO subclause (16 lines) */
  def synthetic(parts: Int): Predef.String = {
    val sb = new java.lang.StringBuilder
    sb.append("package Gen {\n")
    for (i <- 0 until parts) sb.append(
      s"""    part def T$i {
         |        port a$i: DataPort { in :>> type : Base_Types::Integer_32; }
         |        port b$i: DataPort { out :>> type : Base_Types::Integer_32; }
         |        attribute x$i : Base_Types::Integer_32;
         |        language "GUMBO" /*{
         |            state
         |                s$i: Base_Types::Integer_32;
         |            integration
         |                assume ia$i "an assumption": a$i >= 0 [i32];
         |                guarantee ig$i: b$i >= 0 [i32];
         |            compute
         |                modifies s$i;
         |                guarantee cg$i "a guarantee
         |                  |on two lines": b$i == a$i + 1 [i32] implies (0 .. 3) -> forAll {i; i >= 0 [i32]};
         |        }*/
         |    }
         |""".stripMargin)
    sb.append("}\n")
    sb.toString
  }

  /** (median, min, max) in ms of `runs` timed runs of `f` after `warm` untimed ones */
  def timed(warm: Int, runs: Int)(f: => Unit): (Double, Double, Double) = {
    for (_ <- 0 until warm) f
    val ts = (0 until runs).map { _ => val t0 = System.nanoTime; f; (System.nanoTime - t0) / 1e6 }.sorted
    (ts(ts.size / 2), ts.head, ts.last)
  }

  "speed: the adapter apart from the front end, growth, lookups" in {
    val files = walk(codegenResources).filter(f => !excluded.contains(codegenResources.relativize(f).value.value))
    val inputs = files.map { f =>
      val text = f.read
      val (topOpt, _) = SysmlFrontEnd_Ext.parse(Some(f.toUri), text)
      (SourceText.create(Some(f.toUri), text), text, topOpt.get)
    }
    val lines = inputs.map(_._1.lineStarts.size.toInt).sum
    val (fm, fmin, fmax) = timed(2, 5) { for ((src, text, _) <- inputs) SysmlFrontEnd_Ext.parse(src.uriOpt, text) }
    val (am, amin, amax) = timed(3, 5) { for ((src, _, top) <- inputs) SysmlIndex.build(src, top, Reporter.create) }
    println(f"[sysmlcorpus] speed: codegen corpus, ${inputs.size} files, $lines lines: front end median $fm%.1f ms (min $fmin%.1f, max $fmax%.1f); adapter (lexing, normalization, index, GUMBO re-scan) median $am%.1f ms (min $amin%.1f, max $amax%.1f)")
    val largest = inputs.maxBy(_._2.size)
    val (lm, lmin, lmax) = timed(5, 7) { SysmlIndex.build(largest._1, largest._3, Reporter.create) }
    println(f"[sysmlcorpus] speed: largest file ${largest._1.uriOpt.get.value.split('/').last} (${largest._1.lineStarts.size} lines): adapter median $lm%.2f ms (min $lmin%.2f, max $lmax%.2f)")
    // growth: the adapter's time per line on generated files of 2,500 to 20,000 lines
    val sizes = Seq(156, 312, 625, 1250)
    val perLine = for (n <- sizes) yield {
      val text = synthetic(n)
      val src = SourceText.create(Some(String(s"gen$n.sysml")), text)
      val (topOpt, msgs) = SysmlFrontEnd_Ext.parse(src.uriOpt, String(text))
      assert(topOpt.nonEmpty, msgs.elements.mkString("\n"))
      val t0 = System.nanoTime
      SysmlFrontEnd_Ext.parse(src.uriOpt, String(text))
      val front = (System.nanoTime - t0) / 1e6
      val (m, mn, mx) = timed(2, 5) { SysmlIndex.build(src, topOpt.get, Reporter.create) }
      val ix = SysmlIndex.build(src, topOpt.get, Reporter.create)
      assert(ix.errorCount == 0 && ix.anomalies.isEmpty && ix.gumbo.size == n)
      val nl = src.lineStarts.size.toInt
      println(f"[sysmlcorpus] speed: generated $nl lines ($n parts): front end $front%.0f ms; adapter median $m%.1f ms (min $mn%.1f, max $mx%.1f), ${m * 1000 / nl}%.2f us/line")
      if (nl >= 10000 && nl < 20000) assert(m < 1000.0, "the adapter takes a second or more on a 10,000-line file")
      (m / nl, ix)
    }
    val growth = perLine.last._1 / perLine.head._1
    println(f"[sysmlcorpus] speed: time per line, largest over smallest: $growth%.2f")
    assert(growth < 3.0, "the adapter's time grows faster than linearly")
    // lookups on the largest generated index
    val ix = perLine.last._2
    val n = sizes.last
    var found = 0
    val (qm, _, _) = timed(1, 3) {
      found = 0
      for (i <- 0 until n) {
        val d = ix.definition(String(s"Gen::T$i"))
        if (d.size == 1 && ix.gumboClause(d(0).id, String(s"cg$i")).size == 1) found += 1
      }
    }
    assert(found == n)
    println(f"[sysmlcorpus] speed: lookups (a qualified definition, then a GUMBO clause in it) on the ${n}-part index: ${qm * 1e6 / n}%.0f ns per pair")
  }
}
