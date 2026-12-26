// #Sireum
package org.sireum.hamr.sysml.air

import org.sireum._
import org.sireum.message.{Position, Reporter}
import org.sireum.hamr.ir.Aadl
import org.sireum.hamr.sysml.kerml.model.{ElementFile, FileCache, Model}
import org.sireum.hamr.sysml.pilot.{Loader, PilotLibrary}
import org.sireum.hamr.sysml.pilot.resolve.Resolver

/** The new SysML front end (doc/SysmlResolver-design.md, D0; phase 3): the pilot port loads and resolves the
  * inputs with the pilot's standard library, reports what it cannot resolve, and translates the AADL system roots
  * to AIR (phase 3's steps 5 to 9; none yet). HAMR's FrontEnd selects it and post-processes its models. */
object NewFrontEnd {

  /** A SysML (or, by its .kerml extension, KerML) file to load: its URI and its content. */
  @datatype class Input(val uri: String, val content: String) {
    @strictpure def isSysML: B = !ops.StringOps(uri).endsWith(".kerml")
  }

  /** How a run ended: Ok (no error), InputError (an input or the library could not be loaded, or the front end
    * failed: nothing was resolved, as with the old front end's missing type hierarchy), ModelError (loaded, with
    * errors in the model). */
  @enum object Status {
    "Ok"
    "InputError"
    "ModelError"
  }

  /** The result: the status and each translated root's AIR with its position (as Instantiate gives them). */
  @datatype class Result(val status: Status.Type, val models: ISZ[(Aadl, Option[Position])])

  /** The message kind of a failure of the front end itself. */
  val frontEndKind: String = "SysMLv2FrontEnd"

  /** The standard library's files, loaded once per process (they do not change). */
  @memoize def library: ISZ[Loader.Loaded] = {
    return Loader.loadAll(FileCache.empty, PilotLibrary.inputs, Os.numOfProcessors)
  }

  /** run, with any failure of the front end itself (an exception, a halt) reported as an error, InputError. */
  def run(inputs: ISZ[Input], par: Z, reporter: Reporter): Result = {
    return NewFrontEndGuard.guarded(inputs, par, reporter)
  }

  /** Loads the library (once per process) and the inputs (on par cores), and stops with InputError if anything
    * does not load (the parser's and builder's messages reported); resolves the inputs in the order given, the
    * library's files as resolution needs them, reporting after each input what it left unresolved
    * (Diagnostics.reportUnresolved), with D6's fix for the one cause of F5 that resolution shows, a usage named like
    * its type (Diagnostics.reportSelfTyped; F5's other causes are validation errors, phase 4's), and, as warnings, the cyclic resolutions it met and what the evaluator could
    * not do (Resolver.evalErrors); translates (nothing yet: no roots, so a model without errors is Ok with no models). */
  def runUnguarded(inputs: ISZ[Input], par: Z, reporter: Reporter): Result = {
    val lib = library
    for (l <- lib) {
      reporter.reports(l.messages)
    }
    if (ops.ISZOps(lib).exists((l: Loader.Loaded) => l.fileOpt.isEmpty)) {
      reporter.error(None(), frontEndKind, "The SysML v2 standard library did not load")
      return Result(Status.InputError, ISZ())
    }
    val loaded = Loader.loadAll(FileCache.empty,
      for (i <- inputs) yield Loader.Input(uri = i.uri, content = i.content, isSysML = i.isSysML), par)
    var inputError = F
    for (l <- loaded) {
      reporter.reports(l.messages)
      if (l.fileOpt.isEmpty) {
        inputError = T
      }
    }
    if (inputError) {
      return Result(Status.InputError, ISZ())
    }
    val files: ISZ[ElementFile] = (for (l <- lib) yield l.fileOpt.get) ++ (for (l <- loaded) yield l.fileOpt.get)
    val isSysML: ISZ[B] = (for (i <- PilotLibrary.inputs) yield i.isSysML) ++ (for (i <- inputs) yield i.isSysML)
    val r = Resolver.create(Model.create(files, isSysML), PilotLibrary.index, F)
    var hasError = F
    for (j <- inputs.indices) {
      val k = lib.size + j
      val cycles = r.cycles
      r.resolveFile(k)
      if (Diagnostics.reportUnresolved(r, k, inputs(j).content, reporter) > 0) {
        hasError = T
      }
      Diagnostics.reportSelfTyped(r, k, inputs(j).content, reporter)
      if (r.cycles > cycles) {
        reporter.warn(None(), Diagnostics.resolverKind,
          st"${r.cycles - cycles} cyclic resolution(s) met while resolving ${inputs(j).uri}".render)
      }
    }
    for (e <- r.evalErrors) {
      reporter.warn(None(), Diagnostics.resolverKind, st"Not evaluated: $e".render)
    }
    return Result(if (hasError) Status.ModelError else Status.Ok, ISZ())
  }
}

@ext("NewFrontEndGuard_Ext") object NewFrontEndGuard {
  /** NewFrontEnd.runUnguarded; an exception or a halt in it is reported as an error and gives InputError. */
  def guarded(inputs: ISZ[NewFrontEnd.Input], par: Z, reporter: Reporter): NewFrontEnd.Result = $
}
