// #Sireum
package org.sireum.hamr.sysml.kerml.model

import org.sireum._
import org.sireum.S32._

/** A value written in the source, for an attribute of the metamodel. */
@datatype trait Value

object Value {

  @datatype class Str(val value: String) extends Value

  @datatype class Bool(val value: B) extends Value

  /** An integer; the pilot's integers are Java ints, and the value converters check the range. */
  @datatype class Int(val value: Z) extends Value

  @datatype class Real(val value: F64) extends Value

  /** An enumeration literal, by its index among the enumeration's literals. */
  @datatype class Enum(val literal: Z) extends Value

}

/** A reference in the source: a name that phase 2 resolves, or a target that phase 1 knows (an element of
  * the same file, such as the feature a post-processor makes a feature typing's typedFeature). A
  * reference that is absent is not stored. */
@datatype trait Ref

object Ref {

  /** spelling is as written; segments are the qualified name's parts, with quotes removed. */
  @datatype class Name(val spelling: String, val segments: ISZ[String]) extends Ref

  @datatype class Known(val target: Z) extends Ref

}

/** The elements of one file, stored as arrays per field (doc/SysmlResolver-design.md, phase 1 plan).
  *
  * Element i (0 to size - 1, the root first) has a class (an index in the metamodel's class table), a
  * container and the containing feature (a feature index; -1 for the root), its index among the
  * container's children for that feature, and a position (UTF-16 offset and length, -1 if none). Its
  * children, grouped by containing feature in increasing feature index and each group in order, are
  * children(childStart(i) until childStart(i + 1)); elements are numbered in containment pre-order, so
  * that a container comes before what it contains. Its values are values(valueStart(i) until
  * valueStart(i + 1)), with their features and positions in the parallel arrays, in the order they were
  * set; its references likewise. Features are indices in the metamodel's feature table: this file knows
  * nothing of the metamodel, so that it holds no code from the pilot. */
