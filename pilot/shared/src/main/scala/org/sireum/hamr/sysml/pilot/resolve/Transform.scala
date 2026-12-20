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
 * KerML/SysML front end: ElementUtil.transformAll and transform (org.omg.sysml.logic/.../util), the adapters'
 * transform, doTransform and clearCaches (ElementAdapter, NamespaceAdapter, TypeAdapter, FeatureAdapter,
 * UsageAdapter), TypeAdapter.removeUnnecessaryImplicitGeneralTypes and specializesExcludingTarget, and
 * TypeUtil.specializes, FlowEndAdapter (addFlowEndSubsetting, addFlowFeatureRedefinition, addFlowFeatureDirection),
 * FeatureAdapter.getRedefinedFeatures and ConnectorUtil.transformConnectorEndsOf, each (c) Model Driven Solutions,
 * Inc. (and 2026 Obeo). Changed: an adapter's state is the resolver's.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.Value
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat}

object Transform {

  /** ElementUtil.transformAll(root, false): the element, then those owned through its owned relationships (the
    * relationships themselves are not transformed here). */
  def transformAll(r: Resolver, root: Z): Unit = {
    transform(r, root)
    for (rel <- Derived.ownedRelationships(r, root); e <- Derived.ownedRelatedElements(r, rel)) {
      transformAll(r, e)
    }
  }

  /** ElementAdapter.transform: doTransform, once. */
  def transform(r: Resolver, g: Z): Unit = {
    if (!r.transformed.contains(g)) {
      r.transformed = r.transformed + g
      doTransform(r, g)
    }
  }

