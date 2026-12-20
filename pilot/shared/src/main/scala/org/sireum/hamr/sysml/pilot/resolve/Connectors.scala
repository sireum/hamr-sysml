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
 * KerML/SysML front end: from org.omg.sysml.logic/.../util: ConnectorUtil (createBindingConnector,
 * transformBindingConnector, addConnectorEndTo, getRelatedFeaturesOf, getContextTypeFor), TypeUtil.isCompatible,
 * the Feature_isFeaturedWithin invocation delegate; from .../adapter: TypeAdapter's binding connectors
 * (implicitMemberBindingConnectors, implicitFeatureBindingConnectors, createImplicitBindingConnector,
 * addBindingConnector, addResultBinding, createResultConnector), FeatureAdapter's (addBindingConnector,
 * computeValueConnector), UsageAdapter's (computeValueConnector, getRelevantSubjectParameterFor,
 * hasRelevantSubjectParameter, with CaseUsageAdapter's, IncludeUseCaseUsageAdapter's and RequirementUsageAdapter's),
 * FeatureReferenceExpressionAdapter.addReferenceConnector, InvocationExpressionAdapter.createSelfResultConnector,
 * TriggerInvocationExpressionAdapter.addReceiverBinding, TransitionUsageAdapter.computeTransitionLinkConnectors,
 * ConnectorAdapter (addContextFeaturingType, addEndSubsetting), SuccessionAsUsageAdapter.addContextFeaturingType,
 * ForLoopActionUsageAdapter.transformLoopVariable;
 * each (c) Model Driven Solutions, Inc. (and 2026 Obeo). Changed: elements are numbers; an adapter's binding
 * connectors are the resolver's; created elements are added to the model, held outside its files (a type is not
 * their virtual container: nothing here looks one up).
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.{Ref, Value}
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, VisibilityKind}

object Connectors {

  // ---------------------------------------------------------------- a type's implicit binding connectors

  /** TypeAdapter.implicitMemberBindingConnectors and implicitFeatureBindingConnectors of type t. */
  @pure def bindingsOf(r: Resolver, t: Z): (ISZ[Z], ISZ[Z]) = {
    return r.bindings.get(t).getOrElse((ISZ[Z](), ISZ[Z]()))
  }

  /** TypeAdapter.addImplicitMemberBindingConnector */
  def addMemberBinding(r: Resolver, t: Z, c: Z): Unit = {
    val b = bindingsOf(r, t)
    r.bindings = r.bindings + t ~> ((b._1 :+ c, b._2))
  }

  /** TypeAdapter.addImplicitFeatureBindingConnector */
  def addFeatureBinding(r: Resolver, t: Z, c: Z): Unit = {
    val b = bindingsOf(r, t)
    r.bindings = r.bindings + t ~> ((b._1, b._2 :+ c))
  }

  // ---------------------------------------------------------------- creation (ConnectorUtil)

  /** ConnectorUtil.addConnectorEndTo: a new end feature, last among the connector's owned relationships (in a
    * feature membership), with a reference subsetting of the related feature (none for -1), which it owns if the
    * related feature is a created one held nowhere. An unresolved related feature (Resolver.Proxy) is referenced as
    * a name that has no reference number, so that it reads as unresolved (the pilot's proxy). */
  def addConnectorEndTo(r: Resolver, connector: Z, related: Z): Z = {
    val end = r.md.newElement(Cls.Feature, -1)
    if (related != -1) {
      val subsetting = r.md.newElement(Cls.ReferenceSubsetting, -1)
      if (related >= r.md.loaded && r.md.containerOf(related) < 0) {
        r.md.insertChild(parent = subsetting, feature = Feat.Relationship_ownedRelatedElement, position = 0,
          child = related)
      }
      val ref: Ref = if (related >= 0) Ref.Known(related) else Ref.Name("", ISZ())
      r.md.setRefs(subsetting, Feat.ReferenceSubsetting_referencedFeature, ISZ(ref))
      r.md.insertChild(parent = end, feature = Feat.Element_ownedRelationship, position = 0, child = subsetting)
    }
    r.md.setValue(end, Feat.Feature_isEnd, Value.Bool(T))
    val membership = r.md.newElement(Cls.FeatureMembership, -1)
    r.md.insertChild(parent = membership, feature = Feat.Relationship_ownedRelatedElement, position = 0, child = end)
    r.md.insertChild(parent = connector, feature = Feat.Element_ownedRelationship,
      position = r.md.childrenOf(connector, Feat.Element_ownedRelationship).size, child = membership)
    return end
  }

