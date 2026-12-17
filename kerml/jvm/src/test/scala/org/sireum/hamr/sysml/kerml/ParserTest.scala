package org.sireum.hamr.sysml.kerml

import org.antlr.v4.runtime.{CharStreams, CommonTokenStream, Token}
import org.sireum._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.parser.{KerMLv2Lexer, SysMLv2Lexer}
import org.sireum.message.Reporter
import org.sireum.parser.ParseTree
import org.sireum.test.TestSuite

/** Parses the pilot's standard library and examples into Slang parse trees, and checks the trees.
  * With KERML_PARSE_BENCH set, also measures the speed of parsing and conversion on the standard library. */
class ParserTest extends TestSuite {

  val resourceDir: Os.Path = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up / "resources"

  val pilotDir: Os.Path = XpectTestUtil.fetchPilotTests(resourceDir)

  def models(dir: Os.Path): Vector[Os.Path] =
    Os.Path.walk(dir, F, F, p => p.ext == String("kerml") || p.ext == String("sysml")).elements.toVector.sortBy(_.value.value)

  val library: Vector[Os.Path] = models(pilotDir / "sysml.library")

  val examples: Vector[Os.Path] = models(pilotDir / "kerml" / "src") ++ models(pilotDir / "sysml" / "src")

  def isSysML(f: Os.Path): B = f.ext == String("sysml")

  /** The default-channel tokens of the file, without EOF, as (offset, text), offsets in code points. */
  def tokens(f: Os.Path): Vector[(Long, Predef.String)] = {
    val input = CharStreams.fromString(f.read.value)
    val lexer = if (isSysML(f)) new SysMLv2Lexer(input) else new KerMLv2Lexer(input)
    val ts = new CommonTokenStream(lexer)
    ts.fill()
    import scala.jdk.CollectionConverters._
    ts.getTokens.asScala.toVector.filter(t => t.getChannel == Token.DEFAULT_CHANNEL && t.getType != Token.EOF)
      .map(t => (t.getStartIndex.toLong, t.getText))
  }

  def leaves(t: ParseTree): Vector[ParseTree.Leaf] = t match {
    case l: ParseTree.Leaf => Vector(l)
    case n: ParseTree.Node => n.children.elements.toVector.flatMap(leaves)
  }

  /** Rule names, token names and token offsets, which ParseTree equality leaves out. */
  def fingerprint(t: ParseTree): Predef.String = {
    val b = new java.lang.StringBuilder
    def rec(t: ParseTree): Unit = t match {
      case l: ParseTree.Leaf => b.append(l.ruleName.value).append('@').append(l.posOpt.get.offset.toLong).append(' ')
      case n: ParseTree.Node =>
        b.append(n.ruleName.value).append('(')
        n.children.elements.foreach(rec)
        b.append(')')
    }
    rec(t)
    b.toString
  }

  def parse(f: Os.Path, mode: Parser_Ext.Mode): ParseTree = {
    val reporter = Reporter.create
    val t = Parser_Ext.parseWith(Some(f.toUri), f.read, isSysML(f), mode, reporter)
    reporter.printMessages()
    assert(!reporter.hasIssue && t.nonEmpty, s"$f: parse errors")
    t.get
  }

  /** Every node with tokens spans from its first token to its last; a node without tokens has no position. */
  def checkSpans(where: Any, t: ParseTree): Unit = t match {
    case n: ParseTree.Node =>
      val ls = leaves(n)
      n.posOpt match {
        case Some(p) =>
          assert(ls.nonEmpty, s"$where: ${n.ruleName} has a position but no tokens")
          val first = ls.head.posOpt.get
          val last = ls.last.posOpt.get
          assert(p.offset == first.offset && p.offset + p.length == last.offset + last.length,
            s"$where: ${n.ruleName} spans ${p.offset}+${p.length}, its tokens ${first.offset} to ${last.offset + last.length}")
        case _ => assert(ls.isEmpty, s"$where: ${n.ruleName} has tokens but no position")
      }
      n.children.elements.foreach(checkSpans(where, _))
    case _ =>
  }

  def messages(content: Predef.String, isSysML: B, mode: Parser_Ext.Mode): (scala.Option[ParseTree], Seq[Predef.String]) = {
    val reporter = Reporter.create
    val t = Parser_Ext.parseWith(None(), String(content), isSysML, mode, reporter)
    (if (t.nonEmpty) scala.Some(t.get) else scala.None,
      reporter.messages.elements.map(m => s"${m.posOpt.map(_.offset).getOrElse(Z(-1))}: ${m.text}"))
  }

