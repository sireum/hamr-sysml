package org.sireum.hamr.sysml.adapter

import org.sireum._
import org.sireum.hamr.codegen.common.parsers.{SourceText, Span}
import org.sireum.hamr.codegen.common.parsers.gumbo.{GumboAnnex, GumboClauseKind, GumboDialect, GumboSyntax}
import org.sireum.hamr.sysml.parser.SysMLParser
import org.sireum.message.{FlatPos, Reporter}
import org.sireum.test.TestSuite

/** Spot checks of the SysML adapter (`RobustParsers-requirements.md` §7.11, §10 criterion 7: span normalization with
  * 1-based columns and spans ending at the last token's end, every indexed kind, the GUMBO re-scan in the SysML dialect,
  * code-point offsets), its acceptance guard (lexer errors, the builder's errors and crashes), and a seeded fuzz of the
  * guard: no exception escapes, and every file the front end accepts normalizes completely with no lexical error of the
  * adapter's own lexer (which must agree with the front end's). */
class SysmlAdapterUnitTest extends TestSuite {

  /** a model with every indexed kind; the comment's emoji (outside the BMP) makes code-point and UTF-16 offsets differ */
  val fixture: Predef.String =
    """// a thermostat 🙂
      |package P {
      |    part def Thermostat {
      |        port tempIn: DataPort { in :>> type : Base_Types::Integer_32; }
      |        port cmd: EventDataPort { out :>> type : Base_Types::Integer_32; }
      |        in port ping: EventPort;
      |        attribute setPoint : Base_Types::Integer_32;
      |        language "GUMBO" /*{
      |            state
      |                last: Base_Types::Integer_32;
      |            functions
      |                def twice(x: Base_Types::Integer_32): Base_Types::Integer_32 := x + x;
      |            integration
      |                assume a1 "first
      |                  |line": tempIn > 0 [i32];
      |            initialize
      |                guarantee init1: last == 0 [i32];
      |            compute
      |                guarantee g1: cmd == tempIn;
      |                compute_cases
      |                    case c1 "a case": assume tempIn > 0 [i32]; guarantee cmd == 1 [i32];
      |                handle ping:
      |                    guarantee h1 "on event": last >= 0 [i32]; // a note
      |                infoflow f1 "flow": from (tempIn), to (cmd);
      |            monitor
      |                guarantee m1: last >= 0 [i32];
      |                alert m1 on ping;
      |        }*/
      |    }
      |    part sys: Thermostat;
      |    language "GUMBO" /*{ library functions def f(x: Base_Types::Integer_32): Base_Types::Integer_32 := x; }*/
      |}
      |""".stripMargin

  /** the code-point offset of the first `s` (after `from`) in `text` */
  def cp(text: Predef.String, s: Predef.String, from: Int = 0): Z = {
    val j = text.indexOf(s, from)
    assert(j >= 0, s)
    Z(text.codePointCount(0, j))
  }

  /** the index of `text`, which must be accepted, normalize completely, and agree with the front end's GUMBO AST */
  def build(text: Predef.String): SysmlIndex = {
    val uri = Some(String("fixture.sysml"))
    val (topOpt, msgs) = SysmlFrontEnd_Ext.parse(uri, String(text))
    assert(topOpt.nonEmpty, msgs.elements.mkString("\n"))
    val reporter = Reporter.create
    val ix = SysmlIndex.build(SourceText.create(uri, String(text)), topOpt.get, reporter)
    assert(!reporter.hasError, reporter.messages.elements.mkString("\n"))
    assert(ix.anomalies.isEmpty, ix.anomalies.elements.mkString("\n"))
    assert(ix.errorCount == 0 && ix.nodesWithoutPosition == 0)
    val diffs = scala.collection.mutable.ArrayBuffer[Predef.String]()
    SysmlGumboCrossCheck.check(ix, topOpt.get, (c, d) => diffs += s"$c: $d", (_, _) => ())
    assert(diffs.isEmpty, diffs.mkString("\n"))
    ix
  }

  def one[T](xs: ISZ[T]): T = {
    assert(xs.size == 1, xs.elements.mkString("\n"))
    xs(0)
  }

  def text(ix: SysmlIndex, sp: Span): Predef.String = ix.source.text(sp).value

  def annexOf(ix: SysmlIndex, owner: Z): GumboAnnex = ix.gumboOf(one(ix.annexes(owner)).id).get