  /** doTransform, by the adapter. First, FlowEndAdapter's flow end subsetting, flow feature redefinition and
    * direction; FlowAdapter's and FlowUsageAdapter's connector ends (then FlowUsageAdapter's message made abstract).
    * FeatureAdapter: its featuring type, value
    * connector (UsageAdapter's override: a subject parameter's), computed redefinitions forced, then TypeAdapter's
    * (NamespaceAdapter's additional members, ElementAdapter's caches cleared; then the implicit general types
    * computed and the unnecessary ones removed), then the owned cross feature's type featuring. Then, after the
    * feature's: ExpressionAdapter's implicit featuring types and result connector; FeatureReferenceExpressionAdapter's
    * reference connector and result subsetting, or InvocationExpressionAdapter's self result connector and result
    * typing, then TriggerInvocationExpressionAdapter's receiver binding or FeatureChainExpressionAdapter's target
    * redefinition; MultiplicityAdapter's implicit featuring types; UsageAdapter's (a variant's implicit featuring
    * types; an end that may vary in time is made constant), then CalculationUsageAdapter's and
    * ConstraintUsageAdapter's result connector, ConnectionUsageAdapter's context featuring type and end subsetting,
    * ForLoopActionUsageAdapter's loop variable; ConnectorAdapter's context featuring type and end subsetting. After
    * the type's: FunctionAdapter's, CalculationDefinitionAdapter's and ConstraintDefinitionAdapter's result
    * connector. */
  def doTransform(r: Resolver, g: Z): Unit = {
    if (Adapters.adapterIs(r, g, Cls.FlowEnd)) {
      addFlowEndSubsetting(r, g)
      addFlowFeatureRedefinition(r, g)
      addFlowFeatureDirection(r, g)
    }
    if (Adapters.adapterIs(r, g, Cls.Flow) || Adapters.adapterIs(r, g, Cls.FlowUsage)) {
      transformConnectorEndsOf(r, g)
      if (Adapters.adapterIs(r, g, Cls.FlowUsage)) {
        makeMessageAbstract(r, g)
      }
    }
    val isFeature = Adapters.adapterIs(r, g, Cls.Feature)
    if (isFeature) {
      Featuring.computeFeaturingType(r, g)
      Connectors.computeValueConnector(r, g)
      // forceComputeRedefinitions
      val s = Implied.state(r, g)
      Implied.setState(r, g, s(computeRedefinitions = s.addAllowed))
    }
    if (Adapters.adapterIs(r, g, Cls.Namespace)) {
      Transformations.addAdditionalMembersTo(r, g)
    }
    clearCaches(r, g)
    if (Adapters.adapterIs(r, g, Cls.Type)) {
      Implied.computeImplicitGeneralTypes(r, g)
      removeUnnecessaryImplicitGeneralTypes(r, g)
    }
    if (isFeature) {
      Featuring.addOwnedCrossFeatureTypeFeaturing(r, g)
    }
    // after the feature's
    if (Adapters.adapterIs(r, g, Cls.Expression)) {
      Featuring.addImplicitFeaturingTypesIfNecessary(r, g)
      Connectors.createResultConnector(r, g, Inheritance.resultParameterOf(r, g))
      if (Adapters.adapterIs(r, g, Cls.FeatureReferenceExpression)) {
        Connectors.addReferenceConnector(r, g)
        addResultSubsetting(r, g)
      }
      if (Adapters.adapterIs(r, g, Cls.InvocationExpression)) {
        Connectors.createSelfResultConnector(r, g)
        addResultTyping(r, g)
        if (Adapters.adapterIs(r, g, Cls.TriggerInvocationExpression)) {
          Connectors.addReceiverBinding(r, g)
        }
        if (Adapters.adapterIs(r, g, Cls.FeatureChainExpression)) {
          addTargetRedefinition(r, g)
        }
      }
    }
    if (Adapters.adapterIs(r, g, Cls.Multiplicity)) {
      Featuring.addImplicitFeaturingTypesIfNecessary(r, g)
    }
    if (Adapters.adapterIs(r, g, Cls.Usage)) {
      if (Usages.isVariant(r, g)) {
        Featuring.addImplicitFeaturingTypesIfNecessary(r, g)
      }
      // an end that may vary in time is constant
      if (Derived.bool(r, g, Feat.Feature_isEnd) && Featuring.mayTimeVary(r, g)) {
        r.md.setValue(g, Feat.Feature_isConstant, Value.Bool(T))
      }
      if (Adapters.adapterIs(r, g, Cls.CalculationUsage) || Adapters.adapterIs(r, g, Cls.ConstraintUsage)) {
        Connectors.createResultConnector(r, g, Inheritance.resultParameterOf(r, g))
      }
      if (Adapters.adapterIs(r, g, Cls.ConnectionUsage)) {
        Connectors.addContextFeaturingType(r, g)
        Connectors.addEndSubsetting(r, g)
      }
      if (Adapters.adapterIs(r, g, Cls.ForLoopActionUsage)) {
        Connectors.transformLoopVariable(r, g)
      }
    }
    if (Adapters.adapterIs(r, g, Cls.Connector)) {
      Connectors.addContextFeaturingType(r, g)
      Connectors.addEndSubsetting(r, g)
    }
    // after the type's
    if (Adapters.adapterIs(r, g, Cls.Function) || Adapters.adapterIs(r, g, Cls.CalculationDefinition) ||
      Adapters.adapterIs(r, g, Cls.ConstraintDefinition)) {
      Connectors.createResultConnector(r, g, Inheritance.resultParameterOf(r, g))
    }
  }

  /** FlowUsageAdapter.makeMessageAbstract: a message (a flow usage with no owned end features) with fewer than two
    * related features is abstract. */
  def makeMessageAbstract(r: Resolver, g: Z): Unit = {
    if (Derived.isA(r, g, Cls.FlowUsage) &&
      !ops.ISZOps(Inheritance.ownedFeatures(r, g)).exists((f: Z) => Derived.bool(r, f, Feat.Feature_isEnd)) &&
      Connectors.relatedFeaturesOf(r, g).size < 2) {
      r.md.setValue(g, Feat.Type_isAbstract, Value.Bool(T))
    }
  }

