package org.sireum.hamr.sysml

import org.sireum._
import org.sireum.hamr.sysml.FrontEnd.{Input, Kind, Status}
import org.sireum.hamr.sysml.air.NewFrontEnd
import org.sireum.message.Reporter

/** The façade's selection and the new front end through it (phase 3, step 3): FrontEnd.selectedFrom, FrontEnd.run(New)
  * on small models (with the AADL libraries, as every suite gives them), and, with HAMR_SYSML_PARITY_TARGETS, on every
  * target of the phase 3 manifest: no exception, no internal error, and each target's status as expected. */
class TestFrontEnd_NewPath extends TestFrontEnd {

  def runNew(inputs: ISZ[Input]): (FrontEnd.Result, Reporter) = {
    val reporter = Reporter.create
    (FrontEnd.run(kind = Kind.New, par = par, inputs = inputs, store = Map.empty, reporter = reporter), reporter)
  }

  def model(text: Predef.String): ISZ[Input] = libDefs :+ Input(content = String(text), fileUri = Some(String("file:///m.sysml")))

  "the selection: old when unset, old or new as named, an error otherwise; the new one announced" in {
    val r = Reporter.create
    assert(FrontEnd.selectedFrom(None(), r) == Some(Kind.Old) && r.messages.isEmpty)
    assert(FrontEnd.selectedFrom(Some(String("old")), r) == Some(Kind.Old) && r.messages.isEmpty)
    assert(FrontEnd.selectedFrom(Some(String("new")), r) == Some(Kind.New) && r.messages.size == 1 && r.messages(0).isInfo)
    val bad = Reporter.create
    assert(FrontEnd.selectedFrom(Some(String("New")), bad) == None() && bad.hasError, bad.messages.string)
  }

  "the new front end: a model without a system root is Ok with no models" in {
    val (res, r) = runNew(model("package P {\n  private import AADL::*;\n  part def T :> Thread;\n}\n"))
    assert(res.status == Status.Ok && res.models.isEmpty && !r.hasError && res.impl == FrontEnd.NewImpl(), r.messages.string)
  }

  "the new front end: an unresolved name is a ModelError with the linker's message" in {
    val (res, r) = runNew(model("package P {\n  private import AADL::*;\n  part def T :> Threads;\n}\n"))
    assert(res.status == Status.ModelError && res.models.isEmpty, r.messages.string)
    assert(r.messages.elements.exists(m => m.isError.value && m.text == String("Couldn't resolve reference to Classifier 'Threads'.") &&
      m.posOpt.exists(p => p.beginLine == Z(3) && p.uriOpt == Some(String("file:///m.sysml")))), r.messages.string)
  }

  "the new front end: a syntax error is an InputError; an input without a URI is named by its index" in {
    val (res, r) = runNew(model("package P {\n  part def T :> ;\n}\n"))
    assert(res.status == Status.InputError && r.hasError, r.messages.string)
    val (res2, r2) = runNew(libDefs :+ Input(content = String("package Q {\n  part def U :> Nope;\n}\n"), fileUri = None()))
    assert(res2.status == Status.ModelError && r2.messages.elements.exists(m =>
      m.posOpt.exists(_.uriOpt == Some(st"file:///input${libDefs.size}.sysml".render))), r2.messages.string)
  }

  "the new front end on every target of the phase 3 manifest (HAMR_SYSML_PARITY_TARGETS)" in {
    Os.env("HAMR_SYSML_PARITY_TARGETS") match {
      case Some(tsv) =>
        val parity = new TestFrontEnd_Parity
        var statuses = scala.collection.immutable.Map.empty[Predef.String, Int]
        var internal = Vector[Predef.String]()
        var selfTyped = Vector[Predef.String]()
        var lines = Vector[Predef.String]()
        for (t <- parity.targets(Os.path(tsv))) {
          val (res, r) = runNew(t.inputs)
          val st = res.status.string.value
          statuses = statuses + (st -> (statuses.getOrElse(st, 0) + 1))
          val errs = r.messages.elements.filter(_.isError.value)
          if (errs.exists(_.kind == NewFrontEnd.frontEndKind)) internal :+= s"${t.kind} ${t.name}"
          // HAMR's models are fixed for D6, so none has a usage typed by itself
          if (r.messages.elements.exists(m => m.isWarning.value && m.text.value.contains("is typed by itself"))) selfTyped :+= s"${t.kind} ${t.name}"
          lines :+= s"${t.kind}\t${t.name}\t$st\t${errs.size}\t${errs.take(2).map(_.text.value).mkString(" | ")}"
        }
        Os.env("HAMR_SYSML_NEWPATH_OUT").foreach(o => Os.path(o).writeOver(lines.mkString("", "\n", "\n")))
        println(s"new front end on ${lines.size} targets: ${statuses.toSeq.sorted.map(p => s"${p._1} ${p._2}").mkString(", ")}")
        for (l <- lines if !l.split('\t')(2).startsWith("Ok")) println(s"  $l")
        assert(internal.isEmpty, s"internal errors: ${internal.mkString(", ")}")
        assert(selfTyped.isEmpty, s"usages typed by themselves (D6): ${selfTyped.mkString(", ")}")
        // until it translates, every target resolves without errors, but the two that expect them (TestFrontEnd_GumboLints'
        // reserved word as a parameter: the parser; TestFrontEnd_NestedAllocation's software.nope: an unresolved name)
        val expectedNotOk = scala.collection.immutable.Map(
          "lint\tkeyword-as-parameter" -> "InputError", "embedded\tnested allocation: software.nope" -> "ModelError")
        val notOk = lines.map(_.split('\t')).filter(f => f(2) != "Ok").map(f => s"${f(0)}\t${f(1)}" -> f(2)).toMap
        assert(notOk == expectedNotOk, s"statuses other than Ok: $notOk")
      case _ => println("HAMR_SYSML_PARITY_TARGETS is not set: skipped")
    }
  }
}
