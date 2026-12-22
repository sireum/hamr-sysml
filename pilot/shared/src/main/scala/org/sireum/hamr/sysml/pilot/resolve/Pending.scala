// #Sireum
/*****************************************************************************
 * SysML 2 Pilot Implementation
 * Copyright (c) 2021-2026 Model Driven Solutions, Inc.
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
 * KerML/SysML front end: FeatureUtil.getLastChainingFeatureOf, getRedefinedFeaturesWithComputedOf,
 * getAllRedefinedFeaturesOf, addAllRedefinedFeaturesTo, TypeUtil.getFeaturesRedefinedBy, FeatureAdapter's redefinition
 * methods, Feature_chainingFeature, Feature_ownedRedefinition, Type_ownedFeature, Package_filterCondition,
 * NamespaceUtil.addAdditionalMembersTo with ConstructorExpressionAdapter.addResultTyping and
 * TransitionUsageAdapter.computeSource (org.omg.sysml.logic/.../util, adapter, delegate, (c) Model Driven Solutions,
 * Inc.).
 * Changed: elements are numbers; created elements are added to the model, held outside its files.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.Ref
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat}

/** Redefinition and feature chains, as lookup uses them. */
object Redefinitions {

  /** FeatureUtil.getRedefinedFeaturesWithComputedOf (FeatureAdapter.getRedefinedFeaturesWithComputed): the features
    * redefined by the feature's owned redefinitions (resolved; one that does not resolve is Resolver.Proxy, as the
    * pilot keeps its proxy; none if there is no redefined feature), then its computed redefinitions (computed
    * first: addComputedRedefinitions). */
  def redefinedFeaturesWithComputed(r: Resolver, f: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    if (f < 0) {
      return out
    }
    Implied.addComputedRedefinitions(r, f, -1)
    for (x <- Derived.ownedRelationships(r, f) if Derived.isA(r, x, Cls.Redefinition)) {
      // Feature_ownedRedefinition: those whose redefining feature is f
      if (r.refValue(x, Feat.Redefinition_redefiningFeature) == f) {
        val redefined = r.refValueOrProxy(x, Feat.Redefinition_redefinedFeature)
        if (redefined != -1) {
          out = out :+ redefined
        }
      }
    }
    return out ++ Implied.implicitGeneralTypesOnly(r, f, Cls.Redefinition)
  }

  /** FeatureUtil.getAllRedefinedFeaturesOf (FeatureAdapter.getAllRedefinedFeatures): the feature and all those it
    * redefines, directly or not; cached (until the feature's caches are cleared) unless one is unresolved. As the
    * pilot's, the cache entry is made first, the redefinitions are forced to be computed again, and a read while it
    * is being computed sees the set as filled so far. The set is a list without duplicates, in the order found
    * (these sets are short: a list is searched faster than a HashSet, whose elements must be gathered from its
    * buckets). */
  def allRedefinedFeaturesOf(r: Resolver, f: Z): ISZ[Z] = {
    r.allRedefinedCache.get(f) match {
      case Some(set) => return set
      case _ =>
    }
    r.allRedefinedCache.put(f, ISZ[Z]())
    if (f >= 0) {
      // forceComputeRedefinitions
      val s = Implied.state(r, f)
      Implied.setState(r, f, s(computeRedefinitions = s.addAllowed))
    }
    val set = addAllRedefinedFeaturesTo(r = r, f = f, set0 = ISZ(), root = f)
    if (ops.ISZOps(set).contains(Resolver.Proxy)) {
      r.allRedefinedCache.remove(f)
    } else {
      r.allRedefinedCache.put(f, set)
    }
    return set
  }

  /** FeatureAdapter.addAllRedefinedFeaturesTo, into the set being computed for root (kept in the cache as it
    * grows; a list without duplicates). */
  def addAllRedefinedFeaturesTo(r: Resolver, f: Z, set0: ISZ[Z], root: Z): ISZ[Z] = {
    var set: ISZ[Z] = if (ops.ISZOps(set0).contains(f)) set0 else set0 :+ f
    r.allRedefinedCache.put(root, set)
    if (f < 0) {
      return set // a proxy redefines nothing
    }
    for (redefined <- redefinedFeaturesWithComputed(r, f) if !ops.ISZOps(set).contains(redefined)) {
      set = addAllRedefinedFeaturesTo(r = r, f = redefined, set0 = set, root = root)
    }
    return set
  }