  /** ConnectorUtil.createBindingConnector: a new binding connector (held outside the model) with an end for the
    * source and one for the target. */
  def createBindingConnector(r: Resolver, source: Z, target: Z): Z = {
    val c = r.md.newElement(Cls.BindingConnector, -1)
    addConnectorEndTo(r, c, source)
    addConnectorEndTo(r, c, target)
    return c
  }

  /** ConnectorUtil.transformBindingConnector: the connector subsets the library's binary default for its class,
    * then its ends are transformed. */
  def transformBindingConnector(r: Resolver, c: Z): Unit = {
    Implied.addDefaultGeneralTypeNamed(r = r, g = c, kind = Cls.Subsetting,
      name = Adapters.defaultSupertypeFor(r.md.classOf(c), "binary"))
    for (end <- Inheritance.endFeatureOf(r, c)) {
      Transform.transform(r, end)
    }
  }

  /** TypeAdapter.createImplicitBindingConnector: created and transformed (type t would be its virtual container). */
  def createImplicitBindingConnector(r: Resolver, source: Z, target: Z): Z = {
    val c = createBindingConnector(r, source, target)
    transformBindingConnector(r, c)
    return c
  }

  /** TypeAdapter.addBindingConnector: a binding connector of type t, a feature one if its context type is t; else a
    * member one, featured by its context type (if any). */
  def addBindingConnector(r: Resolver, t: Z, source: Z, target: Z): Z = {
    val c = createImplicitBindingConnector(r, source, target)
    val contextType = contextTypeFor(r, c)
    if (contextType == t) {
      addFeatureBinding(r, t, c)
    } else {
      addMemberBinding(r, t, c)
      if (contextType != -1) {
        Featuring.addFeaturingTypes(r, c, ISZ(contextType))
      }
    }
    return c
  }

  /** FeatureAdapter.addBindingConnector(featuringTypes, source, target): a member binding connector of feature f,
    * featured by the given types. */
  def featureAddBindingConnector(r: Resolver, f: Z, featuringTypes: ISZ[Z], source: Z, target: Z): Z = {
    val c = createImplicitBindingConnector(r, source, target)
    addMemberBinding(r, f, c)
    Featuring.addFeaturingTypes(r, c, featuringTypes)
    return c
  }

  /** TypeAdapter.addResultBinding: after the source expression is transformed, its result bound to the target. */
  def addResultBinding(r: Resolver, t: Z, sourceExpression: Z, target: Z): Unit = {
    Transform.transform(r, sourceExpression)
    val sourceResult = Inheritance.resultParameterOf(r, sourceExpression)
    if (sourceResult >= 0 && target >= 0) {
      addBindingConnector(r = r, t = t, source = sourceResult, target = target)
    }
  }

  /** TypeAdapter.createResultConnector: the result expression (the feature of the first owned result expression
    * membership) bound to the result. */
  def createResultConnector(r: Resolver, t: Z, result: Z): Unit = {
    val resultExpression = ownedFeatureByMembership(r, t, Cls.ResultExpressionMembership)
    if (resultExpression >= 0) {
      addResultBinding(r = r, t = t, sourceExpression = resultExpression, target = result)
    }
  }

  /** TypeUtil.getOwnedFeatureByMembershipIn: the feature of the first owned feature membership of the kind. */
  def ownedFeatureByMembership(r: Resolver, t: Z, kind: Z): Z = {
    for (m <- Derived.ownedMemberships(r, t) if Derived.isA(r, m, Cls.FeatureMembership) && Derived.isA(r, m, kind)) {
      val f = Derived.ownedMemberFeature(r, m)
      if (f >= 0) {
        return f
      }
    }
    return -1
  }