  "declarations: spans end at the last token's end; 1-based columns; code points" in {
    val ix = build(fixture)
    val pkg = one(ix.packageNamed(String("P")))
    assert(pkg.span.offset == cp(fixture, "package P"))
    assert(text(ix, pkg.span).endsWith("}*/\n}"))
    val t = one(ix.definition(String("P::Thermostat")))
    assert(t.kind == SysmlSymbolKind.PartDefinition && t.owner == pkg.id && t.qualifiedName == String("P::Thermostat"))
    assert(text(ix, t.span).startsWith("part def Thermostat {") && text(ix, t.span).endsWith("}*/\n    }"))
    // the name: an exact terminal, its column 1-based (the front end's is 0-based: 13)
    assert(text(ix, t.nameSpanOpt.get) == "Thermostat")
    val np = ix.source.pos(t.nameSpanOpt.get)
    assert(np.beginLine == 3 && np.beginColumn == 14 && np.endColumn == 23)
    // usages, each through its last token
    val tempIn = one(ix.usage(t.id, String("tempIn")))
    assert(tempIn.kind == SysmlSymbolKind.PortUsage && tempIn.typeName == String("DataPort"))
    assert(text(ix, tempIn.span) == "port tempIn: DataPort { in :>> type : Base_Types::Integer_32; }")
    val ping = one(ix.usage(t.id, String("ping")))
    assert(ping.direction == String("in") && text(ix, ping.span) == "in port ping: EventPort;")
    val sp = one(ix.usage(t.id, String("setPoint")))
    assert(sp.kind == SysmlSymbolKind.AttributeUsage && text(ix, sp.span) == "attribute setPoint : Base_Types::Integer_32;")
    assert(sp.typeName == String("Base_Types::Integer_32"))
    // the nested `type` redefinition is a usage of the port usage
    assert(ix.usages(tempIn.id).size == 1)
    val sys = one(ix.usage(pkg.id, String("sys")))
    assert(sys.kind == SysmlSymbolKind.PartUsage && sys.typeName == String("Thermostat") && text(ix, sys.span) == "part sys: Thermostat;")
    // symbolAt
    assert(ix.symbolAt(cp(fixture, "tempIn > 0")).get.kind == SysmlSymbolKind.GumboSubclause)
    assert(ix.symbolAt(cp(fixture, "EventPort;")).get.id == ping.id)
    assert(ix.symbolAt(0).isEmpty)
  }

  "declarations: name and item spans of the other indexed kinds (Codex p5d #6)" in {
    val src =
      """package Q {
        |    port def DP { inout item payload : Base_Types::Integer_32; }
        |    connection def PC { end port source : DP; end port target : DP; }
        |    attribute def Speed :> Base_Types::Integer_32;
        |    interface def IF { end port a : DP; end port b : DP; }
        |    allocation def Bind { end part sw : Base_Types::Integer_32; end part hw : Base_Types::Integer_32; }
        |    enum def Mode { enum On; enum Off; }
        |    metadata def Note;
        |    part def Sys {
        |        port p : DP;
        |        ref r : DP;
        |        connection c : PC
        |            connect p to p;
        |        allocation b : Bind
        |            allocate p to p;
        |    }
        |}
        |""".stripMargin
    val ix = build(src)
    def decl(kind: SysmlSymbolKind.Type, name: Predef.String, item: Predef.String): SysmlSymbol = {
      val ds = ix.symbols.elements.filter(x => x.kind == kind && x.name == String(name))
      assert(ds.size == 1, (kind, name, ix.symbols.elements.map(x => (x.kind, x.name))))
      assert(text(ix, ds.head.span) == item, (kind, text(ix, ds.head.span)))
      assert(text(ix, ds.head.nameSpanOpt.get) == name, (kind, text(ix, ds.head.nameSpanOpt.get)))
      ds.head
    }
    decl(SysmlSymbolKind.PortDefinition, "DP", "port def DP { inout item payload : Base_Types::Integer_32; }")
    val item = decl(SysmlSymbolKind.ItemUsage, "payload", "inout item payload : Base_Types::Integer_32;")
    assert(item.direction == String("inout") && item.typeName == String("Base_Types::Integer_32"))
    decl(SysmlSymbolKind.ConnectionDefinition, "PC", "connection def PC { end port source : DP; end port target : DP; }")
    decl(SysmlSymbolKind.AttributeDefinition, "Speed", "attribute def Speed :> Base_Types::Integer_32;")
    decl(SysmlSymbolKind.InterfaceDefinition, "IF", "interface def IF { end port a : DP; end port b : DP; }")
    decl(SysmlSymbolKind.AllocationDefinition, "Bind",
      "allocation def Bind { end part sw : Base_Types::Integer_32; end part hw : Base_Types::Integer_32; }")
    decl(SysmlSymbolKind.EnumerationDefinition, "Mode", "enum def Mode { enum On; enum Off; }")
    // (a metadata definition: hamr/sysml's builder never builds one, `visitMetadataDefinition` is not called, so none is
    // indexed; the index's case waits for it)
    assert(!ix.symbols.elements.exists(x => x.kind == SysmlSymbolKind.MetadataDefinition || x.name == String("Note")))
    val sys = decl(SysmlSymbolKind.PartDefinition, "Sys", src.substring(src.indexOf("part def Sys"), src.lastIndexOf("    }") + 5))
    assert(decl(SysmlSymbolKind.PortUsage, "p", "port p : DP;").owner == sys.id)
    assert(decl(SysmlSymbolKind.ReferenceUsage, "r", "ref r : DP;").typeName == String("DP"))
    decl(SysmlSymbolKind.ConnectionUsage, "c", "connection c : PC\n            connect p to p;")
    decl(SysmlSymbolKind.AllocationUsage, "b", "allocation b : Bind\n            allocate p to p;")
  }

