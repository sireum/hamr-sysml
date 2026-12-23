// #Sireum
package org.sireum.hamr.sysml.instantiation

import org.sireum._
import org.sireum.hamr.ir
import org.sireum.hamr.ir.MTransformer
import org.sireum.lang.{ast => AST}

/** The names AIR gives the AADL base types of the SysML library. The AADL working group's Base_Types names
  * Boolean, Float, Float_32, Float_64 and String Data_Boolean and the like; HAMR_Base_Types re-exports Base_Types
  * with AADL's names as aliases, and has HAMR's Character. AIR and codegen keep AADL's names (Base_Types::Boolean,
  * ...). The model is resolved with the library's names, and the AIR of an instantiated model is then renamed
  * (toAir): classifiers, classifier property values, and the names, types and state variables' classifiers in its
  * GUMBO annexes. A name in HAMR_Base_Types is first the same name in Base_Types (an alias or a re-exported member,
  * as written in GUMBO, or Character). A library with AADL's names (HAMR's older copy) needs no renaming. */
object AirNames {

  val baseTypes: String = "Base_Types"

  val hamrBaseTypes: String = "HAMR_Base_Types"

  /** Each library name of a base type that AIR names otherwise, with that AIR name (after HAMR_Base_Types::X is
    * Base_Types::X). */
  val renamed: ISZ[(ISZ[String], ISZ[String])] = ISZ(
    (ISZ(baseTypes, "Data_Boolean"), ISZ(baseTypes, "Boolean")),
    (ISZ(baseTypes, "Data_Float"), ISZ(baseTypes, "Float")),
    (ISZ(baseTypes, "Data_Float_32"), ISZ(baseTypes, "Float_32")),
    (ISZ(baseTypes, "Data_Float_64"), ISZ(baseTypes, "Float_64")),
    (ISZ(baseTypes, "Data_String"), ISZ(baseTypes, "String")),
    (ISZ(hamrBaseTypes, "Character"), ISZ(baseTypes, "Character")))

  /** The AIR name of the type with library name name. */
  @pure def airName(name0: ISZ[String]): ISZ[String] = {
    val name: ISZ[String] =
      if (name0.size == 2 && name0(0) == hamrBaseTypes && name0(1) != "Character") ISZ(baseTypes, name0(1))
      else name0
    var i: Z = 0
    while (i < renamed.size) {
      if (renamed(i)._1 == name) {
        return renamed(i)._2
      }
      i = i + 1
    }
    return name
  }

  /** The library name of the type that AIR names air: air itself if the library has it (has), else the library name
    * renamed to air, if any (else air). */
  @pure def libraryName(air: ISZ[String], has: ISZ[String] => B @pure): ISZ[String] = {
    if (has(air)) {
      return air
    }
    var i: Z = 0
    while (i < renamed.size) {
      if (renamed(i)._2 == air) {
        return renamed(i)._1
      }
      i = i + 1
    }
    return air
  }

  /** The AIR name of the classifier with library name name (segments separated by "::"). */
  @pure def airClassifierName(name: String): String = {
    val ids = ops.StringOps(name).split((c: C) => c == ':')
    val n = airName(ids)
    return if (n == ids) name else st"${(n, "::")}".render
  }

  /** a with the base types' library names renamed to their AIR names. */
  def toAir(a: ir.Aadl): ir.Aadl = {
    val r = Renamer()
    return r.transformAadl(a).getOrElse(a)
  }

  @record class Renamer() extends MTransformer {

    override def preClassifier(o: ir.Classifier): MTransformer.PreResult[ir.Classifier] = {
      val n = airClassifierName(o.name)
      return MTransformer.PreResult(T, if (n == o.name) MNone() else MSome(o(name = n)))
    }

    override def preClassifierProp(o: ir.ClassifierProp): MTransformer.PreResult[ir.PropertyValue] = {
      val n = airClassifierName(o.name)
      return MTransformer.PreResult(T, if (n == o.name) MNone() else MSome(o(name = n)))
    }

    override def preGclStateVar(o: ir.GclStateVar): MTransformer.PreResult[ir.GclStateVar] = {
      val n = airClassifierName(o.classifier)
      return MTransformer.PreResult(T, if (n == o.classifier) MNone() else MSome(o(classifier = n)))
    }

    override def pre_langastName(o: AST.Name): MTransformer.PreResult[AST.Name] = {
      val ids: ISZ[String] = for (id <- o.ids) yield id.value
      val n = airName(ids)
      if (n == ids) {
        return MTransformer.PreResult(T, MNone())
      }
      // (a renamed name has as many segments as its AIR name: each keeps its position)
      val newIds: ISZ[AST.Id] = for (i <- o.ids.indices) yield o.ids(i)(value = n(i))
      return MTransformer.PreResult(T, MSome(o(ids = newIds)))
    }

    override def pre_langastTypedName(o: AST.Typed.Name): MTransformer.PreResult[AST.Typed] = {
      val n = airName(o.ids)
      return MTransformer.PreResult(T, if (n == o.ids) MNone() else MSome(o(ids = n)))
    }
  }
}
