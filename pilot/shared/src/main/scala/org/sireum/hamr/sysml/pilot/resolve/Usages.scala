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
 * KerML/SysML front end: UsageUtil (isVariant, getOwningVariationDefinitionFor, getOwningVariationUsageFor,
 * getTransitionFeaturesOf, getPayloadParameterOf, getAccepterPayloadParameterOf, getSourceFeature,
 * getSourceFeatureOf, getTargetFeature, getPreviousFeature, isMessage), FeatureUtil (chainFeatures,
 * addChainingFeature), TypeUtil.getFeaturesByMembershipIn and the derived TransitionUsage.triggerAction,
 * TransitionUsage.succession and Feature.chainingFeature (org.omg.sysml.logic), each (c) Model Driven Solutions,
 * Inc. (and 2026 Obeo). Changed: elements are numbers; created elements are added to the model, held outside its
 * files.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.{Ref, Value}
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, TransitionFeatureKind}

object Usages {

  // ---------------------------------------------------------------- variations

  /** UsageUtil.isVariant: owned through a variant membership. */
  @pure def isVariant(r: Resolver, u: Z): B = {
    return Derived.isA(r, Derived.owningMembership(r, u), Cls.VariantMembership)
  }

  /** UsageUtil.getOwningVariationDefinitionFor: the owning namespace, if a variation definition. */
  @pure def owningVariationDefinitionFor(r: Resolver, u: Z): Z = {
    val owner = Derived.owningNamespace(r, u)
    return if (Derived.isA(r, owner, Cls.Definition) && Derived.bool(r, owner, Feat.Definition_isVariation)) owner else -1
  }

  /** UsageUtil.getOwningVariationUsageFor: the owning namespace, if a variation usage. */
  @pure def owningVariationUsageFor(r: Resolver, u: Z): Z = {
    val owner = Derived.owningNamespace(r, u)
    return if (Derived.isA(r, owner, Cls.Usage) && Derived.bool(r, owner, Feat.Usage_isVariation)) owner else -1
  }

  // ---------------------------------------------------------------- transitions

  /** TypeUtil.getFeaturesByMembershipIn: the features of the type's feature memberships (owned and inherited) of a
    * membership class. */
  def featuresByMembershipIn(r: Resolver, t: Z, kind: Z): ISZ[Z] = {
    return for (m <- Inheritance.featureMembership(r, t) if Derived.isA(r, m, kind)) yield Derived.ownedMemberFeature(r, m)
  }

  /** UsageUtil.getPayloadParameterOf: the second feature of a parameter membership. */
  def payloadParameterOf(r: Resolver, transition: Z): Z = {
    val ps = featuresByMembershipIn(r, transition, Cls.ParameterMembership)
    return if (ps.size < 2) -1 else ps(1)
  }

  /** UsageUtil.getTransitionFeaturesOf: the features of the owned transition feature memberships of a kind. */
  @pure def transitionFeaturesOf(r: Resolver, transition: Z, kind: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (m <- Derived.ownedMemberships(r, transition) if Derived.isA(r, m, Cls.TransitionFeatureMembership)) {
      r.md.value(m, Feat.TransitionFeatureMembership_kind) match {
        case Some(v: Value.Enum) if v.literal == kind =>
          val f = Derived.ownedMemberFeature(r, m)
          if (f >= 0) {
            out = out :+ f
          }
        case _ =>
      }
    }
    return out
  }

  /** TransitionUsage.triggerAction: the trigger features that are accept actions. */
  @pure def triggerActions(r: Resolver, transition: Z): ISZ[Z] = {
    return for (f <- transitionFeaturesOf(r, transition, TransitionFeatureKind.TRIGGER)
                if Derived.isA(r, f, Cls.AcceptActionUsage)) yield f
  }

  /** UsageUtil.getAccepterPayloadParameterOf: the first owned parameter of the first trigger action. */
  def accepterPayloadParameterOf(r: Resolver, transition: Z): Z = {
    val triggers = triggerActions(r, transition)
    if (triggers.isEmpty) {
      return -1
    }
    val ps = Inheritance.ownedParametersOf(r, triggers(0))
    return if (ps.isEmpty) -1 else ps(0)
  }

  /** TransitionUsage.succession: the first owned member that is a succession. */
  @pure def successionOf(r: Resolver, transition: Z): Z = {
    for (m <- Derived.ownedMemberships(r, transition)) {
      val e = Derived.ownedMemberElement(r, m)
      if (Derived.isA(r, m, Cls.OwningMembership) && Derived.isA(r, e, Cls.Succession)) {
        return e
      }
    }
    return -1
  }