  "GUMBO: the annex delimiters, the re-scan in the SysML dialect, every clause kind" in {
    val ix = build(fixture)
    val t = one(ix.definition(String("Thermostat")))
    val a = one(ix.annexes(t.id))
    assert(a.kind == SysmlSymbolKind.GumboSubclause && text(ix, a.nameSpanOpt.get) == "\"GUMBO\"")
    assert(text(ix, a.span).startsWith("language \"GUMBO\" /*{\n") && text(ix, a.span).endsWith("}*/"))
    assert(text(ix, a.bodySpanOpt.get).startsWith("\n            state") && text(ix, a.bodySpanOpt.get).endsWith("alert m1 on ping;\n        "))
    val g = annexOf(ix, t.id)
    assert(!g.isLibrary && g.lexErrors == 0 && g.parseErrors == 0)
    val a1 = one(ix.gumboClause(t.id, String("a1")))
    assert(a1.kind == GumboClauseKind.Assume && text(ix, a1.nameSpan) == "a1")
    assert(text(ix, a1.span) == "assume a1 \"first\n                  |line\": tempIn > 0 [i32];")
    assert(text(ix, a1.descriptorSpanOpt.get) == "\"first\n                  |line\"")
    assert(text(ix, a1.exprs(0)).trim == "tempIn > 0 [i32]")
    val last = one(ix.gumboClause(t.id, String("last")))
    assert(last.kind == GumboClauseKind.StateVar && text(ix, last.span) == "last: Base_Types::Integer_32;")
    val twice = one(ix.gumboClause(t.id, String("twice")))
    assert(twice.kind == GumboClauseKind.Function && text(ix, twice.span).endsWith(":= x + x;"))
    assert(one(ix.gumboClause(t.id, String("init1"))).section == String("initialize"))
    val c1 = one(ix.gumboClause(t.id, String("c1")))
    assert(c1.kind == GumboClauseKind.Case && c1.exprs.size == 2 && c1.caseAssume)
    val h = one(g.handlers(String("ping")))
    assert(text(ix, h.nameSpan) == "ping" && text(ix, h.span).startsWith("handle ping:") && text(ix, h.span).endsWith("last >= 0 [i32];"))
    val h1 = one(ix.gumboClause(t.id, String("h1")))
    assert(h1.owner == h.id && text(ix, h1.descriptorSpanOpt.get) == "\"on event\"")
    val f0 = one(ix.gumboClause(t.id, String("f1")))
    assert(f0.kind == GumboClauseKind.InfoFlow && text(ix, f0.fromEnds(0)._2) == "tempIn" && text(ix, f0.toEnds(0)._2) == "cmd")
    // (two sources, by the GUMBO parser alone)
    val fsrc = SourceText.create(None(), " compute infoflow f1 \"flow\": from (tempIn, x), to (cmd); ")
    val fa = GumboSyntax.parse(source = fsrc, body = Span(0, fsrc.size), dialect = GumboDialect.Sysml, isLibrary = F,
      uncertain = F, reporter = Reporter.create)
    assert(fa.parseErrors == 0 && fa.lexErrors == 0)
    val f1 = one(fa.clause(String("f1")))
    assert(f1.kind == GumboClauseKind.InfoFlow && f1.fromEnds.size == 2 && f1.toEnds.size == 1)
    assert(fsrc.text(f1.fromEnds(1)._2) == String("x") && fsrc.text(f1.toEnds(0)._2) == String("cmd"))
    assert(fsrc.text(f1.span) == String("infoflow f1 \"flow\": from (tempIn, x), to (cmd);"))
    val al = one(g.alerts(String("m1")))
    assert(al.refs.size == 2 && text(ix, al.span) == "alert m1 on ping;")
    // keywords are case-sensitive: `M1` is not `m1`
    assert(ix.gumboClause(t.id, String("M1")).isEmpty)
    // the package's library
    val pkg = one(ix.packageNamed(String("P")))
    val lib = one(ix.annexes(pkg.id))
    assert(lib.kind == SysmlSymbolKind.GumboLibrary && text(ix, lib.bodySpanOpt.get).startsWith(" library functions"))
    assert(annexOf(ix, pkg.id).isLibrary && one(ix.gumboClause(pkg.id, String("f"))).kind == GumboClauseKind.Function)
  }