  /** addResultTyping, by the adapter's override. FeatureChainExpressionAdapter's: the result subsets the chain of
    * the source parameter (the first owned input feature) and its source target feature. IndexExpressionAdapter's:
    * after the first argument is transformed, the result subsets its result, unless that specializes
    * Collections::Collection. SelectExpressionAdapter's: after the first argument is transformed, the result subsets
    * its result. InvocationExpressionAdapter's: the owned result parameter is typed by (or subsets) an instantiated
    * type that is not a function's. */
  def addResultTyping(r: Resolver, e: Z): Unit = {
    if (Adapters.adapterIs(r, e, Cls.IndexExpression) || Adapters.adapterIs(r, e, Cls.SelectExpression)) {
      val arguments = Expressions.argumentOf(r, e)
      if (arguments.nonEmpty) {
        val argument = arguments(0)
        transform(r, argument)
        val argumentResult = Inheritance.resultParameterOf(r, argument)
        val isCollection: B = Adapters.adapterIs(r, e, Cls.IndexExpression) && specializes(r = r, sub = argumentResult,
          sup = Implied.libraryType(r, ISZ("Collections::Collection")), visited = Scopes.newSet)
        val result = Inheritance.resultParameterOf(r, e)
        if (!isCollection && result >= 0 && argumentResult >= 0) {
          Implied.addImplicitGeneralType(r = r, g = result, kind = Cls.Subsetting, general = argumentResult)
        }
      }
      return
    }
    if (Adapters.adapterIs(r, e, Cls.FeatureChainExpression)) {
      val result = Inheritance.resultParameterOf(r, e)
      val sourceTarget = Expressions.sourceTargetFeature(r, e)
      if (result >= 0 && sourceTarget >= 0) {
        val sourceParameter = Expressions.firstInputFeature(r, e)
        if (sourceParameter >= 0) {
          val chain = Usages.chainFeatures(r, ISZ(sourceParameter, sourceTarget))
          Implied.addImplicitGeneralType(r = r, g = result, kind = Cls.Subsetting, general = chain)
        }
      }
      return
    }
    val instantiated = Implied.instantiatedType(r, e)
    if (instantiated >= 0 && !Expressions.isFunctionType(r, instantiated)) {
      val result = Expressions.ownedResultParameterOf(r, e)
      if (result >= 0) {
        val kind: Z = if (Derived.isA(r, instantiated, Cls.Feature)) Cls.Subsetting else Cls.FeatureTyping
        Implied.addImplicitGeneralType(r = r, g = result, kind = kind, general = instantiated)
      }
    }
  }

  /** FeatureChainExpressionAdapter.addTargetRedefinition: with a source parameter, its source target feature
    * redefines the library's chain target feature and the expression's target feature, and gets no more implied
    * general types. */
  def addTargetRedefinition(r: Resolver, e: Z): Unit = {
    val ps = Inheritance.ownedParametersOf(r, e)
    if (ps.isEmpty) {
      return
    }
    val sourceTarget = Expressions.sourceTargetFeature(r, e)
    if (sourceTarget < 0) {
      return
    }
    val libraryTarget: Z = Adapters.defaultSupertypeFor(r.md.classOf(e), "target") match {
      case Some(n) => Implied.libraryType(r, ISZ(n))
      case _ => -1
    }
    Implied.addImplicitGeneralType(r = r, g = sourceTarget, kind = Cls.Redefinition, general = libraryTarget)
    Implied.addImplicitGeneralType(r = r, g = sourceTarget, kind = Cls.Redefinition,
      general = Expressions.targetFeatureOf(r, e))
    Implied.setState(r, sourceTarget, Implied.state(r, sourceTarget)(addAllowed = F))
  }

  /** FeatureReferenceExpressionAdapter.addResultSubsetting: the result subsets the referent, if that is a feature. */
  def addResultSubsetting(r: Resolver, expression: Z): Unit = {
    val result = Inheritance.resultParameterOf(r, expression)
    val referent = Expressions.referentFor(r, expression)
    if (result >= 0 && referent >= 0 && Derived.isA(r, referent, Cls.Feature)) {
      Implied.addImplicitGeneralType(r = r, g = result, kind = Cls.Subsetting, general = referent)
    }
  }

  /** FeatureAdapter.getRedefinedFeatures: after the implicit general types are computed, the owned redefinitions'
    * redefined features, then the implied ones. */
  def redefinedFeaturesOf(r: Resolver, f: Z): ISZ[Z] = {
    Implied.computeImplicitGeneralTypes(r, f)
    var out = ISZ[Z]()
    for (s <- Derived.ownedSpecializations(r, f) if Derived.isA(r, s, Cls.Redefinition)) {
      val x = r.refValue(s, Feat.Redefinition_redefinedFeature)
      if (x >= 0) {
        out = out :+ x
      }
    }
    return out ++ Implied.implicitGeneralTypesOnly(r, f, Cls.Redefinition)
  }

