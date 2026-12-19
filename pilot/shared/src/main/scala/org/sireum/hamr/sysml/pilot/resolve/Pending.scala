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
 * methods, Feature_chainingFeature, Feature_ownedRedefinition, Type_ownedFeature and Package_filterCondition
 * (org.omg.sysml.logic/.../util, adapter, delegate, (c) Model Driven Solutions, Inc.).
 * Changed: what later steps of the port supply is not there yet (each marked TO DO).
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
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
    * redefines, directly or not. (The pilot caches it unless a redefined feature is unresolved.) */
  def allRedefinedFeaturesOf(r: Resolver, f: Z): HashSet[Z] = {
    return addAllRedefinedFeaturesTo(r, f, HashSet.empty)
  }

  /** FeatureAdapter.addAllRedefinedFeaturesTo */
  def addAllRedefinedFeaturesTo(r: Resolver, f: Z, set0: HashSet[Z]): HashSet[Z] = {
    var set = set0 + f
    if (f < 0) {
      return set // a proxy redefines nothing
    }
    for (redefined <- redefinedFeaturesWithComputed(r, f) if !set.contains(redefined)) {
      set = addAllRedefinedFeaturesTo(r, redefined, set)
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

  /** NamespaceUtil.addAdditionalMembersTo (NamespaceAdapter.addAdditionalMembers). TO DO (phase 2 step 5):
    * transition usages and constructor expressions. */
  def addAdditionalMembersTo(r: Resolver, ns: Z): Unit = {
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