  /** TypeUtil.getFeaturesRedefinedBy: the features redefined by the type's owned features, but skip. */
  def featuresRedefinedBy(r: Resolver, typ: Z, skip: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (m <- Derived.ownedRelationships(r, typ) if Derived.isA(r, m, Cls.FeatureMembership)) {
      // Type_ownedFeature: the owned member features of the owned feature memberships
      val rs = Derived.ownedRelatedElements(r, m)
      if (rs.nonEmpty && Derived.isA(r, rs(0), Cls.Feature) && rs(0) != skip) {
        out = out ++ redefinedFeaturesWithComputed(r, rs(0))
      }
    }
    return out
  }

  /** FeatureUtil.getLastChainingFeatureOf: the chaining feature of the feature's last owned feature chaining
    * (Feature_chainingFeature), resolved; -1 if none. */
  def lastChainingFeatureOf(r: Resolver, f: Z): Z = {
    val chs = Derived.ownedFeatureChainings(r, f)
    return if (chs.isEmpty) -1 else r.refValue(chs(chs.size - 1), Feat.FeatureChaining_chainingFeature)
  }
}

/** What transformation adds, as lookup uses it. */
object Transformations {

  /** NamespaceUtil.addAdditionalMembersTo (addAdditionalMembers, by the adapter's override):
    * ConstructorExpressionAdapter's result typing; TransitionUsageAdapter's source (computeSource), then its link
    * connectors (computeTransitionLinkConnectors). */
  def addAdditionalMembersTo(r: Resolver, ns: Z): Unit = {
    if (Adapters.adapterIs(r, ns, Cls.ConstructorExpression)) {
      constructorAddResultTyping(r, ns)
    } else if (Adapters.adapterIs(r, ns, Cls.TransitionUsage)) {
      computeTransitionSource(r, ns)
      Connectors.computeTransitionLinkConnectors(r, ns)
    }
  }

  /** ConstructorExpressionAdapter.addResultTyping: the owned result parameter is typed by (or subsets) the
    * instantiated type. */
  def constructorAddResultTyping(r: Resolver, e: Z): Unit = {
    val instantiated = Implied.instantiatedType(r, e)
    if (instantiated >= 0) {
      val result = Expressions.ownedResultParameterOf(r, e)
      if (result >= 0) {
        val kind: Z = if (Derived.isA(r, instantiated, Cls.Feature)) Cls.Subsetting else Cls.FeatureTyping
        Implied.addImplicitGeneralType(r = r, g = result, kind = kind, general = instantiated)
      }
    }
  }

  /** TransitionUsageAdapter.computeSource: with no owned membership, or a parameter membership first, a new
    * membership of the previous feature becomes the first owned relationship; a first membership with no member
    * element gets the previous feature. */
  def computeTransitionSource(r: Resolver, t: Z): Unit = {
    val ms = Derived.ownedMemberships(r, t)
    if (ms.isEmpty || Derived.isA(r, ms(0), Cls.ParameterMembership)) {
      val source = Usages.previousFeature(r, t)
      val m = r.md.newElement(Cls.Membership, -1)
      r.md.setRefs(m, Feat.Membership_memberElement, if (source >= 0) ISZ(Ref.Known(source)) else ISZ())
      r.md.insertChild(parent = t, feature = Feat.Element_ownedRelationship, position = 0, child = m)
    } else if (Derived.memberElement(r, ms(0)) < 0) {
      val source = Usages.previousFeature(r, t)
      r.md.setRefs(ms(0), Feat.Membership_memberElement, if (source >= 0) ISZ(Ref.Known(source)) else ISZ())
    }
  }

  /** TypeUtil.getImplicitGeneralTypesFor (Implied). */
  def implicitGeneralTypesFor(r: Resolver, typ: Z): ISZ[Z] = {
    return Implied.implicitGeneralTypes(r, typ)
  }
}

/** Package filters, as lookup uses them. */
object Filters {

  /** Whether a package has filter conditions (Package_filterCondition: its element filter memberships). */
  @pure def hasFilterCondition(r: Resolver, pkg: Z): B = {
    for (m <- Derived.ownedMemberships(r, pkg) if Derived.isA(r, m, Cls.ElementFilterMembership)) {
      return T
    }
    return F
  }
}
