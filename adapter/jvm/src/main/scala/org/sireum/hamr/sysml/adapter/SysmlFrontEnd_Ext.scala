package org.sireum.hamr.sysml.adapter

import org.sireum._
import org.sireum.hamr.ir.SysmlAst
import org.sireum.hamr.sysml.parser.SysMLParser_Ext

object SysmlFrontEnd_Ext {

  val kind: Predef.String = "SysmlAdapter"

  def parse(uriOpt: Option[String], content: String): (Option[SysmlAst.TopUnit], ISZ[message.Message]) = {
    val reporter = message.Reporter.create
    val r: Option[SysmlAst.TopUnit] =
      try {
        SysMLParser_Ext.parseH(uriOpt, content, T, reporter)
      } catch {
        case _: StackOverflowError =>
          reporter.error(None(), kind, "The SysML front end ran out of stack (nesting too deep)")
          None()
        case scala.util.control.NonFatal(e) =>
          // (a Slang halt or assertion is a java.lang.Error, which NonFatal includes)
          reporter.error(None(), kind, s"The SysML front end failed: $e")
          None()
      }
    return (if (reporter.hasError) None() else r, reporter.messages)
  }
}