  /** TypeUtil.getFeatureByMembershipIn: the feature of the first feature membership (owned or inherited) of the
    * kind. */
  def featureByMembership(r: Resolver, t: Z, kind: Z): Z = {
    if (t < 0) {
      return -1
    }
    for (m <- Inheritance.featureMembership(r, t) if Derived.isA(r, m, kind)) {
      return Derived.ownedMemberFeature(r, m)
    }
    return -1
  }

  // ---------------------------------------------------------------- context type

  /** Connector.relatedFeature (ConnectorUtil.getRelatedFeaturesOf): the referenced feature of each end that has one
    * (an unresolved one as Resolver.Proxy). */
  def relatedFeaturesOf(r: Resolver, c: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (end <- Inheritance.endFeatureOf(r, c)) {
      val rs = Naming.ownedReferenceSubsetting(r, end)
      val related: Z = if (rs >= 0) r.refValueOrProxy(rs, Feat.ReferenceSubsetting_referencedFeature)
      else Naming.referencedFeatureOf(r, end)
      if (related != -1) {
        out = out :+ related
      }
    }
    return out
  }

  /** ConnectorUtil.getContextTypeFor: a related feature that is a featuring type of another one; else the first of
    * the featuring types (all, innermost first) common to the related features, a common one replaced by the first
    * featuring type of a further related feature compatible with it, and dropped if it is compatible with none; -1 if
    * none. */
  def contextTypeFor(r: Resolver, c: Z): Z = {
    val related = relatedFeaturesOf(r, c)
    for (f1 <- related) {
      if (ops.ISZOps(related).exists((f2: Z) => f2 != f1 && f2 >= 0 &&
        ops.ISZOps(Featuring.featuringTypesOf(r, f2)).contains(f1))) {
        return f1
      }
    }
    var common = ISZ[Z]()
    var first = T
    for (rf <- related) {
      val featuringTypes: ISZ[Z] = if (rf >= 0) Featuring.allFeaturingTypesOf(r, rf) else ISZ()
      if (first) {
        common = featuringTypes
        first = F
      } else {
        var i: Z = 0
        while (i < common.size) {
          val typ = common(i)
          var subtype: Z = -1
          var found = F
          for (f <- featuringTypes if !found && isCompatible(r, f, typ)) {
            subtype = f
            found = T
          }
          if (found) {
            common = common(i ~> subtype)
          } else if (!ops.ISZOps(featuringTypes).exists((f: Z) => isCompatible(r, typ, f))) {
            common = ops.ISZOps(common).slice(0, i) ++ ops.ISZOps(common).slice(i + 1, common.size)
            i = i - 1
          }
          i = i + 1
        }
      }
    }
    return if (common.isEmpty) -1 else common(0)
  }

  /** TypeUtil.isCompatible: sub specializes sup; or both are features with no owned features, redefining a common
    * feature (all redefined features, each its own), and sup is featured within one of sub's featuring types. */
  def isCompatible(r: Resolver, sub: Z, sup: Z): B = {
    if (Transform.specializes(r = r, sub = sub, sup = sup, visited = Scopes.newSet)) {
      return T
    }
    if (sub >= 0 && sup >= 0 && Derived.isA(r, sub, Cls.Feature) && Derived.isA(r, sup, Cls.Feature) &&
      Inheritance.ownedFeatures(r, sub).isEmpty && Inheritance.ownedFeatures(r, sup).isEmpty) {
      val subRedefined = Redefinitions.allRedefinedFeaturesOf(r, sub)
      val supRedefined = Redefinitions.allRedefinedFeaturesOf(r, sup)
      if (ops.ISZOps(subRedefined.elements).exists((x: Z) => supRedefined.contains(x))) {
        return ops.ISZOps(Featuring.featuringTypesOf(r, sub)).exists((t: Z) => isFeaturedWithin(r, sup, t))
      }
    }
    return F
  }

