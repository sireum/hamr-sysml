// #Sireum
package org.sireum.hamr.sysml.parser

import org.sireum._

object UIF {
  val RangeExpression: String = "RangeExpression"

  val SysmlUnitExpression: String ="SysmlUnitExpression"

  /** A constructor expression, `new T(a1, ..., an)`: SysmlConstructorExpression(T, a1, ..., an). */
  val SysmlConstructorExpression: String = "SysmlConstructorExpression"

  @pure def isUif(s: String): B = {
    s match {
      case RangeExpression => return T
      case SysmlUnitExpression => return T
      case SysmlConstructorExpression => return T
      case _ => return F
    }
  }
}