  /** FlowEndAdapter.addFlowEndSubsetting: a flow end with no owned subsetting subsets the owner of what its first
    * owned feature first redefines, if a feature. */
  def addFlowEndSubsetting(r: Resolver, end: Z): Unit = {
    if (ops.ISZOps(Derived.ownedSpecializations(r, end)).exists((s: Z) => Derived.isA(r, s, Cls.Subsetting))) {
      return
    }
    val fs = Inheritance.ownedFeatures(r, end)
    if (fs.nonEmpty) {
      val redefined = redefinedFeaturesOf(r, fs(0))
      if (redefined.nonEmpty && redefined(0) >= 0) {
        val owner = Derived.owningType(r, redefined(0))
        if (Derived.isA(r, owner, Cls.Feature)) {
          Implied.addImplicitGeneralType(r = r, g = end, kind = Cls.Subsetting, general = owner)
        }
      }
    }
  }

  /** FlowEndAdapter.addFlowFeatureRedefinition: a flow end that is the first or second end of its owner (a feature)
    * has its first owned feature redefine the library's source output or target input, and get no more implied
    * general types. */
  def addFlowFeatureRedefinition(r: Resolver, end: Z): Unit = {
    val owner = Derived.owningRelatedElement(r, Derived.owningRelationship(r, end))
    if (!Derived.isA(r, owner, Cls.Feature)) {
      return
    }
    val fs = Inheritance.ownedFeatures(r, end)
    if (fs.isEmpty) {
      return
    }
    val ends = Inheritance.endFeatureOf(r, owner)
    val i: Z = if (ends.nonEmpty && ends(0) == end) 0 else if (ends.size > 1 && ends(1) == end) 1 else -1
    if (i >= 0) {
      val general: Z = Adapters.defaultSupertypeFor(r.md.classOf(end), if (i == 0) "sourceOutput" else "targetInput") match {
        case Some(n) => Implied.libraryType(r, ISZ(n))
        case _ => -1
      }
      Implied.addImplicitGeneralType(r = r, g = fs(0), kind = Cls.Redefinition, general = general)
      Implied.setState(r, fs(0), Implied.state(r, fs(0))(addAllowed = F))
    }
  }

  /** FlowEndAdapter.addFlowFeatureDirection: the first owned feature takes the direction, in the flow end, of what
    * its first owned redefinition redefines (none, if that has none there). */
  def addFlowFeatureDirection(r: Resolver, end: Z): Unit = {
    val fs = Inheritance.ownedFeatures(r, end)
    if (fs.isEmpty) {
      return
    }
    for (s <- Derived.ownedSpecializations(r, fs(0)) if Derived.isA(r, s, Cls.Redefinition)) {
      val redefined = r.refValue(s, Feat.Redefinition_redefinedFeature)
      if (redefined >= 0) {
        val d = Expressions.directionOf(r, end, redefined)
        if (d >= 0) {
          r.md.setValue(fs(0), Feat.Feature_direction, Value.Enum(d))
        } else {
          r.md.unsetValue(fs(0), Feat.Feature_direction)
        }
      }
      return
    }
  }

  /** ConnectorUtil.transformConnectorEndsOf: in a flow owned by a feature, the first owned feature of the second
    * end, with no owned redefinition, redefines that feature. */
  def transformConnectorEndsOf(r: Resolver, flow: Z): Unit = {
    val owner = Derived.owningNamespace(r, flow)
    if (!Derived.isA(r, owner, Cls.Feature)) {
      return
    }
    val ends = Inheritance.endFeatureOf(r, flow)
    if (ends.size >= 2) {
      val fs = Inheritance.ownedFeatures(r, ends(1))
      if (fs.nonEmpty &&
        !ops.ISZOps(Derived.ownedSpecializations(r, fs(0))).exists((s: Z) => Derived.isA(r, s, Cls.Redefinition))) {
        Implied.addImplicitGeneralType(r = r, g = fs(0), kind = Cls.Redefinition, general = owner)
      }
    }
  }

