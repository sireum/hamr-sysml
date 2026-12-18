// #Sireum
package org.sireum.hamr.sysml.kerml.model

import org.sireum._

@enum object FeatureKind {
  "Str"
  "Bool"
  "Int"
  "Real"
  "Enum"
  "Ref"
  "Containment"
}

/** A metamodel class: its name, whether it is abstract, and its direct superclasses (class indices). */
@datatype class ClassInfo(val name: String, val isAbstract: B, val supers: ISZ[Z])

/** A stored feature of a metamodel class: typ is the class (Ref, Containment) or enumeration (Enum) of its
  * values, or -1; default is the metamodel's default value literal, if it has one. */
@datatype class FeatureInfo(val name: String,
                            val owner: Z,
                            val kind: FeatureKind.Type,
                            val many: B,
                            val typ: Z,
                            val default: Option[String])

@datatype class EnumInfo(val name: String, val literals: ISZ[String])

object ClassTable {

  /** The table for classes numbered so that a class comes after its superclasses, and features numbered
    * by owner (as the metamodel generator numbers them). */
  @pure def create(classes: ISZ[ClassInfo], features: ISZ[FeatureInfo], enums: ISZ[EnumInfo]): ClassTable = {
    val nc = classes.size
    val anc = MSZ.create(nc, ISZ[Z]())
    for (c <- 0 until nc) {
      var a = ISZ[Z](c)
      for (s <- classes(c).supers) {
        if (s >= c) {
          halt(s"class ${classes(c).name} comes before its superclass ${classes(s).name}")
        }
        for (x <- anc(s) if !ops.ISZOps(a).contains(x)) {
          a = a :+ x
        }
      }
      anc(c) = a
    }
    val isA = MSZ.create(nc * nc, F)
    for (c <- 0 until nc; a <- anc(c)) {
      isA(c * nc + a) = T
    }
    val classFeatures: ISZ[ISZ[Z]] = for (c <- 0 until nc) yield
      for (f <- features.indices if isA(c * nc + features(f).owner)) yield f
    var classIndex = HashMap.empty[String, Z]
    for (c <- classes.indices) {
      classIndex = classIndex + classes(c).name ~> c
    }
    var featureIndex = HashMap.empty[(Z, String), Z]
    for (c <- 0 until nc; f <- classFeatures(c)) {
      featureIndex = featureIndex + (c, features(f).name) ~> f
    }
    return ClassTable(classes = classes, features = features, enums = enums, ancestors = anc.toIS, isA = isA.toIS,
      classFeatures = classFeatures, classIndex = classIndex, featureIndex = featureIndex)
  }
}

/** A metamodel's classes, stored features and enumerations, with what is derived from them: each class's
  * ancestors (itself first), whether one class is a subclass of another, each class's features, and
  * indices of the classes by name and of each class's features by name. */
@datatype class ClassTable(val classes: ISZ[ClassInfo],
                           val features: ISZ[FeatureInfo],
                           val enums: ISZ[EnumInfo],
                           val ancestors: ISZ[ISZ[Z]],
                           val isA: ISZ[B],
                           val classFeatures: ISZ[ISZ[Z]],
                           val classIndex: HashMap[String, Z],
                           val featureIndex: HashMap[(Z, String), Z]) {

  /** Whether class c is d or a subclass of d. */
  @strictpure def isSubclass(c: Z, d: Z): B = isA(c * classes.size + d)

  @pure def classId(name: String): Option[Z] = {
    return classIndex.get(name)
  }

  /** The feature of class c (its own or inherited) with a name. */
  @pure def featureId(c: Z, name: String): Option[Z] = {
    return featureIndex.get((c, name))
  }

  @pure def enumId(name: String): Option[Z] = {
    for (e <- enums.indices if enums(e).name == name) {
      return Some(e)
    }
    return None()
  }
}