  "normalization of the front end's positions" in {
    val src = SourceText.create(None(), "part def A {\n  port p: P;\n}\n")
    val toks = SysmlLexer.lex(src)
    def pos(line: Int, col0: Int, endLine: Int, endCol0: Int, offset: Int, length: Int) =
      FlatPos(uriOpt = None(), beginLine32 = U32(line), beginColumn32 = U32(col0), endLine32 = U32(endLine),
        endColumn32 = U32(endCol0), offset32 = U32(offset), length32 = U32(length))
    // a context from `part` to the start of its last token `}` (2:0 … 3:0, length 26): extended through `}`
    val (s1, ok1, _) = SysmlIndex.normalize(src, toks, pos(1, 0, 3, 0, 0, 26))
    assert(ok1 && s1 == Span(0, 27))
    // a one-line context `port p: P;` (to the start of `;`): extended through `;`
    val (s2, ok2, _) = SysmlIndex.normalize(src, toks, pos(2, 2, 2, 11, 15, 9))
    assert(ok2 && s2 == Span(15, 10) && src.text(s2) == String("port p: P;"))
    // a one-token context (length 0): the token
    val (s3, ok3, _) = SysmlIndex.normalize(src, toks, pos(1, 9, 1, 9, 9, 0))
    assert(ok3 && src.text(s3) == String("A"))
    // a terminal (its end column at its last character): kept
    val (s4, ok4, _) = SysmlIndex.normalize(src, toks, pos(1, 0, 1, 3, 0, 4))
    assert(ok4 && s4 == Span(0, 4))
    // a column that disagrees with the offset, and an offset inside a token: not normalized, kept as given
    val (s5, ok5, why5) = SysmlIndex.normalize(src, toks, pos(1, 1, 1, 1, 0, 4))
    assert(!ok5 && s5 == Span(0, 4) && why5.value.contains("do not match"))
    val (_, ok6, why6) = SysmlIndex.normalize(src, toks, pos(1, 1, 1, 3, 1, 3))
    assert(!ok6 && why6.value.contains("not the start of a token"))
    // `mergePos` positions keep their second part's end (Codex p5b #6): here a terminal's, its last character, kept
    // (on two lines: not mistaken for a context and run through the `;`; on one: not mistaken for a single terminal)
    val m = SourceText.create(None(), "g: a +\n  b;\nh: a + b;\n")
    val mt = SysmlLexer.lex(m)
    val (m1, mok1, _) = SysmlIndex.normalize(m, mt, pos(1, 3, 2, 2, 3, 7))
    assert(mok1 && m.text(m1) == String("a +\n  b"))
    val (m2, mok2, _) = SysmlIndex.normalize(m, mt, pos(3, 3, 3, 7, 15, 5))
    assert(mok2 && m.text(m2) == String("a + b"))
    // an end at neither form: not normalized
    val (_, mok3, why3) = SysmlIndex.normalize(m, mt, pos(3, 3, 3, 5, 15, 5))
    assert(!mok3 && why3.value.contains("neither"), why3)
    // a merged position ending in an unrestricted name that spans lines (Codex p5c #2): `mergePos` copies the name's
    // `toPosOptT` end, on its first line; kept
    val u = SourceText.create(None(), "g: x == 'a\nb';\n")
    val (u1, uok1, uwhy1) = SysmlIndex.normalize(u, SysmlLexer.lex(u), pos(1, 3, 1, 12, 3, 10))
    assert(uok1 && u.text(u1) == String("x == 'a\nb'"), uwhy1)
    // the same through the front end: the predicate's position normalizes and the cross-check agrees
    build("package P {\n  part def T {\n    language \"GUMBO\" /*{\n      compute\n        guarantee g: x == 'a\nb';\n    }*/\n  }\n}\n")
    // an end inside a token (its last character's column, but the token goes on)
    val (_, mok4, why4) = SysmlIndex.normalize(src, toks, pos(1, 0, 1, 2, 0, 3))
    assert(!mok4 && why4.value.contains("inside a token"), why4)
  }

