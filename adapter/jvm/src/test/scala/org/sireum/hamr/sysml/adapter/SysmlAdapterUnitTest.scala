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

  def build(text: Predef.String): SysmlIndex = {
    val reporter = Reporter.create
    val r = SysmlAdapter.parse(Some(String("fixture.sysml")), String(text), reporter)
    assert(r.nonEmpty && !reporter.hasError, reporter.messages.elements.mkString("\n"))
    val ix = r.get
    assert(ix.anomalies.isEmpty, ix.anomalies.elements.mkString("\n"))
    assert(ix.errorCount == 0 && ix.nodesWithoutPosition == 0)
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
    // (an infoflow crashes hamr/sysml's AST builder, see the acceptance test: read here by the GUMBO parser alone)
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
  }

  "the minimal lexer follows the grammar's edge cases" in {
    def kinds(s: Predef.String): Seq[Predef.String] = {
      val src = SourceText.create(None(), String(s))
      val t = SysmlLexer.lex(src)
      t.kinds.elements.indices.map(k => s"${t.kinds(k).name.value}:${src.text(t.span(Z(k))).value}")
    }
    assert(kinds("/*{ x }*/") == Seq("AnnexOpen:/*{", "Name:x", "AnnexClose:}*/"))
    assert(kinds("/* c */ a") == Seq("RegularComment:/* c */", "Name:a"))
    // `/**/` is no comment: '/*' ~'{' needs a character before '*/'
    assert(kinds("/**/") == Seq("Punct:/", "Punct:**", "Punct:/"))
    assert(kinds("a //* n */ b // c\nd") == Seq("Name:a", "Name:b", "Name:d"))
    // `//` right before a newline takes the next line too
    assert(kinds("a //\nb\nc") == Seq("Name:a", "Name:c"))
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
    // a back-tick: the front end's lexer drops it and only prints an error; the adapter's front end reports it
    val tick = gumbo(" integration assume a: x > 0 [i32] ` ; ")
    rejected(tick, "lexer error")
    val plain = Reporter.create
    assert(SysMLParser.parseH(None(), String(tick), T, plain).nonEmpty && !plain.hasError,
      "the default front end still drops lexer errors (the adapter's opt-in path changes nothing else)")
    rejected(gumbo(" integration /* c */ assume a: x > 0 [i32]; "), "a block comment in an annex")
    rejected(gumbo(" integration //* never closed assume a: x > 0 [i32]; "), "an unterminated note swallowing '}*/'")
    rejected("package P { part def T { rep r language \"GUMBO\" /*{ integration assume a: x; }*/ } }", "'rep' on a GUMBO annex")
    rejected("package P { part def T { ", "truncated")
    // hamr/sysml's builder (`visitInfoFlowClause`) matches the clause's tokens from the ':' on and has no case for it:
    // every SysML infoflow is a MatchError today. When that is fixed, this fails: move the clause into `fixture`.
    rejected(gumbo(" compute infoflow f1: from (a), to (b); "), "an infoflow (a front-end bug)")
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
