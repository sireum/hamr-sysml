// #Sireum
package org.sireum.hamr.sysml.kerml.model

import org.sireum._
import org.sireum.S32._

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

/** In class cls and its subclasses, feature redefining redefines stored feature redefined: setting or getting
  * redefined is setting or getting redefining. redefining is -1 if it is not stored (it is derived). */
@datatype class Redefinition(val cls: Z, val redefined: Z, val redefining: Z)

/** A truth value as an object: a sequence of them is read without boxing (a sequence of B boxes each B it
  * returns). */
@datatype class Truth(val value: B)

object Truth {
  val yes: Truth = Truth(T)
  val no: Truth = Truth(F)
}

/** A number as an object: a sequence of them is read directly (a sequence of Z is read through Z's boxer, a
  * sequence of S32 boxes each S32 it returns). */
@datatype class Num(val value: Z)

object ClassTable {

  /** The table for classes numbered so that a class comes after its superclasses, and features numbered
    * by owner (as the metamodel generator numbers them). Halts if two redefinitions of one feature apply to a
    * class and neither is in a subclass of the other's class. */
  @pure def create(classes: ISZ[ClassInfo], features: ISZ[FeatureInfo], enums: ISZ[EnumInfo],
                   redefinitions: ISZ[Redefinition]): ClassTable = {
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
    // where each feature of each class is stored, following redefinitions (they can chain: general, then a
    // feature typing's type, then a conjugated port typing's conjugatedPortDefinition)
    val nf = features.size
    val stored = MSZ.create(nc * nf, s32"-1")
    for (c <- 0 until nc; f <- classFeatures(c)) {
      var x = f
      var going = T
      while (going && x >= 0) {
        // the redefinition of x that applies to c, in the most specific class
        var best: Z = -1
        for (k <- redefinitions.indices) {
          val r = redefinitions(k)
          if (r.redefined == x && isA(c * nc + r.cls)) {
            if (best < 0 || isA(r.cls * nc + redefinitions(best).cls)) {
              best = k
            } else if (!isA(redefinitions(best).cls * nc + r.cls)) {
              halt(s"${classes(c).name}: ${features(x).name} is redefined in both ${classes(redefinitions(best).cls).name} and ${classes(r.cls).name}")
            }
          }
        }
        if (best < 0) {
          going = F
        } else {
          x = redefinitions(best).redefining
        }
      }
      stored(c * nf + f) = conversions.Z.toS32(x)
    }
    var featureIndex = HashMap.empty[(Z, String), Z]
    for (c <- 0 until nc; f <- classFeatures(c) if stored(c * nf + f) >= s32"0") {
      featureIndex = featureIndex + (c, features(f).name) ~> conversions.S32.toZ(stored(c * nf + f))
    }
    // by class, rows of shared objects (two Truths; one Num per feature number and for -1), so that reading them
    // allocates nothing
    val isARows: ISZ[ISZ[Truth]] = for (c <- 0 until nc) yield
      for (d <- 0 until nc) yield if (isA(c * nc + d)) Truth.yes else Truth.no
    val featureNumbers: ISZ[Num] = for (f <- -1 until nf) yield Num(f)
    val storedRows: ISZ[ISZ[Num]] = for (c <- 0 until nc) yield
      for (f <- 0 until nf) yield featureNumbers(conversions.S32.toZ(stored(c * nf + f)) + 1)
    return ClassTable(classes = classes, features = features, enums = enums, redefinitions = redefinitions,
      ancestors = anc.toIS, isARows = isARows, classFeatures = classFeatures, classIndex = classIndex,
      featureIndex = featureIndex, storedRows = storedRows)
  }
}

/** A metamodel's classes, stored features, enumerations and redefinitions of stored features, with what is
  * derived from them: each class's ancestors (itself first), whether one class is a subclass of another, each
  * class's features (redefined ones included), indices of the classes by name and of each class's features by
  * name (a redefined feature's name gives the feature that redefines it), and where each feature of each class
  * is stored (storedRows(c)(f), -1 if f is not a feature of c or is redefined by a derived one). isARows(c)(d) says
  * whether c is d or a subclass of d. The rows hold shared objects (Truth, Num), so that reading them allocates
  * nothing. */
@datatype class ClassTable(val classes: ISZ[ClassInfo],
                           val features: ISZ[FeatureInfo],
                           val enums: ISZ[EnumInfo],
                           val redefinitions: ISZ[Redefinition],
                           val ancestors: ISZ[ISZ[Z]],
                           val isARows: ISZ[ISZ[Truth]],
                           val classFeatures: ISZ[ISZ[Z]],
                           val classIndex: HashMap[String, Z],
                           val featureIndex: HashMap[(Z, String), Z],
                           val storedRows: ISZ[ISZ[Num]]) {

  /** Whether class c is d or a subclass of d. */
  @strictpure def isSubclass(c: Z, d: Z): B = isARows(c)(d).value

  @pure def classId(name: String): Option[Z] = {
    return classIndex.get(name)
  }

  /** The feature of class c (its own or inherited) that stores the values of class c's feature f: f, or the
    * stored feature that redefines it in c; -1 if f is not a feature of c or a derived feature redefines it
    * in c (nothing is stored). */
  @strictpure def storedFeature(c: Z, f: Z): Z = storedRows(c)(f).value

  /** The feature of class c (its own or inherited) with a name, or the stored feature that redefines it in c;
    * None if there is none, or a derived feature redefines it in c. */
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