  /** Feature.isFeaturedWithin (Feature_isFeaturedWithin_InvocationDelegate): with no featuring types, always; for no
    * type (-1), if all its featuring types are Base::Anything; else if the type is compatible with all its featuring
    * types, or the feature (or its first chaining feature) is variable and the type specializes its owning type. */
  def isFeaturedWithin(r: Resolver, f: Z, t: Z): B = {
    val featuringTypes = Featuring.featuringTypesOf(r, f)
    if (featuringTypes.isEmpty) {
      return T
    }
    if (t == -1) {
      val anything = Implied.libraryType(r, ISZ("Base::Anything"))
      return ops.ISZOps(featuringTypes).forall((x: Z) => x == anything)
    }
    if (ops.ISZOps(featuringTypes).forall((x: Z) => isCompatible(r, t, x))) {
      return T
    }
    if (Featuring.isVariable(r, f) &&
      Transform.specializes(r = r, sub = t, sup = Derived.owningType(r, f), visited = Scopes.newSet)) {
      return T
    }
    val firstChaining = Featuring.firstChainingFeatureOf(r, f)
    return firstChaining >= 0 && Featuring.isVariable(r, firstChaining) &&
      Transform.specializes(r = r, sub = t, sup = Derived.owningType(r, firstChaining), visited = Scopes.newSet)
  }

  // ---------------------------------------------------------------- the adapters' binding connectors

  /** computeValueConnector, by the adapter's override. UsageAdapter's: a subject parameter with no feature value is
    * bound to its relevant subject parameter (if any). FeatureAdapter's: a feature with a bound value result is
    * bound to it, featured by the chain of Base::things::that and Occurrence::startShot for an initial value (when
    * both are found), else by the feature's featuring types. */
  def computeValueConnector(r: Resolver, f: Z): Unit = {
    if (Adapters.adapterIs(r, f, Cls.Usage) && Expressions.valuationFor(r, f) < 0 && isSubjectParameter(r, f)) {
      val subjectParameter = relevantSubjectParameterFor(r, f)
      if (subjectParameter >= 0) {
        addBindingConnector(r = r, t = f, source = subjectParameter, target = f)
      }
      return
    }
    val result = Features.boundValueResult(r, f)
    if (result >= 0) {
      val valuation = Expressions.valuationFor(r, f)
      var featuringTypes = ISZ[Z]()
      if (Derived.bool(r, valuation, Feat.FeatureValue_isInitial)) {
        val that = Implied.libraryType(r, ISZ("Base::things::that"))
        val startShot = Implied.libraryType(r, ISZ("Occurrences::Occurrence::startShot"))
        featuringTypes = if (that >= 0 && startShot >= 0) ISZ(Usages.chainFeatures(r, ISZ(that, startShot)))
        else Featuring.featuringTypesOf(r, f)
      } else {
        featuringTypes = Featuring.featuringTypesOf(r, f)
      }
      featureAddBindingConnector(r = r, f = f, featuringTypes = featuringTypes, source = result, target = f)
    }
  }

  /** UsageUtil.isSubjectParameter: owned through a subject membership. */
  @pure def isSubjectParameter(r: Resolver, f: Z): B = {
    return Derived.isA(r, Derived.owningMembership(r, f), Cls.SubjectMembership)
  }

  /** UsageAdapter.getRelevantSubjectParameterFor: for a usage owned by a usage that is not abstract and has a
    * relevant subject parameter, the subject parameter of that usage's owning type; else -1. */
  def relevantSubjectParameterFor(r: Resolver, u: Z): Z = {
    val owningType = Derived.owningType(r, u)
    if (!Derived.isA(r, owningType, Cls.Usage) || Derived.bool(r, owningType, Feat.Type_isAbstract) ||
      !hasRelevantSubjectParameter(r, owningType)) {
      return -1
    }
    return featureByMembership(r, Derived.owningType(r, owningType), Cls.SubjectMembership)
  }

  /** hasRelevantSubjectParameter, by the adapter's override: CaseUsageAdapter's and IncludeUseCaseUsageAdapter's,
    * owned by a case definition or usage; RequirementUsageAdapter's, by a requirement definition or usage;
    * UsageAdapter's, never. */
  def hasRelevantSubjectParameter(r: Resolver, u: Z): B = {
    val a = Adapters.overriding(r, u, ISZ(Cls.CaseUsage, Cls.IncludeUseCaseUsage, Cls.RequirementUsage))
    val owningType = Derived.owningType(r, u)
    if (a == Cls.CaseUsage || a == Cls.IncludeUseCaseUsage) {
      return Derived.isA(r, owningType, Cls.CaseDefinition) || Derived.isA(r, owningType, Cls.CaseUsage)
    }
    if (a == Cls.RequirementUsage) {
      return Derived.isA(r, owningType, Cls.RequirementDefinition) || Derived.isA(r, owningType, Cls.RequirementUsage)
    }
    return F
  }

