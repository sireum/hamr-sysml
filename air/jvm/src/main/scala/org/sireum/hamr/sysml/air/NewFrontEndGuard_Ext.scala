package org.sireum.hamr.sysml.air

import org.sireum._
import org.sireum.message.Reporter

object NewFrontEndGuard_Ext {

  def guarded(inputs: ISZ[NewFrontEnd.Input], par: Z, reporter: Reporter): NewFrontEnd.Result = {
    try {
      NewFrontEnd.runUnguarded(inputs, par, reporter)
    } catch {
      // halt's errors and other non-fatal throwables, and a stack overflow (deep input); not out of memory and the like
      case t if scala.util.control.NonFatal(t) || t.isInstanceOf[StackOverflowError] =>
        val msg = scala.Option(t.getMessage).getOrElse(t.getClass.getName)
        reporter.error(None(), NewFrontEnd.frontEndKind, String(s"Internal error in the SysML v2 front end: $msg"))
        NewFrontEnd.Result(NewFrontEnd.Status.InputError, ISZ())
    }
  }
}