  /** UsageUtil.getSourceFeature: a transition's succession's is the transition's source; else the previous
    * feature. */
  def sourceFeature(r: Resolver, f: Z): Z = {
    val owner = Derived.owningNamespace(r, f)
    if (Derived.isA(r, owner, Cls.TransitionUsage) && successionOf(r, owner) == f) {
      return sourceFeatureOf(r, owner)
    }
    return previousFeature(r, f)
  }

  /** UsageUtil.getSourceFeatureOf: after the transition's additional members, the first member of an owned
    * membership that is not a feature membership whose basic feature is an action. */
  def sourceFeatureOf(r: Resolver, transition: Z): Z = {
    Transformations.addAdditionalMembersTo(r, transition)
    for (m <- Derived.ownedMemberships(r, transition) if !Derived.isA(r, m, Cls.FeatureMembership)) {
      val e = Derived.memberElement(r, m)
      if (Derived.isA(r, e, Cls.Feature) && Derived.isA(r, Naming.basicFeatureOf(r, e), Cls.ActionUsage)) {
        return e
      }
    }
    return -1
  }

  /** UsageUtil.getTargetFeature: the feature of the owning type's next owned feature membership. */
  @pure def targetFeature(r: Resolver, f: Z): Z = {
    val t = Derived.owningType(r, f)
    if (t < 0) {
      return -1
    }
    val ms: ISZ[Z] = for (m <- Derived.ownedMemberships(r, t) if Derived.isA(r, m, Cls.FeatureMembership)) yield m
    // Java's indexOf: -1 if f is not owned through one of them (then the first)
    val j = ops.ISZOps(ms).indexOf(Derived.owningRelationship(r, f))
    val i: Z = (if (j < ms.size) j else -1) + 1
    return if (i < ms.size) Derived.ownedMemberFeature(r, ms(i)) else -1
  }

  /** UsageUtil.getPreviousFeature: the member element of the nearest earlier owned membership of the owning type
    * that is a feature, not a parameter, not a transition, and not a connector unless a message. */
  def previousFeature(r: Resolver, f: Z): Z = {
    val owner = Derived.owningNamespace(r, f)
    if (!Derived.isA(r, owner, Cls.Type)) {
      return -1
    }
    val ms = Derived.ownedMemberships(r, owner)
    val j = ops.ISZOps(ms).indexOf(Derived.owningMembership(r, f))
    var i: Z = if (j < ms.size) j - 1 else -1
    while (i >= 0) {
      val e = Derived.memberElement(r, ms(i))
      if (Derived.isA(r, e, Cls.Feature) && !Inheritance.isParameter(r, e) && !Derived.isA(r, e, Cls.TransitionUsage) &&
        (!Derived.isA(r, e, Cls.Connector) || isMessage(r, e))) {
        return e
      }
      i = i - 1
    }
    return -1
  }

  /** UsageUtil.isMessage: a flow usage with no end features. */
  def isMessage(r: Resolver, f: Z): B = {
    return Derived.isA(r, f, Cls.FlowUsage) &&
      !ops.ISZOps(Inheritance.ownedFeatures(r, f)).exists((x: Z) => Derived.bool(r, x, Feat.Feature_isEnd))
  }

  // ---------------------------------------------------------------- feature chains

  /** Feature.chainingFeature: the chaining features of its owned feature chainings. */
  def chainingFeaturesOf(r: Resolver, f: Z): ISZ[Z] = {
    return for (ch <- Derived.ownedFeatureChainings(r, f)) yield r.refValue(ch, Feat.FeatureChaining_chainingFeature)
  }

  /** FeatureUtil.chainFeatures: a new feature (held outside the model) chaining the features, a chained feature by
    * its own chaining features. */
  def chainFeatures(r: Resolver, features: ISZ[Z]): Z = {
    val chained = r.md.newElement(Cls.Feature, -1)
    for (f <- features) {
      val cs = chainingFeaturesOf(r, f)
      if (cs.isEmpty) {
        addChainingFeature(r, chained, f)
      } else {
        for (c <- cs) {
          addChainingFeature(r, chained, c)
        }
      }
    }
    return chained
  }

  /** FeatureUtil.addChainingFeature: a new feature chaining, last among the chained feature's owned
    * relationships. */
  def addChainingFeature(r: Resolver, chained: Z, chaining: Z): Unit = {
    val ch = r.md.newElement(Cls.FeatureChaining, -1)
    r.md.setRefs(ch, Feat.FeatureChaining_chainingFeature, ISZ(Ref.Known(chaining)))
    val n = r.md.childrenOf(chained, Feat.Element_ownedRelationship).size
    r.md.insertChild(parent = chained, feature = Feat.Element_ownedRelationship, position = n, child = ch)
  }
}
