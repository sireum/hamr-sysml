package org.sireum.hamr.sysml

import org.scalatest.DoNotDiscover
import org.sireum._
import org.sireum.hamr.ir.{JSON => irJSON}
import org.sireum.hamr.ir.util.Util
import org.sireum.hamr.sysml.FrontEnd.Input
import org.sireum.message.Reporter

/** Type checks an AADL library folder other than the checked-out sysml-aadl-libraries (e.g. a candidate built
  * from the AADL working group's release), alone and with model folders, and prints every message: for moving
  * HAMR to another version of the library. HAMR_SYSML_AADL_LIBRARIES names the folder (with aadl.library and
  * hamr.aadl.library); HAMR_SYSML_MODELS, if set, names model folders separated by ':' (each type checked with
  * the library, and passing if it has no errors). With HAMR_SYSML_AIR_OUT, each model's AIR (its URIs relative to the
  * model and library folders, as TestFrontEnd stores it) is written there, as <model folder relative to
  * HAMR_SYSML_MODELS_ROOT, '/' as '_'>/<instance>.json. Without HAMR_SYSML_AADL_LIBRARIES there is nothing to
  * test. */
@DoNotDiscover
class TestFrontEnd_AadlLibrary extends TestFrontEnd {

  val libraryOpt: Option[Os.Path] = Os.env("HAMR_SYSML_AADL_LIBRARIES").map((p: String) => Os.path(p).canon)

  val airOutOpt: Option[Os.Path] = Os.env("HAMR_SYSML_AIR_OUT").map((p: String) => Os.path(p).canon)

  val modelsRootOpt: Option[Os.Path] = Os.env("HAMR_SYSML_MODELS_ROOT").map((p: String) => Os.path(p).canon)

  val modelDirs: ISZ[Os.Path] = Os.env("HAMR_SYSML_MODELS") match {
    case Some(ms) => for (m <- ops.StringOps(ms).split((c: C) => c == C(':')) if m.size > 0) yield Os.path(m).canon
    case _ => ISZ()
  }

  /** Type checks the library's files and those of model (if any), printing every message; true if there is no
    * error (for the library alone, none but that it has no system to instantiate). */
  def check(library: Os.Path, model: Option[Os.Path]): B = {
    val libInputs: ISZ[Input] = for (f <- getSysmlFiles(library, T)) yield toInput(f)
    val modelInputs: ISZ[Input] = model match {
      case Some(m) => for (f <- getSysmlFiles(m, F)) yield toInput(f)
      case _ => ISZ()
    }
    val reporter = Reporter.create
    val (_, modelElements, _) = FrontEnd.typeCheck(par = par, inputs = libInputs ++ modelInputs, store = Map.empty,
      reporter = reporter)
    reporter.printMessages()
    (airOutOpt, model) match {
      case (Some(out), Some(m)) if !reporter.hasError =>
        val rel: String = modelsRootOpt match {
          case Some(root) => root.relativize(m).value
          case _ => m.value
        }
        val dir = out / ops.StringOps(rel).replaceAllChars('/', '_')
        dir.mkdirAll()
        for (e <- modelElements) {
          val air = Util.relativizePosUris(e.model, ISZ(m, library))
          val f = dir / st"${(e.model.components(0).identifier.name, "_")}.json".render
          f.writeOver(irJSON.fromAadl(air, F))
          println(s"Wrote: $f")
        }
      case _ =>
    }
    // a library alone has nothing to instantiate
    val errors = for (m <- reporter.errors if model.nonEmpty || !ops.StringOps(m.text).contains(noRoots)) yield m
    println(s"${errors.size} errors, ${reporter.warnings.size} warnings")
    return errors.isEmpty
  }

  val noRoots: String = "Could not find any system roots to instantiate"

  libraryOpt match {
    case Some(library) =>
      registerTest(s"library ${library.name}") {
        assert(check(library, None()), "the library has errors")
      }
      for (m <- modelDirs) {
        registerTest(s"model ${m.value}") {
          println(s"Type checking: ${m.toUri}")
          assert(check(library, Some(m)), s"${m.value} has errors")
        }
      }
    case _ =>
  }
}