  "the GUMBO cross-check allows only the front end's source-checked expression imprecisions" in {
    val text = "g: (a) & (b);\nh: -128 [i8] <= x;\nk: ra#(0).g == x;\nm: (if c ? a else b) >= 0 [i8];\nn: a + b > c;\no: (a;\nt: (x) Release[0,5] y;\nu: Globally y;\n"
    val src = SourceText.create(None(), String(text))
    val toks = SysmlLexer.lex(src)
    def sp(t: Predef.String, from: Int = 0): Span = {
      val o = text.indexOf(t, from)
      assert(o >= 0, t)
      Span(o, t.length)
    }
    def at(s: Span): Option[message.Position] = Some(FlatPos(uriOpt = None(), beginLine32 = U32(1), beginColumn32 = U32(1),
      endLine32 = U32(1), endColumn32 = U32(1), offset32 = U32(s.offset.toInt), length32 = U32(s.length.toInt)))
    val norm = (p: message.Position) => (Span(p.offset, p.length), true)
    // (the categories the comparison counts, the diffs it reports as "category: detail")
    def run(ap: Option[message.Position], rp: Span): (Seq[Predef.String], Seq[Predef.String]) = {
      val cs = scala.collection.mutable.ArrayBuffer[Predef.String]()
      val ds = scala.collection.mutable.ArrayBuffer[Predef.String]()
      SysmlGumboCrossCheck.predicate(src, toks, "p", "k", ap, rp, norm, (c, x) => ds += s"$c: $x", (c, _) => cs += c)
      (cs.toSeq, ds.toSeq)
    }
    def allowed(ap: Option[message.Position], rp: Span, category: Predef.String): Unit = {
      val (cs, ds) = run(ap, rp)
      assert(ds.isEmpty && cs.size == 1 && cs.head.contains(category), (cs, ds))
    }
    def refused(ap: Option[message.Position], rp: Span, category: Predef.String): Unit = {
      val (cs, ds) = run(ap, rp)
      assert(cs.isEmpty && ds.size == 1 && ds.head.contains(category), (cs, ds))
    }
    val ite = sp("(if c ? a else b) >= 0 [i8]")
    allowed(at(sp("(a) & (b)")), sp("(a) & (b)"), "p equal")
    allowed(at(sp("a) & (b")), sp("(a) & (b)"), "the parentheses at its ends")
    allowed(at(sp("128 [i8] <= x")), sp("-128 [i8] <= x"), "unary minus")
    allowed(at(sp("g == x")), sp("ra#(0).g == x"), "feature chain's head")
    allowed(at(sp("0 [i8]")), ite, "if-expression positioned at an operand")
    allowed(None(), ite, "without an AST position (an if-expression)")
    allowed(at(sp("Release")), sp("(x) Release[0,5] y"), "temporal expression positioned at its operator")
    // what no category explains: an operand dropped, a span past the re-scan's, no position on a plain expression
    refused(at(sp("b > c")), sp("a + b > c"), "p differs")
    refused(at(sp("a + b > c;")), sp("a + b > c"), "outside the re-scan's")
    refused(None(), sp("a + b > c"), "without an AST position")
    // a temporal operator's name without its interval is no temporal expression
    refused(at(sp("Globally")), sp("Globally y"), "p differs")
    // a re-scan span the source contradicts: not followed by the end of an expression, unbalanced brackets
    refused(at(sp("a + b")), sp("a + b"), "followed by '>'")
    refused(at(sp("(a", text.indexOf("o: "))), sp("(a", text.indexOf("o: ")), "an unclosed bracket")
    refused(at(sp("(a)")), sp("(a)"), "followed by '&'")
    refused(at(sp("b)")), sp("b)"), "closed that it did not open")
  }

  "the GUMBO cross-check catches a tampered index: annex host and kind, predicate spans (Codex p5b #10)" in {
    val text = "package P {\n  part def A {\n    language \"GUMBO\" /*{ compute guarantee g: x > 0 [i32]; }*/\n  }\n  part def B {\n    language \"GUMBO\" /*{ compute guarantee h: y > 0 [i32]; }*/\n  }\n}\n"
    val ix = build(text)
    val top = SysmlFrontEnd_Ext.parse(Some(String("fixture.sysml")), String(text))._1.get
    def diffsOf(t: SysmlIndex): Seq[Predef.String] = {
      val ds = scala.collection.mutable.ArrayBuffer[Predef.String]()
      SysmlGumboCrossCheck.check(t, top, (c, d) => ds += s"$c: $d", (_, _) => ())
      ds.toSeq
    }
    assert(diffsOf(ix).isEmpty)
    val a0 = ix.symbols.elements.filter(_.isAnnex).head
    val b = one(ix.definition(String("P::B")))
    // the first annex re-hosted on B
    assert(diffsOf(ix(symbols = ix.symbols((a0.id, a0(owner = b.id))))).exists(_.startsWith("annex host")))
    // the annex re-scanned as a library
    val (aid, ga) = ix.gumbo(0)
    assert(aid == a0.id)
    assert(diffsOf(ix(gumbo = ix.gumbo((Z(0), (aid, ga(isLibrary = T)))))).exists(_.startsWith("annex kind")))
    // the guarantee's predicate: without its last token, and dropped
    val gi = ga.clauses.elements.indexWhere(_.kind == GumboClauseKind.Guarantee)
    val gc = ga.clauses(gi)
    val e = gc.exprs(0)
    def withExprs(es: ISZ[Span]): SysmlIndex =
      ix(gumbo = ix.gumbo((Z(0), (aid, ga(clauses = ga.clauses((Z(gi), gc(exprs = es))))))))
    val cut = diffsOf(withExprs(ISZ(Span(e.offset, e.length - 5))))
    // (caught by the clause's delimiters before the source check of the span alone)
    assert(cut.size == 1 && cut.head.startsWith("Guarantee predicate is not the clause's expression"), cut)
    val gone = diffsOf(withExprs(ISZ()))
    assert(gone.size == 1 && gone.head.startsWith("Guarantee predicate count"), gone)
  }

