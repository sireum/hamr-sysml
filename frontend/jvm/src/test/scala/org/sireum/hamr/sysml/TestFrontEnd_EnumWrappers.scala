package org.sireum.hamr.sysml

import org.sireum._
import org.sireum.hamr.ir
import org.sireum.hamr.sysml.FrontEnd.Input
import org.sireum.message.Reporter

/** Enumerated data and constructor-valued properties in AIR (Instantiate.wrappedEnumH, enumWrapperOf,
  * processEnumAs, constructedValue): an AADL data def wrapping an enum def (`:> value : E` or
  * `attribute :>> value : E`) is the enumeration E, also where GUMBO names the wrapper; one with properties of its own
  * is an enumeration of its own name with them; a struct with an enum-typed value keeps its fields; each use of an
  * enumeration has its own identifier; a property written with its constructor, `new T(v)`, has v's value. */
class TestFrontEnd_EnumWrappers extends TestFrontEnd {

  val model: String =
    st"""package EW {
        |  private import HAMR::*;
        |
        |  enum def E { enum A; enum B; }
        |
        |  part def Data_E :> AADL::Data { :> value : E; }
        |  part def Data_E2 :> AADL::Data { attribute :>> value : E; }
        |  part def Named_E :> Data {
        |    attribute :>> value : E;
        |    attribute :>> Native_Name = "pkg/msg/E";
        |  }
        |  part def St :> Struct {
        |    attribute :>> value : E;
        |    part count : HAMR_Base_Types::Integer_32;
        |  }
        |  part def Pair :> Struct {
        |    part a : Data_E;
        |    part b : Data_E;
        |    attribute c : E;
        |    attribute d : E;
        |  }
        |
        |  part def T :> Thread {
        |    out port p1 : DataPort { out :>> type : Data_E; }
        |    out port p2 : DataPort { out :>> type : Data_E2; }
        |    out port p3 : DataPort { out :>> type : Named_E; }
        |    out port p4 : DataPort { out :>> type : St; }
        |    out port p5 : DataPort { out :>> type : Pair; }
        |    out port p6 : DataPort { out :>> type : E; }
        |    in port q1 : EventDataPort {
        |      in :>> type : Data_E;
        |      attribute :>> Queue_Size = new Communication_Properties::Queue_Size(3);
        |    }
        |    in port q2 : EventDataPort {
        |      in :>> type : Data_E;
        |      attribute :>> Queue_Size = 3;
        |    }
        |    attribute :>> Dispatch_Protocol = Periodic;
        |    attribute :>> Period = new Timing_Properties::Period(10 [ms]);
        |
        |    language "GUMBO" /*{
        |      state
        |        s : EW::Data_E;
        |      initialize
        |        modifies s;
        |        guarantee initS:
        |          s == EW::E.A;
        |    }*/
        |  }
        |  part def T2 :> Thread {
        |    attribute :>> Dispatch_Protocol = Periodic;
        |    attribute :>> Period = 10 [ms];
        |  }
        |
        |  part def Pr :> Process {
        |    part t : T;
        |    part t2 : T2;
        |  }
        |
        |  part def Root :> System {
        |    part pr : Pr;
        |  }
        |}
        |""".render

  lazy val air: ir.Aadl = {
    val reporter = Reporter.create
    val (_, modelElements, _) = FrontEnd.typeCheck(par = par, inputs = libDefs :+ Input(content = model,
      fileUri = Some("file:///enum-wrappers.sysml")), store = Map.empty, reporter = reporter)
    if (reporter.hasError) {
      reporter.printMessages()
    }
    assert(!reporter.hasError)
    val roots = modelElements.filter(m => m.model.components(0).identifier.name == ISZ[String]("Root_Instance"))
    assert(roots.size == 1, modelElements.map(m => m.model.components(0).identifier.name).string)
    roots(0).model
  }

  def thread(id: String): ir.Component = {
    val pr = air.components(0).subComponents.filter(c => c.identifier.name(c.identifier.name.lastIndex) == String("pr"))(0)
    return pr.subComponents.filter(c => c.identifier.name(c.identifier.name.lastIndex) == id)(0)
  }

  def port(id: String): ir.FeatureEnd = {
    return thread("t").features.filter(f => f.identifier.name(f.identifier.name.lastIndex) == id)(0).asInstanceOf[ir.FeatureEnd]
  }

  def dataComponent(classifier: String): ir.Component = {
    val cs = air.dataComponents.filter(c => c.classifier.get.name == classifier)
    assert(cs.size == 1, s"$classifier: ${cs.size} data components")
    return cs(0)
  }

  def propertyNames(c: ir.Component): ISZ[String] = {
    return for (p <- c.properties) yield st"${(p.name.name, "::")}".render
  }

  "a wrapper with no property of its own is its enum, written either way; an enum def payload too" in {
    for (p <- ISZ[String]("p1", "p2", "p6")) {
      assert(port(p).classifier.get.name == String("EW::E"), s"$p: ${port(p).classifier}")
    }
    val e = dataComponent("EW::E")
    assert(propertyNames(e) == ISZ[String]("Data_Model::Data_Representation", "Data_Model::Enumerators"), propertyNames(e).string)
    assert(air.dataComponents.filter(c => c.classifier.get.name == String("EW::Data_E")).isEmpty)
  }

  "a wrapper with properties of its own is an enumeration of its own name, with them" in {
    assert(port("p3").classifier.get.name == String("EW::Named_E"))
    val n = dataComponent("EW::Named_E")
    val names = propertyNames(n)
    assert(ops.ISZOps(names).contains("Data_Model::Enumerators"), names.string)
    assert(ops.ISZOps(names).contains("HAMR::Native_Name"), names.string)
  }

  "a struct with an enum-typed value is a struct: it keeps its fields" in {
    assert(port("p4").classifier.get.name == String("EW::St"))
    val st = dataComponent("EW::St")
    val fields: ISZ[String] = for (s <- st.subComponents) yield s.identifier.name(s.identifier.name.lastIndex)
    assert(ops.ISZOps(fields).contains("count"), fields.string)
  }

  "each use of an enumeration has its own identifier" in {
    val pair = dataComponent("EW::Pair")
    val fields: ISZ[String] = for (s <- pair.subComponents) yield s.identifier.name(s.identifier.name.lastIndex)
    assert(fields == ISZ[String]("a", "b", "c", "d"), fields.string)
  }

  "GUMBO naming a wrapper names its enum" in {
    val gumbo = thread("t").annexes.filter(a => a.name == String("GUMBO"))(0).clause.asInstanceOf[ir.GclSubclause]
    assert(gumbo.state(0).classifier == String("EW::E"), gumbo.state(0).classifier)
  }

  "a property written with its constructor has the constructed value" in {
    def period(c: ir.Component): ISZ[ir.PropertyValue] = {
      return c.properties.filter(p => p.name.name == ISZ[String]("Timing_Properties::Period"))(0).propertyValues
    }
    assert(period(thread("t")) == period(thread("t2")), s"${period(thread("t"))} vs ${period(thread("t2"))}")
    def queueSize(f: ir.FeatureEnd): ISZ[ir.PropertyValue] = {
      return f.properties.filter(p => p.name.name == ISZ[String]("Communication_Properties::Queue_Size"))(0).propertyValues
    }
    assert(queueSize(port("q1")) == queueSize(port("q2")), s"${queueSize(port("q1"))} vs ${queueSize(port("q2"))}")
  }
}
