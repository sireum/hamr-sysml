// #Sireum
/*****************************************************************************
 * SysML 2 Pilot Implementation
 * Copyright (c) 2021-2026 Model Driven Solutions, Inc.
 * Copyright (c) 2026 Obeo
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the Eclipse Public License as published by
 * the Eclipse Foundation, version 2 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * Eclipse Public License for more details.
 *
 * You should have received a copy of the Eclipse Public License
 * along with this program.  If not, see <https://www.eclipse.org/legal/epl-2.0/>.
 *
 * @license EPL-2.0 <http://spdx.org/licenses/EPL-2.0>
 *
 * Translated to Slang and changed from the SysML v2 Pilot Implementation, release 2026-10, by HAMR's
 * KerML/SysML front end: NamespaceUtil.getRelativeNamespaceFor and getResultNamespaceFor, ExpressionUtil
 * (getArgumentOf, addArguments, getReferentFor), FeatureUtil (getValuationFor, getValueExpressionFor,
 * isInputParameter), TypeUtil.getInputOf, the derived AssignmentActionUsage.targetArgument and the operations
 * Type.directionOf and Feature.redefines (org.omg.sysml.logic), each (c) Model Driven Solutions, Inc. (and 2026
 * Obeo). Changed: elements are numbers, directions enum literal numbers (-1: none).
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.Value
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, FeatureDirectionKind}

object Expressions {

  /** NamespaceUtil.getRelativeNamespaceFor: the namespace a name after an assignment's target or a feature chain
    * expression's dot is resolved in (the result of the target, or of the first argument); -1: none. */
  def relativeNamespaceFor(r: Resolver, ns: Z): Z = {
    if (ns < 0) {
      return -1
    }
    if (Derived.isA(r, ns, Cls.AssignmentActionUsage)) {
      val target = targetArgument(r, ns)
      if (target >= 0) {
        return resultNamespaceFor(r, target)
      }
    } else if (Derived.isA(r, ns, Cls.FeatureChainExpression)) {
      val args = argumentOf(r, ns)
      if (args.nonEmpty) {
        return resultNamespaceFor(r, args(0))
      }
    }
    return -1
  }

  /** NamespaceUtil.getResultNamespaceFor: the expression's result parameter, after the expression is transformed. */
  def resultNamespaceFor(r: Resolver, expression: Z): Z = {
    Transform.transform(r, expression)
    return Inheritance.resultParameterOf(r, expression)
  }

  /** AssignmentActionUsage.targetArgument: the value expression of its first owned parameter. */
  def targetArgument(r: Resolver, aau: Z): Z = {
    val parameters = Inheritance.ownedParametersOf(r, aau)
    return if (parameters.isEmpty) -1 else valueExpressionFor(r, parameters(0))
  }

  /** InstantiationExpression.argument (ExpressionUtil.getArgumentOf, after the expression's caches are cleared): an
    * invocation's owned features that redefine its instantiated type's inputs, in the inputs' order, or a
    * constructor's result's owned features that redefine its instantiated type's features; their value
    * expressions. */
  def argumentOf(r: Resolver, expression: Z): ISZ[Z] = {
    Transform.clearCaches(r, expression)
    val instantiated = Implied.instantiatedType(r, expression)
    if (instantiated < 0) {
      return ISZ()
    }
    if (Derived.isA(r, expression, Cls.InvocationExpression)) {
      return arguments(r, inputOf(r, instantiated), Inheritance.ownedFeatures(r, expression))
    } else if (Derived.isA(r, expression, Cls.ConstructorExpression)) {
      val result = ownedResultParameterOf(r, expression)
      if (result >= 0) {
        return arguments(r, Inheritance.featureOf(r, instantiated), Inheritance.ownedFeatures(r, result))
      }
    }
    return ISZ()
  }

  /** ExpressionUtil.addArguments */
  def arguments(r: Resolver, typeFeatures: ISZ[Z], argumentFeatures: ISZ[Z]): ISZ[Z] = {
    var out = ISZ[Z]()
    for (f <- typeFeatures; rf <- argumentFeatures if redefines(r, rf, f)) {
      val v = valueExpressionFor(r, rf)
      if (v >= 0) {
        out = out :+ v
      }
    }
    return out
  }

  /** TypeUtil.getOwnedResultParameterOf: the first owned parameter that is a result parameter. */
  def ownedResultParameterOf(r: Resolver, t: Z): Z = {
    for (p <- Inheritance.ownedParametersOf(r, t) if Inheritance.isResultParameter(r, p)) {
      return p
    }
    return -1
  }

  /** Feature.redefines: among the features it redefines, computed ones included. */
  def redefines(r: Resolver, f: Z, redefined: Z): B = {
    return ops.ISZOps(Redefinitions.redefinedFeaturesWithComputed(r, f)).contains(redefined)
  }

  /** FeatureUtil.getValuationFor: the first owned feature value. */
  @pure def valuationFor(r: Resolver, f: Z): Z = {
    for (m <- Derived.ownedMemberships(r, f) if Derived.isA(r, m, Cls.FeatureValue)) {
      return m
    }
    return -1
  }

  /** FeatureUtil.getValueExpressionFor: the value of the feature's valuation (for a feature value the evaluator
    * bound to an expression already in the model, that expression: Resolver.boundValues). */
  @pure def valueExpressionFor(r: Resolver, f: Z): Z = {
    val fv = valuationFor(r, f)
    if (fv < 0) {
      return -1
    }
    val owned = Derived.ownedMemberElement(r, fv)
    return if (owned >= 0) owned else r.boundValues.get(fv).getOrElse(-1)
  }

  /** TypeUtil.getInputOf: the type's features that are input parameters of it. */
  def inputOf(r: Resolver, t: Z): ISZ[Z] = {
    return for (f <- Inheritance.featureOf(r, t) if isInputParameter(r, f, t)) yield f
  }

  /** FeatureUtil.isInputParameter: its direction in the type is in or inout. */
  def isInputParameter(r: Resolver, f: Z, t: Z): B = {
    val d = directionOf(r, t, f)
    return d == FeatureDirectionKind.IN || d == FeatureDirectionKind.INOUT
  }

  /** The feature's own direction (-1: none). */
  @pure def direction(r: Resolver, f: Z): Z = {
    r.md.value(f, Feat.Feature_direction) match {
      case Some(v: Value.Enum) => return v.literal
      case _ => return -1
    }
  }

  /** Type.directionOf: the feature's direction if the type owns it; through a conjugated type's original type
    * (in and out swapped), else the first general type that gives one. */
  def directionOf(r: Resolver, t: Z, f: Z): Z = {
    return directionVisiting(r = r, t = t, f = f, visited = Scopes.newSet)
  }

  def directionVisiting(r: Resolver, t: Z, f: Z, visited: ZSet): Z = {
    visited.add(t)
    val conjugator = Derived.ownedConjugator(r, t)
    if (Derived.owningType(r, f) == t) {
      return direction(r, f)
    } else if (conjugator >= 0) {
      val original = r.refValue(conjugator, Feat.Conjugation_originalType)
      if (original < 0 || visited.contains(original)) {
        return -1
      }
      val d = directionVisiting(r = r, t = original, f = f, visited = visited)
      return if (d == FeatureDirectionKind.IN) FeatureDirectionKind.OUT
        else if (d == FeatureDirectionKind.OUT) FeatureDirectionKind.IN
        else d
    } else {
      for (general <- Inheritance.generalTypesOf(r = r, t = t, excludeImplied = F, skip = -1)
           if general >= 0 && !visited.contains(general)) {
        val d = directionVisiting(r = r, t = general, f = f, visited = visited)
        if (d >= 0) {
          return d
        }
      }
      return -1
    }
  }

  /** FeatureChainExpression.sourceTargetFeature: the first owned feature of an owned input feature. */
  def sourceTargetFeature(r: Resolver, e: Z): Z = {
    for (f <- Inheritance.ownedFeatures(r, e) if direction(r, f) == FeatureDirectionKind.IN;
         x <- Inheritance.ownedFeatures(r, f)) {
      return x
    }
    return -1
  }

  /** The first owned feature whose direction is in. */
  def firstInputFeature(r: Resolver, e: Z): Z = {
    for (f <- Inheritance.ownedFeatures(r, e) if direction(r, f) == FeatureDirectionKind.IN) {
      return f
    }
    return -1
  }

  /** FeatureChainExpression.targetFeature (ExpressionUtil.getTargetFeatureFor): the member of the second owned
    * membership, if a feature. */
  def targetFeatureOf(r: Resolver, e: Z): Z = {
    val ms = Derived.ownedMemberships(r, e)
    if (ms.size < 2) {
      return -1
    }
    val t = Derived.memberElement(r, ms(1))
    return if (Derived.isA(r, t, Cls.Feature)) t else -1
  }

  /** InvocationExpressionAdapter.isFunctionType: a function, or a feature with a function among its types. */
  def isFunctionType(r: Resolver, t: Z): B = {
    return Derived.isA(r, t, Cls.Function) ||
      (Derived.isA(r, t, Cls.Feature) && ops.ISZOps(Inheritance.typesOf(r, t)).exists((x: Z) => Derived.isA(r, x, Cls.Function)))
  }

  /** ExpressionUtil.getReferentFor: the member element of the first owned membership that is not a parameter
    * membership and has one. */
  def referentFor(r: Resolver, expression: Z): Z = {
    for (m <- Derived.ownedMemberships(r, expression) if !Derived.isA(r, m, Cls.ParameterMembership)) {
      val e = Derived.memberElement(r, m)
      if (e >= 0) {
        return e
      }
    }
    return -1
  }
}
