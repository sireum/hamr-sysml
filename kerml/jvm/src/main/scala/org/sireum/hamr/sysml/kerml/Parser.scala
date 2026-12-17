// #Sireum
package org.sireum.hamr.sysml.kerml

import org.sireum._
import org.sireum.message.Reporter
import org.sireum.parser.ParseTree

/** Parses KerML and SysML files with `hamr-sysml-parser`'s ANTLR 4 parsers, into Slang parse trees.
  *
  * A rule is a `ParseTree.Node` named as in the ANTLR 4 grammars (`ruleFeatureTyping`), whatever its
  * labelled alternative. A token is a `ParseTree.Leaf` named by its literal (`'part'`) or its terminal
  * (`RULE_ID`); hidden tokens (whitespace and notes) are left out. Positions are `PosInfo`s whose offsets
  * count code points, as Slang strings do; the pilot counts UTF-16 code units, so offsets are converted
  * where they are compared with the pilot's.
  */
object Parser {

  /** Parses content as SysML if isSysML, else as KerML. Syntax errors are reported, and then there is no tree. */
  def parse(uriOpt: Option[String], content: String, isSysML: B, reporter: Reporter): Option[ParseTree] = {
    return Ext.parse(uriOpt, content, isSysML, reporter)
  }

  @ext("Parser_Ext") object Ext {
    def parse(uriOpt: Option[String], content: String, isSysML: B, reporter: Reporter): Option[ParseTree] = $
  }
}