  "the GUMBO cross-check catches well-delimited wrong predicates, annex names, and schema spans (Codex p5c #1, #7, #8)" in {
    val text = "package P {\n  part def S {\n    language \"GUMBO\" /*{\n      compute\n" +
      "        guarantee m: -128 [i8] <= x;\n        guarantee c: ra#(0).g == x;\n" +
      "        guarantee i: if c ? a else b;\n        guarantee h: true;\n" +
      "      composition k {\n        components\n          a = sa.a;\n          b = sb.b;\n" +
      "        schema {\n          a;\n          b\n        }\n" +
      "        property Q \"q\" {\n          after a \"at a\": true;\n        }\n      }\n    }*/\n  }\n}\n"
    val ix = build(text)
    val top = SysmlFrontEnd_Ext.parse(Some(String("fixture.sysml")), String(text))._1.get
    def diffsOf(t: SysmlIndex): Seq[Predef.String] = {
      val ds = scala.collection.mutable.ArrayBuffer[Predef.String]()
      SysmlGumboCrossCheck.check(t, top, (c, d) => ds += s"$c: $d", (_, _) => ())
      ds.toSeq
    }
    val (aid, ga) = ix.gumbo(0)
    def clause(kind: GumboClauseKind.Type, name: Predef.String): Int =
      ga.clauses.elements.indexWhere(c => c.kind == kind && c.name == String(name))
    def withClause(i: Int, f: org.sireum.hamr.codegen.common.parsers.gumbo.GumboClause =>
      org.sireum.hamr.codegen.common.parsers.gumbo.GumboClause): SysmlIndex =
      ix(gumbo = ix.gumbo((Z(0), (aid, ga(clauses = ga.clauses((Z(i), f(ga.clauses(i)))))))))
    def caught(t: SysmlIndex, what: Predef.String): Unit = {
      val ds = diffsOf(t)
      assert(ds.exists(_.contains(what)), ds)
    }
    val m = clause(GumboClauseKind.Guarantee, "m")
    val c = clause(GumboClauseKind.Guarantee, "c")
    val i = clause(GumboClauseKind.Guarantee, "i")
    val h = clause(GumboClauseKind.Guarantee, "h")
    assert(Seq(m, c, i, h).forall(_ >= 0))
    // a predicate without its minus (the AST's folded literal is positioned there too), one from the clause's start,
    // one through the next clause
    val me = ga.clauses(m).exprs(0)
    caught(withClause(m, x => x(exprs = ISZ(Span(me.offset + 1, me.length - 1)))), "is not the clause's expression")
    caught(withClause(c, x => x(exprs = ISZ(Span(x.span.offset, x.exprs(0).end - x.span.offset)))), "is not the clause's expression")
    val he = ga.clauses(h).exprs(0)
    caught(withClause(i, x => x(exprs = ISZ(Span(x.exprs(0).offset, he.end - x.exprs(0).offset)))), "is not the clause's expression")
    // the annex's own qualified name
    val a0 = ix.symbols.elements.filter(_.isAnnex).head
    caught(ix(symbols = ix.symbols((a0.id, a0(qualifiedName = String("P::B::GUMBO"))))), "annex qualified name")
    // a schema reference's span, and its name's span, moved to the other reference's
    val ra = clause(GumboClauseKind.SchemaRef, "a")
    val rb = clause(GumboClauseKind.SchemaRef, "b")
    assert(ra >= 0 && rb >= 0)
    caught(withClause(ra, x => x(span = ga.clauses(rb).span)), "schema element span differs")
    caught(withClause(ra, x => x(nameSpan = ga.clauses(rb).nameSpan)), "schema element name or references differ")
    // the same name elsewhere (the component alias `a`), and the reference dropped (Codex p5d #5)
    val aa = clause(GumboClauseKind.ComponentAlias, "a")
    caught(withClause(ra, x => x(nameSpan = ga.clauses(aa).nameSpan)), "schema element name or references differ")
    caught(withClause(ra, x => x(refs = ISZ())), "schema element name or references differ")
  }