  def check(files: Vector[Os.Path]): Unit = {
    for (f <- files) {
      val content = conversions.String.toCis(f.read)
      assert(Parser_Ext.docInfo(None(), f.read).lineOffsets == message.DocInfo.create(None(), f.read).lineOffsets, s"$f: line offsets")
      val t = parse(f, Parser_Ext.SllThenLl)
      val ls = leaves(t)
      // every token is a leaf, in order, with its text at its position
      val toks = tokens(f)
      assert(ls.size == toks.size, s"$f: ${ls.size} leaves, ${toks.size} tokens")
      for ((l, (o, text)) <- ls.zip(toks)) {
        val pos = l.posOpt.get
        assert(pos.offset.toLong == o && l.text.value == text, s"$f: leaf ${l.text} at ${pos.offset}, token $text at $o")
        assert(ops.StringOps.substring(content, pos.offset, pos.offset + pos.length) == l.text, s"$f: ${l.text} at ${pos.offset}")
      }
      checkSpans(f, t)
      // SLL first gives the same tree as LL only
      assert(fingerprint(t) == fingerprint(parse(f, Parser_Ext.LlOnly)), s"$f: SLL and LL trees differ")
    }
  }

  "the standard library parses, each token is a leaf, and SLL and LL agree" in {
    assert(library.size == 94)
    check(library)
  }

  "the pilot's examples parse, each token is a leaf, and SLL and LL agree" in {
    assert(examples.size == 313)
    check(examples)
  }

  "rule nodes span their tokens, also with empty rule nodes at either end" in {
    for (src <- Seq("package P { part p; }", "package P { port def P; }")) {
      val (t, ms) = messages(src, T, Parser_Ext.SllThenLl)
      assert(ms.isEmpty, ms)
      checkSpans(src, t.get)
    }
  }

  "syntax and lexer errors are reported as by LL only, once" in {
    for ((src, isSysML) <- Seq(("package P { part def A }", T), ("package P { part def A; part a : ; }", T),
                               ("package P;\n`\n", T), ("package P { classifier C }", F))) {
      val (t, ms) = messages(src, isSysML, Parser_Ext.SllThenLl)
      val (_, msLL) = messages(src, isSysML, Parser_Ext.LlOnly)
      assert(t.isEmpty && ms.nonEmpty && ms == msLL, s"$src: $ms vs LL only $msLL")
    }
  }

  "offsets count code points when a character is outside the Basic Multilingual Plane" in {
    val src = "package P { doc /* \uD83D\uDE00 */ part def '\uD83D\uDE00'; }"
    val (t, ms) = messages(src, T, Parser_Ext.SllThenLl)
    assert(ms.isEmpty, ms)
    val ls = leaves(t.get)
    val name = ls.find(_.text.value == "'\uD83D\uDE00'").get
    assert(name.posOpt.get.offset == Z(src.codePointCount(0, src.indexOf("'\uD83D"))))
    assert(name.posOpt.get.length == Z(3))
    checkSpans(src, t.get)
  }

  "speed on the standard library" in {
    if (Os.env("KERML_PARSE_BENCH").isEmpty) {
      println("KERML_PARSE_BENCH is not set: skipped")
    } else {
      val contents = library.map(f => (f, f.read))
      def time(rounds: Int)(body: => Unit): Vector[Double] = for (_ <- (1 to rounds).toVector) yield {
        val t0 = java.lang.System.nanoTime
        body
        (java.lang.System.nanoTime - t0) / 1e6
      }
      def antlrOnly(mode: Parser_Ext.Mode): Unit = for ((f, c) <- contents) Parser_Ext.antlrParse(Some(f.toUri), c, isSysML(f), mode, Reporter.create)
      def withConversion(mode: Parser_Ext.Mode): Unit = for ((f, c) <- contents) Parser_Ext.parseWith(Some(f.toUri), c, isSysML(f), mode, Reporter.create)
      def parallel(mode: Parser_Ext.Mode): Unit = contents.par_foreach(fc => Parser_Ext.parseWith(Some(fc._1.toUri), fc._2, isSysML(fc._1), mode, Reporter.create))
      val cases = Vector[(Predef.String, () => Unit)](
        "ANTLR, LL only" -> (() => antlrOnly(Parser_Ext.LlOnly)),
        "ANTLR, SLL then LL" -> (() => antlrOnly(Parser_Ext.SllThenLl)),
        "ANTLR and conversion, SLL then LL" -> (() => withConversion(Parser_Ext.SllThenLl)),
        "ANTLR and conversion, SLL then LL, files in parallel" -> (() => parallel(Parser_Ext.SllThenLl)))
      for ((name, body) <- cases) {
        val warm = time(5)(body())
        val ms = time(10)(body()).sorted
        println(f"$name: first run ${warm.head}%.0f ms; after warm-up: median ${ms(ms.size / 2)}%.0f ms, best ${ms.head}%.0f ms")
      }
    }
  }

  implicit class ParForeach[T](v: Vector[T]) {
    def par_foreach(f: T => Unit): Unit = {
      import scala.jdk.CollectionConverters._
      v.asJava.parallelStream.forEach(x => f(x))
    }
  }
}