  /** FeatureReferenceExpression.referent: ExpressionUtil.getReferentFor (the member element of the first owned
    * membership that is not a parameter membership and has one; an unresolved one, the pilot's proxy, counts, as
    * Resolver.Proxy) if a feature (a proxy: the cross reference's feature); Base::Anything::self if there is none. */
  def referentOf(r: Resolver, e: Z): Z = {
    var referent: Z = -1
    for (m <- Derived.ownedMemberships(r, e) if referent == -1 && !Derived.isA(r, m, Cls.ParameterMembership)) {
      val x = Derived.memberElement(r, m)
      referent = if (x >= 0) x else if (Derived.isA(r, m, Cls.OwningMembership)) -1
      else r.refValueOrProxy(m, Feat.Membership_memberElement)
    }
    if (referent == -1) {
      return Implied.libraryType(r, ISZ("Base::Anything::self"))
    }
    return if (referent == Resolver.Proxy || Derived.isA(r, referent, Cls.Feature)) referent else -1
  }

  /** FeatureReferenceExpressionAdapter.addReferenceConnector: the referent (an unresolved one too) bound to the
    * result. */
  def addReferenceConnector(r: Resolver, e: Z): Unit = {
    val referent = referentOf(r, e)
    val result = Inheritance.resultParameterOf(r, e)
    if (referent != -1 && result >= 0) {
      addBindingConnector(r = r, t = e, source = referent, target = result)
    }
  }

  /** InvocationExpressionAdapter.createSelfResultConnector: an invocation of a type that is not a function's binds
    * itself to its owned result parameter. */
  def createSelfResultConnector(r: Resolver, e: Z): Unit = {
    val instantiated = Implied.instantiatedType(r, e)
    if (instantiated >= 0 && !Expressions.isFunctionType(r, instantiated)) {
      val result = Expressions.ownedResultParameterOf(r, e)
      if (result >= 0) {
        addBindingConnector(r = r, t = e, source = e, target = result)
      }
    }
  }

  /** TriggerInvocationExpressionAdapter.addReceiverBinding: with a second owned parameter (the receiver), each
    * accept action among the featuring types binds its second owned parameter to it, featured by the action. */
  def addReceiverBinding(r: Resolver, e: Z): Unit = {
    val parameters = Inheritance.ownedParametersOf(r, e)
    if (parameters.size < 2) {
      return
    }
    val receiverParameter = parameters(1)
    for (action <- Featuring.featuringTypesOf(r, e) if action >= 0 && Derived.isA(r, action, Cls.AcceptActionUsage)) {
      val actionParameters = Inheritance.ownedParametersOf(r, action)
      val actionParameter: Z = if (actionParameters.size < 2) -1 else actionParameters(1)
      featureAddBindingConnector(r = r, f = e, featuringTypes = ISZ(action), source = actionParameter,
        target = receiverParameter)
    }
  }

