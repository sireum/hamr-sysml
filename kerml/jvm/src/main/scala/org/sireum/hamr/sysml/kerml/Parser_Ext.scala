package org.sireum.hamr.sysml.kerml

import org.antlr.v4.runtime._
import org.antlr.v4.runtime.atn.PredictionMode
import org.antlr.v4.runtime.misc.ParseCancellationException
import org.antlr.v4.runtime.tree.{ErrorNode, TerminalNode}
import org.sireum._
import org.sireum.hamr.sysml.parser.{KerMLv2Lexer, KerMLv2Parser, SysMLv2Lexer, SysMLv2Parser}
import org.sireum.message.{DocInfo, PosInfo, Reporter}
import org.sireum.parser.ParseTree

object Parser_Ext {

  /** How ANTLR predicts alternatives: SLL first and LL only if SLL fails (the usual fast setting), or LL only. */
  sealed trait Mode
  case object SllThenLl extends Mode
  case object LlOnly extends Mode

  def parse(uriOpt: Option[String], content: String, isSysML: B, reporter: Reporter): Option[ParseTree] =
    parseWith(uriOpt, content, isSysML, SllThenLl, reporter)

  def parseWith(uriOpt: Option[String], content: String, isSysML: B, mode: Mode, reporter: Reporter): Option[ParseTree] = {
    val (ctx, parser) = antlrParse(uriOpt, content, isSysML, mode, reporter)
    if (reporter.hasError || ctx == null) return None()
    Some(convert(ctx, parser.getVocabulary, parser.getRuleNames, docInfo(uriOpt, content)))
  }

  /** DocInfo.create without its quadratic appends: the code-point offset of each line's start. */
  def docInfo(uriOpt: Option[String], content: String): DocInfo = {
    val s = content.value
    val starts = new scala.collection.mutable.ArrayBuilder.ofInt
    starts += 0
    var i = 0
    var cp = 0
    while (i < s.length) {
      val c = s.charAt(i)
      if (c == '\n') starts += cp + 1
      if (!(Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s.charAt(i + 1)))) cp += 1
      i += 1
    }
    val a = starts.result()
    val offsets = new IS[Z, U32](Z, a, Z.MP(a.length), U32(0).boxer)
    DocInfo(uriOpt, offsets)
  }

  /** ANTLR's own parse, with syntax errors reported to reporter. */
  def antlrParse(uriOpt: Option[String], content: String, isSysML: B, mode: Mode,
                 reporter: Reporter): (ParserRuleContext, org.antlr.v4.runtime.Parser) = {
    val input = CharStreams.fromString(content.value)
    val lexer: Lexer = if (isSysML) new SysMLv2Lexer(input) else new KerMLv2Lexer(input)
    lexer.removeErrorListeners()
    val tokens = new CommonTokenStream(lexer)
    val parser: org.antlr.v4.runtime.Parser = if (isSysML) new SysMLv2Parser(tokens) else new KerMLv2Parser(tokens)
    parser.removeErrorListeners()
    lazy val docInfo = Parser_Ext.docInfo(uriOpt, content)
    val kind = if (isSysML) "SysMLv2Parser" else "KerMLv2Parser"
    val listener = new BaseErrorListener {
      override def syntaxError(recognizer: Recognizer[_, _], offendingSymbol: Object, line: Int, charPositionInLine: Int,
                               msg: Predef.String, e: RecognitionException): Unit = {
        val (offset, length) = offendingSymbol match {
          case t: Token if t.getStartIndex >= 0 => (t.getStartIndex.toLong, scala.math.max(1L, (t.getStopIndex - t.getStartIndex + 1).toLong))
          case _ => (docInfo.lineOffsets(line - 1).value.toLong + charPositionInLine, 1L)
        }
        reporter.error(Some(PosInfo(docInfo, U64((offset << 32) | length))), kind, msg)
      }
    }
    lexer.addErrorListener(listener)
    def root(p: org.antlr.v4.runtime.Parser): ParserRuleContext = p match {
      case p: SysMLv2Parser => p.entryRuleRootNamespace()
      case p: KerMLv2Parser => p.entryRuleRootNamespace()
    }
    mode match {
      case SllThenLl =>
        parser.getInterpreter.setPredictionMode(PredictionMode.SLL)
        parser.setErrorHandler(new BailErrorStrategy)
        try {
          return (root(parser), parser)
        } catch {
          case _: ParseCancellationException =>
            tokens.seek(0)
            parser.reset()
            parser.getInterpreter.setPredictionMode(PredictionMode.LL)
            parser.setErrorHandler(new DefaultErrorStrategy)
        }
      case LlOnly =>
    }
    parser.addErrorListener(listener)
    (root(parser), parser)
  }

  /** Converts an ANTLR parse tree to a Slang one. */
  def convert(ctx: ParserRuleContext, vocabulary: Vocabulary, ruleNames: Array[Predef.String], docInfo: DocInfo): ParseTree = {
    val tokenNames = new Array[String](vocabulary.getMaxTokenType + 1)
    for (i <- 0 to vocabulary.getMaxTokenType) {
      val literal = vocabulary.getLiteralName(i)
      tokenNames(i) = String(if (literal != null) literal else vocabulary.getSymbolicName(i))
    }
    val rules = ruleNames.map(String(_))

    def rec(ctx: ParserRuleContext): ParseTree = {
      val n = ctx.getChildCount
      val a = new Array[AnyRef](n)
      var j = 0
      var i = 0
      while (i < n) {
        ctx.getChild(i) match {
          case _: ErrorNode =>
          case t: TerminalNode =>
            val tok = t.getSymbol
            if (tok.getType != Token.EOF) {
              val start = tok.getStartIndex.toLong
              val length = (tok.getStopIndex - tok.getStartIndex + 1).toLong
              a(j) = ParseTree.Leaf(String(tok.getText), tokenNames(tok.getType), S32(tok.getType), F,
                Some(PosInfo(docInfo, U64((start << 32) | length))))
              j += 1
            }
          case c: ParserRuleContext =>
            a(j) = rec(c)
            j += 1
        }
        i += 1
      }
      val children = new IS[S32, ParseTree](S32, a, Z.MP(j), $internal.IdentityBoxer)
      ParseTree.Node(children, rules(ctx.getRuleIndex), S32(ctx.getRuleIndex))
    }

    rec(ctx)
  }
}
