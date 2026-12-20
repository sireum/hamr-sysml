package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._

object EvalMath_Ext {
  def pow(x: F64, y: F64): F64 = F64(scala.math.pow(x.value, y.value))

  def pi: F64 = F64(scala.math.Pi)

  def toF64(n: Z): F64 = F64(n.toBigInt.toDouble)

  def f64Equals(x: F64, y: F64): B = java.lang.Double.valueOf(x.value).equals(java.lang.Double.valueOf(y.value))

  def compare(x: String, y: String): Z = Z(x.value.compareTo(y.value))
}