  /** clearCaches: TypeAdapter's inherited and non-private memberships, features redefined by the type and feature
    * memberships; FeatureAdapter's stored effective names, types and all redefined features; UsageAdapter's
    * mayTimeVary. */
  def clearCaches(r: Resolver, g: Z): Unit = {
    r.inheritedCache = r.inheritedCache -- ISZ(g)
    r.nonPrivateCache = r.nonPrivateCache -- ISZ(g)
    r.redefinedByTypeCache = r.redefinedByTypeCache -- ISZ(g)
    r.featureMembershipCache = r.featureMembershipCache -- ISZ(g)
    r.effectiveNames = r.effectiveNames -- ISZ(g)
    r.effectiveShortNames = r.effectiveShortNames -- ISZ(g)
    r.typesCache = r.typesCache -- ISZ(g)
    r.allRedefinedCache = r.allRedefinedCache -- ISZ(g)
    r.mayTimeVaryCache = r.mayTimeVaryCache -- ISZ(g)
  }

  /** TypeAdapter.removeUnnecessaryImplicitGeneralTypes: implied redefinitions of features the type redefines
    * explicitly, and other implied general types that a declared general type or another implied one specializes,
    * are removed; then no more can be added. */
  def removeUnnecessaryImplicitGeneralTypes(r: Resolver, t: Z): Unit = {
    var generals = ISZ[Z]()
    var redefined = ISZ[Z]()
    for (s <- Derived.ownedSpecializations(r, t)) {
      val general = r.refValue(s, Feat.Specialization_general)
      if (general != t) {
        generals = generals :+ general
        if (Derived.isA(r, s, Cls.Redefinition)) {
          redefined = redefined :+ general
        }
      }
    }
    val st = Implied.state(r, t)
    var implicitGenerals = ISZ[Z]()
    for (gs <- st.generals) {
      implicitGenerals = implicitGenerals ++ gs
    }
    var kinds = ISZ[Z]()
    var lists = ISZ[ISZ[Z]]()
    for (i <- st.kinds.indices) {
      val kind = st.kinds(i)
      val kept: ISZ[Z] =
        if (kind == Cls.Redefinition) for (gen <- st.generals(i) if !ops.ISZOps(redefined).contains(gen)) yield gen
        else for (gen <- st.generals(i) if !(ops.ISZOps(generals).exists((x: Z) =>
          specializesExcludingTarget(r = r, target = t, sub = x, sup = gen)) ||
          ops.ISZOps(implicitGenerals).exists((x: Z) =>
            x != gen && specializesExcludingTarget(r = r, target = t, sub = x, sup = gen)))) yield gen
      if (kept.nonEmpty) {
        kinds = kinds :+ kind
        lists = lists :+ kept
      }
    }
    Implied.setState(r, t, Implied.state(r, t)(kinds = kinds, generals = lists, addAllowed = F))
  }

  /** TypeAdapter.specializesExcludingTarget: the target counts as visited (a circle of specializations keeps its
    * implied ones). */
  def specializesExcludingTarget(r: Resolver, target: Z, sub: Z, sup: Z): B = {
    val visited = Scopes.newSet
    visited.add(target)
    return specializes(r = r, sub = sub, sup = sup, visited = visited)
  }

  /** TypeUtil.specializes(subtype, supertype, visited): a conjugated type through its original type (with a new
    * visited set, as the pilot's), else through its general types. */
  def specializes(r: Resolver, sub: Z, sup: Z, visited: ZSet): B = {
    if (sub == sup) {
      return T
    }
    if (sub < 0) {
      return F
    }
    visited.add(sub)
    val conjugator = Derived.ownedConjugator(r, sub)
    if (conjugator >= 0) {
      val original = r.refValue(conjugator, Feat.Conjugation_originalType)
      return !visited.contains(original) && specializes(r = r, sub = original, sup = sup, visited = Scopes.newSet)
    }
    for (x <- Inheritance.generalTypesOf(r = r, t = sub, excludeImplied = F, skip = -1) if !visited.contains(x)) {
      if (specializes(r = r, sub = x, sup = sup, visited = visited)) {
        return T
      }
    }
    return F
  }
}
