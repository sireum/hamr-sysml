// #Sireum
// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
//
// Translated to Slang and changed from the SysML v2 Pilot Implementation, release 2026-10 (under the
// Eclipse Public License 2.0; these EMF-generated files carry no notices of their own): the constructors of
// CollectExpressionImpl, EnumerationDefinitionImpl, FeatureChainExpressionImpl, FramedConcernMembershipImpl,
// IndexExpressionImpl, MembershipExposeImpl, NamespaceExposeImpl, RequirementVerificationMembershipImpl and
// SelectExpressionImpl (org.omg.sysml.model/src/main/java/org/omg/sysml/lang/sysml/impl), which are all the
// constructors there that set a value. Changed: a table instead of constructors. Each sets a feature's value
// and makes it the feature's default for the class, so EMF does not report it as set.
package org.sireum.hamr.sysml.pilot.build

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.{ClassTable, FeatureKind, Value}
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, Metamodel, RequirementConstraintKind}

/** The values the pilot's implementation classes give features when they are created (the initialization
  * table of the design's phase 1 plan). They are not written into element files, which keep what the source
  * wrote; they are the features' defaults for those classes and their subclasses. */
object Initialization {

  /** (class, feature, value) */
  val values: ISZ[(Z, Z, Value)] = ISZ(
    (Cls.CollectExpression, Feat.OperatorExpression_operator, Value.Str("collect")),
    (Cls.EnumerationDefinition, Feat.Definition_isVariation, Value.Bool(T)),
    (Cls.FeatureChainExpression, Feat.OperatorExpression_operator, Value.Str(".")),
    (Cls.FramedConcernMembership, Feat.RequirementConstraintMembership_kind, Value.Enum(RequirementConstraintKind.REQUIREMENT)),
    (Cls.IndexExpression, Feat.OperatorExpression_operator, Value.Str("#")),
    (Cls.MembershipExpose, Feat.Import_isImportAll, Value.Bool(T)),
    (Cls.NamespaceExpose, Feat.Import_isImportAll, Value.Bool(T)),
    (Cls.RequirementVerificationMembership, Feat.RequirementConstraintMembership_kind, Value.Enum(RequirementConstraintKind.REQUIREMENT)),
    (Cls.SelectExpression, Feat.OperatorExpression_operator, Value.Str("select")))

  /** The value of feature f of an element of class c that the source does not write: the implementation's
    * (for c or a superclass), or the metamodel's default, if any (defaults, by class and feature). */
  @pure def default(c: Z, f: Z): Option[Value] = {
    return defaults(c * Metamodel.table.features.size + f)
  }

  /** For class c and feature f, at c * (the number of features) + f: the implementation's value (the first in
    * values for c or a superclass), else the metamodel's default, if any. */
  val defaults: ISZ[Option[Value]] = {
    val t: ClassTable = Metamodel.table
    val nf = t.features.size
    val featureDefaults: ISZ[Option[Value]] = for (f <- 0 until nf) yield featureDefault(f)
    val table = MSZ.create[Option[Value]](t.classes.size * nf, None())
    for (c <- t.classes.indices; f <- 0 until nf) {
      table(c * nf + f) = featureDefaults(f)
    }
    // the first value for a class or a superclass wins: set them last to first
    for (v <- ops.ISZOps(values).reverse; c <- t.classes.indices if t.isSubclass(c, v._1)) {
      table(c * nf + v._2) = Some(v._3)
    }
    table.toIS
  }

  /** The metamodel's default for feature f, if any. */
  @pure def featureDefault(f: Z): Option[Value] = {
    val t: ClassTable = Metamodel.table
    t.features(f).default match {
      case Some(d) =>
        t.features(f).kind match {
          case FeatureKind.Bool => return Some(Value.Bool(d == "true"))
          case FeatureKind.Int => return Some(Value.Int(Z(d).get))
          case FeatureKind.Real => return Some(Value.Real(F64(d).get))
          case FeatureKind.Enum => return Some(Value.Enum(ops.ISZOps(t.enums(t.features(f).typ).literals).indexOf(d)))
          case _ => return Some(Value.Str(d))
        }
      case _ => return None()
    }
  }
}
