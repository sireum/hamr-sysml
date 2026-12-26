// #Sireum
package org.sireum.hamr.sysml.adapter

import org.sireum._
import org.sireum.hamr.codegen.common.parsers.SourceText
import org.sireum.hamr.ir.SysmlAst
import org.sireum.message.Reporter

/** hamr/sysml's front end (`SysMLParser`), guarded (`RobustParsers-requirements.md` §7.11, acceptance). */
@ext object SysmlFrontEnd {
  /** The front end's AST of `content`, and its messages. Accepted (`Some`) only if it reports no error: run with a fresh
    * reporter, the lexer's errors reported (the front end reports them since hamr-sysml 41d3875), the AST builder's errors
    * counted although it returns a tree, and a halt, an exception, or a stack overflow turned into an error. */
  def parse(uriOpt: Option[String], content: String): (Option[SysmlAst.TopUnit], ISZ[message.Message]) = $
}

/** The SysML adapter (§7.11): hamr/sysml's AST of a file, indexed with exact spans (`SysmlIndex`). */
object SysmlAdapter {

  /** The index of `content`, or `None()` if the front end does not accept it. The front end's messages, and the GUMBO
    * re-scan's, go to `reporter`. */
  def parse(uriOpt: Option[String], content: String, reporter: Reporter): Option[SysmlIndex] = {
    val (topOpt, messages) = SysmlFrontEnd.parse(uriOpt, content)
    reporter.reports(messages)
    topOpt match {
      case Some(top) => return Some(SysmlIndex.build(SourceText.create(uriOpt, content), top, reporter))
      case _ => return None()
    }
  }
}
