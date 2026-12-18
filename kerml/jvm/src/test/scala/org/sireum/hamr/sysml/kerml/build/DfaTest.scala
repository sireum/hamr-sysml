package org.sireum.hamr.sysml.kerml.build

import org.sireum._
import org.sireum.hamr.sysml.kerml.xtext.Xtext
import org.sireum.test._

/** The check that a rule's DFA reads children as its grammar does (Dfa.ambiguities), on small grammars. */
class DfaTest extends TestSuite {

  def ambiguities(rules: Predef.String): ISZ[String] = {
    val g = Xtext.parse(String(s"grammar a.B $rules terminal ID: 'x'; terminal N: '0';")) match {
      case Either.Left(g) => g
      case Either.Right(e) => sys.error(e.value)
    }
    Language.create(ISZ(g)).ambiguities
  }

  "the same child assigned to either of two features is ambiguous" in {
    assert(ambiguities("R: a=ID | b=ID;").nonEmpty)
  }

  "two longer readings of the same children with different features are ambiguous" in {
    assert(ambiguities("R: a=ID c=ID | b=ID d=ID;").nonEmpty)
  }

  "readings that differ before the paths meet are ambiguous" in {
    assert(ambiguities("R: (a=ID | b=ID) c=N;").nonEmpty)
  }

  "readings that differ only in an action are ambiguous" in {
    assert(ambiguities("R: {A} ID | {B} ID; ").nonEmpty)
  }

  "alternatives that the next child tells apart are not ambiguous" in {
    assert(ambiguities("R: a=ID N | b=ID ID;").isEmpty)
  }

  "readings with the same steps are not ambiguous" in {
    assert(ambiguities("R: (a+=ID)? (a+=ID)? c=N;").isEmpty)
  }

  "an optional part and a loop over the same child are not ambiguous when the steps agree" in {
    assert(ambiguities("R: (a+=ID)* | a+=ID;").isEmpty)
  }
}
