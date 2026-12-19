// #Sireum
// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.build

import org.sireum._
import org.sireum.message.Reporter
import org.sireum.parser.ParseTree
import org.sireum.hamr.sysml.kerml.build.{Language, TreeBuilder}
import org.sireum.hamr.sysml.kerml.model.{ElementFile, ElementFileBuilder}
import org.sireum.hamr.sysml.kerml.xtext.{Grammar, Xtext}
import org.sireum.hamr.sysml.pilot.metamodel.{Grammars, Metamodel}

/** Builds a file's elements from its parse tree, with the pilot's grammars and metamodel. */
object Builder {

  @pure def grammar(text: String): Grammar = {
    Xtext.parse(text) match {
      case Either.Left(g) => return g
      case Either.Right(e) => halt(e)
    }
  }

  /** KerML: its grammar with KerMLExpressions, as the pilot composes them. */
  val kerml: Language = Language.create(ISZ(grammar(Grammars.kerml), grammar(Grammars.kermlExpressions)))

  /** SysML: its grammar with KerMLExpressions. */
  val sysml: Language = Language.create(ISZ(grammar(Grammars.sysml), grammar(Grammars.kermlExpressions)))

  /** The elements of a file (its URI, its content, and its parse tree). */
  def build(uri: String, content: String, tree: ParseTree, isSysML: B, reporter: Reporter): ElementFile = {
    // a record stored in another is a copy, so the elements are in tb.b
    val tb = TreeBuilder(lang = if (isSysML) sysml else kerml, table = Metamodel.table, hooks = PilotHooks(),
      b = ElementFileBuilder.create(uri), reporter = reporter, source = conversions.String.toCis(content),
      leafSymbols = MSZ(), nodeSymbols = MSZ(), nodeRules = MSZ(), lastEnd = 0)
    tb.buildRoot(tree)
    return tb.b.freeze()
  }

  /** The elements of a file as the pilot has them once it is loaded, before anything is resolved: built, then
    * post-processed. */
  def load(uri: String, content: String, tree: ParseTree, isSysML: B, reporter: Reporter): ElementFile = {
    return PostProcessors.postProcessAll(
      build(uri = uri, content = content, tree = tree, isSysML = isSysML, reporter = reporter), isSysML)
  }
}