  /** TransitionUsageAdapter.computeTransitionLinkConnectors (re-entered, it returns the transition link feature):
    * with no transition link feature, a succession gets one (a new reference usage, the last owned feature) bound to
    * it, and the source is bound to the first owned parameter (each time, without a succession). */
  def computeTransitionLinkConnectors(r: Resolver, transition: Z): Z = {
    if (r.computingTransitionLinks.contains(transition)) {
      return Inheritance.transitionLinkFeatureOf(r, transition)
    }
    r.computingTransitionLinks = r.computingTransitionLinks + transition
    var link = Inheritance.transitionLinkFeatureOf(r, transition)
    if (link < 0) {
      val succession = Usages.successionOf(r, transition)
      if (succession >= 0) {
        link = r.md.newElement(Cls.ReferenceUsage, -1)
        val membership = r.md.newElement(Cls.FeatureMembership, -1)
        r.md.insertChild(parent = membership, feature = Feat.Relationship_ownedRelatedElement, position = 0,
          child = link)
        r.md.insertChild(parent = transition, feature = Feat.Element_ownedRelationship,
          position = r.md.childrenOf(transition, Feat.Element_ownedRelationship).size, child = membership)
        addBindingConnector(r = r, t = transition, source = succession, target = link)
      }
      val parameters = Inheritance.ownedParametersOf(r, transition)
      if (parameters.nonEmpty) {
        // TransitionUsage.source: the source feature's feature target
        val sourceFeature = Usages.sourceFeatureOf(r, transition)
        val source: Z = if (sourceFeature >= 0) Naming.basicFeatureOf(r, sourceFeature) else -1
        if (source >= 0) {
          addBindingConnector(r = r, t = transition, source = source, target = parameters(0))
        }
      }
    }
    r.computingTransitionLinks = r.computingTransitionLinks - transition
    return link
  }

  // ---------------------------------------------------------------- connectors

  /** addContextFeaturingType, by the adapter's override. SuccessionAsUsageAdapter's: a transition's succession is
    * featured by the transition's featuring types (after the transition is transformed). ConnectorAdapter's (and
    * what ConnectionUsageAdapter does): featured by its context type if necessary. */
  def addContextFeaturingType(r: Resolver, c: Z): Unit = {
    if (Adapters.adapterIs(r, c, Cls.SuccessionAsUsage)) {
      val ns = Derived.owningNamespace(r, c)
      if (Derived.isA(r, ns, Cls.TransitionUsage) && Usages.successionOf(r, ns) == c) {
        Transform.transform(r, ns)
        Featuring.addFeaturingTypes(r, c, Featuring.featuringTypesOf(r, ns))
      }
      return
    }
    Featuring.addFeaturingTypeIfNecessary(r, c, contextTypeFor(r, c))
  }

  /** ConnectorAdapter.addEndSubsetting: an end with an owned expression subsets its result (after the expression is
    * transformed). */
  def addEndSubsetting(r: Resolver, c: Z): Unit = {
    for (end <- Inheritance.endFeatureOf(r, c) if end >= 0) {
      var expression: Z = -1
      for (f <- Inheritance.ownedFeatures(r, end) if expression < 0 && Derived.isA(r, f, Cls.Expression)) {
        expression = f
      }
      if (expression >= 0) {
        Transform.transform(r, expression)
        Implied.addImplicitGeneralType(r = r, g = end, kind = Cls.Subsetting,
          general = Inheritance.resultParameterOf(r, expression))
      }
    }
  }

  /** ForLoopActionUsageAdapter.transformLoopVariable: the loop variable (the first owned feature, if a reference
    * usage) becomes protected if public, redefines the library's loop variable and subsets the first owned
    * parameter (if a reference usage), and gets no more implied general types. */
  def transformLoopVariable(r: Resolver, loop: Z): Unit = {
    val ownedFeatures = Inheritance.ownedFeatures(r, loop)
    if (ownedFeatures.isEmpty || !Derived.isA(r, ownedFeatures(0), Cls.ReferenceUsage)) {
      return
    }
    val loopVariable = ownedFeatures(0)
    val membership = Derived.owningMembership(r, loopVariable)
    if (Derived.visibility(r, membership) == VisibilityKind.PUBLIC) {
      r.md.setValue(membership, Feat.Membership_visibility, Value.Enum(VisibilityKind.PROTECTED))
    }
    Implied.addDefaultGeneralTypeNamed(r = r, g = loopVariable, kind = Cls.Redefinition,
      name = Adapters.defaultSupertypeFor(r.md.classOf(loop), "loopVariable"))
    val parameters = Inheritance.ownedParametersOf(r, loop)
    if (parameters.nonEmpty && Derived.isA(r, parameters(0), Cls.ReferenceUsage)) {
      Implied.addImplicitGeneralType(r = r, g = loopVariable, kind = Cls.Subsetting, general = parameters(0))
    }
    val s = Implied.state(r, loopVariable)
    Implied.setState(r, loopVariable, s(addAllowed = F))
  }
}
