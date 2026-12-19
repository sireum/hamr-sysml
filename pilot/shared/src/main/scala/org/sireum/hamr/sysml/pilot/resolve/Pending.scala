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
 * KerML/SysML front end: FeatureUtil.getLastChainingFeatureOf and Feature_chainingFeature
 * (org.omg.sysml.logic/.../util, delegate, (c) Model Driven Solutions, Inc.), and Package_filterCondition.
 * Changed: what later steps of the port supply is not there yet (each marked TO DO).
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat}

/** Redefinition and feature chains, as lookup uses them. */
object Redefinitions {

  /** FeatureUtil.getAllRedefinedFeaturesOf: the feature and those it redefines. TO DO (phase 2 step 4): the
    * redefined features. */
  def allRedefinedFeaturesOf(r: Resolver, f: Z): HashSet[Z] = {
    return HashSet.empty[Z] + f
  }

  /** TypeUtil.getFeaturesRedefinedBy. TO DO (step 4). */
  def featuresRedefinedBy(r: Resolver, typ: Z, skip: Z): ISZ[Z] = {
    return ISZ()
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

  /** TypeUtil.getImplicitGeneralTypesFor. TO DO (step 5). */
  def implicitGeneralTypesFor(r: Resolver, typ: Z): ISZ[Z] = {
    return ISZ()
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
