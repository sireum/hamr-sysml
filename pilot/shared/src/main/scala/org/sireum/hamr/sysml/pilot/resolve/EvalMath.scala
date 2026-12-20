// #Sireum
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._

/** The Java arithmetic the pilot's evaluator uses that Slang does not have (Math.pow, Math.PI, int to double,
  * Double.equals, String.compareTo). */
@ext object EvalMath {
  def pow(x: F64, y: F64): F64 = $

  def pi: F64 = $

  def toF64(n: Z): F64 = $

  /** Double.equals: bitwise (NaN equals NaN; 0.0 does not equal -0.0). */
  def f64Equals(x: F64, y: F64): B = $

  /** String.compareTo: lexicographic on UTF-16 code units. */
  def compare(x: String, y: String): Z = $
}