  "the minimal lexer follows the grammar's edge cases" in {
    def kinds(s: Predef.String): Seq[Predef.String] = {
      val src = SourceText.create(None(), String(s))
      val t = SysmlLexer.lex(src)
      t.kinds.elements.indices.map(k => s"${t.kinds(k).name.value}:${src.text(t.span(Z(k))).value}")
    }
    assert(kinds("/*{ x }*/") == Seq("AnnexOpen:/*{", "Name:x", "AnnexClose:}*/"))
    assert(kinds("/* c */ a") == Seq("RegularComment:/* c */", "Name:a"))
    // `/**/` is a comment (hamr-sysml-parser b6b9667), ending at the first `*/`
    assert(kinds("/**/ a /* b */ */") == Seq("RegularComment:/**/", "Name:a", "RegularComment:/* b */", "Punct:*", "Punct:/"))
    assert(kinds("a //* n */ b // c\nd") == Seq("Name:a", "Name:b", "Name:d"))
    // `//` right before a line break takes that line break only (hamr-sysml-parser 4b7e221), and `//` may end the file
    assert(kinds("a //\nb\r\n//\r\nc //") == Seq("Name:a", "Name:b", "Name:c"))
    // an unterminated `//*` is the note `//`, then `*` and the rest; no error
    val un = SysmlLexer.lex(SourceText.create(None(), String("a //* b")))
    assert(kinds("a //* b") == Seq("Name:a", "Punct:*", "Name:b") && un.errors.isEmpty && un.hidden == Z(1))
    assert(kinds("1e5 1e x") == Seq("Number:1e5", "Number:1", "Name:e", "Name:x"))
    assert(kinds("a::>b :>> c @spec d ..e") == Seq("Name:a", "Punct:::>", "Name:b", "Punct::>>", "Name:c", "Punct:@spec", "Name:d", "Punct:..", "Name:e"))
    assert(kinds("'->:'(x) \"s\\\"t\"") == Seq("Unrestricted:'->:'", "Punct:(", "Name:x", "Punct:)", "Str:\"s\\\"t\""))
    val bad = SysmlLexer.lex(SourceText.create(None(), "a ` b \"x\\q\" c"))
    assert(bad.errors.size == 4, bad.errors.elements.mkString("\n"))
  }

  "acceptance: errors, crashes, and lexer errors are diagnostics, not exceptions" in {
    def rejected(model: Predef.String, what: Predef.String): Unit = {
      val reporter = Reporter.create
      val r = SysmlAdapter.parse(Some(String("bad.sysml")), String(model), reporter)
      assert(r.isEmpty && reporter.hasError, s"$what: accepted")
      println(s"[sysmlunit] $what: ${reporter.messages.elements.filter(_.isError).head}")
    }
    def gumbo(body: Predef.String): Predef.String = s"package P { part def T { language \"GUMBO\" /*{$body}*/ } }"
    // an empty subclause: the front end throws in `toPosOpt`
    rejected(gumbo(" "), "empty GUMBO subclause")
    // a back-tick: the front end's lexer drops it and reports an error (since hamr-sysml 41d3875), and the adapter rejects
    val tick = gumbo(" integration assume a: x > 0 [i32] ` ; ")
    rejected(tick, "lexer error")
    val plain = Reporter.create
    assert(SysMLParser.parseH(None(), String(tick), T, plain).isEmpty && plain.hasError,
      "the front end itself reports the lexer error")
    rejected(gumbo(" integration /* c */ assume a: x > 0 [i32]; "), "a block comment in an annex")
    rejected(gumbo(" integration //* never closed assume a: x > 0 [i32]; "), "an unterminated note swallowing '}*/'")
    rejected("package P { part def T { rep r language \"GUMBO\" /*{ integration assume a: x; }*/ } }", "'rep' on a GUMBO annex")
    rejected("package P { part def T { ", "truncated")
    // (an infoflow was a MatchError in hamr/sysml's builder, `visitInfoFlowClause`, until Codex p5b; now accepted)
    val flowOk = Reporter.create
    assert(SysmlAdapter.parse(None(), String(gumbo(" compute infoflow f1: from (a), to (b, c); ")), flowOk).nonEmpty, flowOk.messages)
  }

