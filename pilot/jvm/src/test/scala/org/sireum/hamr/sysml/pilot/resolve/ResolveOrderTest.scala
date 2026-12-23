// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.test._

/** The pilot's listings of its files loaded and resolved in other orders (PilotResolve with -Dload=<order>
  * -Dresolve=<order>: <name>-resolved-<order>.txt, for reverse and shuffle:1), compared with the port's resolution in
  * the same orders (ResolveComparison: a listing's O and F lines give them). The pilot's results depend on the order
  * only in which lazily computed implied types and featuring types exist when it is listed, and in which failed
  * links its resource cache has forgotten when an element is transformed (the design doc, phase 2 step 7); the floors
  * are those counts in each order. A listing that is not there is skipped. */
class ResolveOrderTest extends TestSuite with ResolveComparison {

  /** compare for listing <name>-resolved-<order>.txt, if it is in the dumps folder (root and aadl are only evaluated
    * then: they may download). */
  def compareInOrder(name: Predef.String, order: Predef.String, root: => Os.Path, floors: (Int, Int, Int, Int, Int, Int),
                     aadl: => Os.Path = aadlDir): Unit = {
    for (d <- dumps) {
      val listing = d / s"$name-resolved-$order.txt"
      if (listing.exists) {
        compare(listing = listing, root = root, floor = floors._1, genFloor = floors._2, createdGenFloor = floors._3,
          featuringFloor = floors._4, bindingFloor = floors._5, createdRefFloor = floors._6, aadl = aadl)
      } else {
        println(s"skipped: $listing does not exist")
      }
    }
  }

  lazy val codegenModels: Os.Path = hamrDir / "codegen" / "jvm" / "src" / "test" / "resources" / "models"
  lazy val handwrittenModels: Os.Path = hamrDir / "sysml" / "pilot" / "jvm" / "src" / "test" / "resources" / "models"
  lazy val evaluationModels: Os.Path = hamrDir / "sysml" / "pilot" / "jvm" / "src" / "test" / "resources" / "evaluation"
  lazy val frontendModels: Os.Path = hamrDir / "sysml" / "frontend" / "jvm" / "src" / "test" / "resources" / "models"

  // floors: references, implied general types, created elements' implied general types, implicit featuring types,
  // implicit binding connectors, created elements' references
  for ((order, library, sysml, frontend) <- Seq(
    ("reverse", (31921, 36121, 44742, 70221, 12054, 46226), (16866, 25423, 24808, 40508, 6426, 33891),
      (24366, 30998, 27625, 47632, 7131, 39828)),
    ("shuffle1", (31921, 36121, 44742, 70221, 12054, 46226), (16866, 25423, 24810, 40504, 6426, 33891),
      (24366, 30998, 27627, 47628, 7131, 39828)))) {

    s"the standard library resolves as in the pilot ($order)" in {
      compareInOrder(name = "library", order = order, root = pilotDir / "sysml.library", floors = library)
    }

    s"the KerML examples resolve as in the pilot ($order)" in {
      compareInOrder(name = "kerml", order = order, root = pilotDir / "kerml",
        floors = (3234, 2726, 1815, 3748, 466, 2071))
    }

    s"the SysML examples resolve as in the pilot ($order)" in {
      compareInOrder(name = "sysml", order = order, root = pilotDir / "sysml", floors = sysml)
    }

    s"HAMR's code generator models resolve as in the pilot ($order)" in {
      compareInOrder(name = "codegen", order = order, root = codegenModels,
        floors = (13167, 9352, 6268, 13407, 1585, 14976))
    }

    s"the hand-written models resolve as in the pilot ($order)" in {
      compareInOrder(name = "handwritten", order = order, root = handwrittenModels,
        floors = (111, 192, 149, 260, 37, 216))
    }

    s"the evaluation models resolve as in the pilot ($order)" in {
      compareInOrder(name = "evaluation", order = order, root = evaluationModels,
        floors = (143, 339, 447, 625, 117, 464))
    }

    s"HAMR's front end models resolve as in the pilot ($order)" in {
      compareInOrder(name = "frontend", order = order, root = frontendModels, floors = frontend)
    }
    s"loonwerks' SysML-CASE models resolve as in the pilot ($order)" in {
      compareInOrder(name = "sysmlcase", order = order, root = sysmlCaseModels, floors = (2854, 4866, 6572, 9250, 1796, 7410),
        aadl = aadlReleaseDir)
    }
  }
}
