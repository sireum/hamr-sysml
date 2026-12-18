// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.metamodel

import org.sireum._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.kerml.xtext.{Grammar, Xtext}
import org.sireum.test._

/** The embedded grammars are the release's, and read without errors. */
class GrammarsTest extends TestSuite {

  // hamr-sysml-kerml's test resources, where the pilot's files are downloaded
  lazy val pilot: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources")

  "the embedded grammars are the release's files" in {
    val embedded = Seq(Grammars.kermlExpressions, Grammars.kerml, Grammars.sysml)
    for (i <- 0 until 3) {
      assert(embedded(i) == Os.path(pilot.value.value + "/" + XpectTestUtil.pilotFiles(i)).read, XpectTestUtil.pilotFiles(i))
    }
  }

  "the embedded grammars read without errors" in {
    for (text <- Seq(Grammars.kermlExpressions, Grammars.kerml, Grammars.sysml)) {
      assert(Xtext.parse(text).isLeft)
    }
  }
}