  "the SysML dialect's names and notes, quoted qualified names, annexes in aliases (Codex p5b #3, #4, #5)" in {
    // `//` right before a line feed takes that line feed only (hamr-sysml-parser 4b7e221): the front end and the re-scan
    // both see the clause on the next line, `shown`
    val ix = build("package P {\n  part def T {\n    language \"GUMBO\" /*{\n      state\n        __s: Base_Types::Integer_32;\n      compute //\n        guarantee shown: __s > 0 [i32];\n        guarantee live: __s >= 0 [i32];\n    }*/\n  }\n}\n")
    val t = one(ix.definition(String("P::T")))
    assert(ix.gumboClause(t.id, String("shown")).size == 1 && ix.gumboClause(t.id, String("live")).size == 1)
    // `__s`: one name (SysML's RULE_ID allows `_` anywhere)
    assert(one(ix.gumboClause(t.id, String("__s"))).kind == GumboClauseKind.StateVar)
    // an unrestricted name may span lines (by the GUMBO parser alone)
    val q = SourceText.create(None(), " compute guarantee g: 'a\nb' == 1 [i32]; ")
    val qa = GumboSyntax.parse(source = q, body = Span(0, q.size), dialect = GumboDialect.Sysml, isLibrary = F,
      uncertain = F, reporter = Reporter.create)
    assert(qa.lexErrors == 0 && qa.parseErrors == 0 && qa.clause(String("g")).size == 1)
    // a `::` or `:` inside an unrestricted name does not separate a qualified name
    val qn = build("package P {\n  part def 'a:b';\n  part def 'x::y';\n}\n")
    assert(qn.definition(String("P::'a:b'")).size == 1 && qn.definition(String("'x::y'")).size == 1)
    assert(SysmlIndex.lastSegment(String("P::'x::y'")) == String("'x::y'") && SysmlIndex.lastSegment(String("'a\\'::b'")) == String("'a\\'::b'"))
    // an annex in an alias's annotations belongs to the declaration holding the alias
    val al = build("package P {\n  alias a for P {\n    language \"GUMBO\" /*{ compute guarantee g: true; }*/\n  }\n}\n")
    val p = one(al.packageNamed(String("P")))
    assert(one(al.annexes(p.id)).kind == SysmlSymbolKind.GumboSubclause && al.gumboClause(p.id, String("g")).size == 1)
  }

  "CRLF line ends: the same declarations and clauses, spans shifted by the carriage returns" in {
    val lf = build(fixture)
    val crlf = build(fixture.replace("\n", "\r\n"))
    assert(lf.symbols.size == crlf.symbols.size)
    for ((a, b) <- lf.symbols.elements.zip(crlf.symbols.elements)) {
      assert(a.kind == b.kind && a.name == b.name)
      assert(text(lf, a.span) == text(crlf, b.span).replace("\r\n", "\n"))
      assert(lf.source.pos(a.span).beginColumn == crlf.source.pos(b.span).beginColumn)
    }
    val ga = lf.gumbo.elements.flatMap(_._2.clauses.elements)
    val gb = crlf.gumbo.elements.flatMap(_._2.clauses.elements)
    assert(ga.size == gb.size && ga.zip(gb).forall(p => p._1.kind == p._2.kind && p._1.name == p._2.name))
  }

  "fuzz: no exception escapes; what the front end accepts normalizes, with no adapter lexical error" in {
    val sysmlHome = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up
    val models = sysmlHome.up / "codegen" / "jvm" / "src" / "test" / "resources" / "models"
    val files = Os.Path.walk(models / "GumboLibrary", F, F, p => p.ext.value == "sysml").elements ++
      Os.Path.walk(models / "GumboExpRendering", F, F, p => p.ext.value == "sysml").elements :+ Os.path("fixture")
    assert(files.size >= 3)
    val inserts = Seq("/*{", "}*/", "\"", "'", "//*", "//", "`", "\u0000", "{", "}", ";", ":", "language \"GUMBO\" /*{ }*/",
      "🙂", "\r\n", "case", "handle", "library")
    val rnd = new scala.util.Random(20261222L)
    val silent = System.getProperty("org.sireum.silenthalt")
    System.setProperty("org.sireum.silenthalt", "true")
    var accepted = 0
    var rejectedN = 0
    try {
      for (k <- 0 until 600) {
        val f = files(k % files.size)
        val base = if (f.name.value == "fixture") fixture else f.read.value
        val i = rnd.nextInt(base.length + 1)
        val m = rnd.nextInt(3) match {
          case 0 => base.substring(0, i)
          case 1 => base.substring(0, i) + base.substring(math.min(base.length, i + 1 + rnd.nextInt(20)))
          case _ => base.substring(0, i) + inserts(rnd.nextInt(inserts.size)) + base.substring(i)
        }
        val reporter = Reporter.create
        val r = try SysmlAdapter.parse(Some(String("m.sysml")), String(m), reporter) catch {
          case e: Throwable => fail(s"mutation $k of ${f.name}: $e")
        }
        r match {
          case Some(ix) =>
            accepted += 1
            assert(ix.anomalies.isEmpty, s"mutation $k of ${f.name}: ${ix.anomalies}")
            assert(ix.lexErrors == 0, s"mutation $k of ${f.name}: the adapter's lexer disagrees: ${ix.tokens.errors}")
          case _ =>
            rejectedN += 1
            assert(reporter.hasError)
        }
      }
    } finally {
      if (silent == null) System.clearProperty("org.sireum.silenthalt") else System.setProperty("org.sireum.silenthalt", silent)
    }
    println(s"[sysmlunit] fuzz: 600 mutations of ${files.size} files: accepted $accepted, rejected $rejectedN")
  }
}