@datatype class ElementFile(val uri: String,
                            val cls: ISZ[S32],
                            val container: ISZ[S32],
                            val containment: ISZ[S32],
                            val containmentIndex: ISZ[S32],
                            val offset: ISZ[S32],
                            val length: ISZ[S32],
                            val childStart: ISZ[S32],
                            val children: ISZ[S32],
                            val valueStart: ISZ[S32],
                            val valueFeature: ISZ[S32],
                            val values: ISZ[Value],
                            val valueOffset: ISZ[S32],
                            val valueLength: ISZ[S32],
                            val refStart: ISZ[S32],
                            val refFeature: ISZ[S32],
                            val refs: ISZ[Ref],
                            val refOffset: ISZ[S32],
                            val refLength: ISZ[S32]) {

  @strictpure def size: Z = cls.size

  @strictpure def classOf(e: Z): Z = conversions.S32.toZ(cls(e))

  @strictpure def containerOf(e: Z): Z = conversions.S32.toZ(container(e))

  /** The children of e for a containment feature, in order. */
  @pure def childrenOf(e: Z, feature: Z): ISZ[Z] = {
    val (lo, hi) = childRange(e, feature)
    return for (k <- lo until hi) yield conversions.S32.toZ(children(k))
  }

  /** The indices in children of e's children for a containment feature: lo until hi (they are grouped by feature in
    * increasing feature index). */
  @pure def childRange(e: Z, feature: Z): (Z, Z) = {
    val f = conversions.Z.toS32(feature)
    val end = conversions.S32.toZ(childStart(e + 1))
    var lo = conversions.S32.toZ(childStart(e))
    while (lo < end && containment(conversions.S32.toZ(children(lo))) < f) {
      lo = lo + 1
    }
    var hi = lo
    while (hi < end && containment(conversions.S32.toZ(children(hi))) == f) {
      hi = hi + 1
    }
    return (lo, hi)
  }

  /** The first child of e for a containment feature, or -1. */
  @pure def firstChildOf(e: Z, feature: Z): Z = {
    val f = conversions.Z.toS32(feature)
    var k = conversions.S32.toZ(childStart(e))
    val end = conversions.S32.toZ(childStart(e + 1))
    while (k < end) {
      val c = children(k)
      if (containment(conversions.S32.toZ(c)) == f) {
        return conversions.S32.toZ(c)
      }
      k = k + 1
    }
    return -1
  }

  /** The index in values of e's first value for a feature, or -1. */
  @pure def valueIndex(e: Z, feature: Z): Z = {
    val f = conversions.Z.toS32(feature)
    var k = conversions.S32.toZ(valueStart(e))
    val end = conversions.S32.toZ(valueStart(e + 1))
    while (k < end) {
      if (valueFeature(k) == f) {
        return k
      }
      k = k + 1
    }
    return -1
  }

  /** e's first value for a feature, if it was written. */
  @pure def value(e: Z, feature: Z): Option[Value] = {
    val k = valueIndex(e, feature)
    return if (k < 0) None() else Some(values(k))
  }

  /** e's values for a feature, in order. */
  @pure def valuesOf(e: Z, feature: Z): ISZ[Value] = {
    val f = conversions.Z.toS32(feature)
    var r = ISZ[Value]()
    for (k <- conversions.S32.toZ(valueStart(e)) until conversions.S32.toZ(valueStart(e + 1))) {
      if (valueFeature(k) == f) {
        r = r :+ values(k)
      }
    }
    return r
  }

  @pure def str(e: Z, feature: Z): Option[String] = {
    val k = valueIndex(e, feature)
    if (k < 0) {
      return None()
    }
    values(k) match {
      case v: Value.Str => return Some(v.value)
      case v => halt(s"feature $feature of element $e is not a string: $v")
    }
  }

  @pure def strs(e: Z, feature: Z): ISZ[String] = {
    return for (v <- valuesOf(e, feature)) yield v.asInstanceOf[Value.Str].value
  }

  @pure def bool(e: Z, feature: Z): Option[B] = {
    val k = valueIndex(e, feature)
    if (k < 0) {
      return None()
    }
    values(k) match {
      case v: Value.Bool => return Some(v.value)
      case v => halt(s"feature $feature of element $e is not a boolean: $v")
    }
  }

  @pure def int(e: Z, feature: Z): Option[Z] = {
    val k = valueIndex(e, feature)
    if (k < 0) {
      return None()
    }
    values(k) match {
      case v: Value.Int => return Some(v.value)
      case v => halt(s"feature $feature of element $e is not an integer: $v")
    }
  }

  @pure def real(e: Z, feature: Z): Option[F64] = {
    val k = valueIndex(e, feature)
    if (k < 0) {
      return None()
    }
    values(k) match {
      case v: Value.Real => return Some(v.value)
      case v => halt(s"feature $feature of element $e is not a real: $v")
    }
  }

  /** An enumeration value, as the index of its literal. */
  @pure def enumLiteral(e: Z, feature: Z): Option[Z] = {
    val k = valueIndex(e, feature)
    if (k < 0) {
      return None()
    }
    values(k) match {
      case v: Value.Enum => return Some(v.literal)
      case v => halt(s"feature $feature of element $e is not an enumeration value: $v")
    }
  }

  /** The position of e's first value for a feature, as (offset, length), if it was written. */
  @pure def valuePos(e: Z, feature: Z): Option[(Z, Z)] = {
    val k = valueIndex(e, feature)
    return if (k < 0) None() else Some((conversions.S32.toZ(valueOffset(k)), conversions.S32.toZ(valueLength(k))))
  }

  /** The index in refs of e's first reference for a feature, or -1. */
  @pure def refIndex(e: Z, feature: Z): Z = {
    val f = conversions.Z.toS32(feature)
    var k = conversions.S32.toZ(refStart(e))
    val end = conversions.S32.toZ(refStart(e + 1))
    while (k < end) {
      if (refFeature(k) == f) {
        return k
      }
      k = k + 1
    }
    return -1
  }

  /** e's first reference for a feature, if there is one. */
  @pure def ref(e: Z, feature: Z): Option[Ref] = {
    val k = refIndex(e, feature)
    return if (k < 0) None() else Some(refs(k))
  }

  /** e's references for a feature, in order. */
  @pure def refsOf(e: Z, feature: Z): ISZ[Ref] = {
    val f = conversions.Z.toS32(feature)
    var r = ISZ[Ref]()
    for (k <- conversions.S32.toZ(refStart(e)) until conversions.S32.toZ(refStart(e + 1))) {
      if (refFeature(k) == f) {
        r = r :+ refs(k)
      }
    }
    return r
  }
}
