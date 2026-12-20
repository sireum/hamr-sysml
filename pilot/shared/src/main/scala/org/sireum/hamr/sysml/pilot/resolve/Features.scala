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
 * KerML/SysML front end: FeatureAdapter (addOwnedCrossFeatureSpecialization, getBoundValueResult,
 * addBoundValueSubsetting, addCrossingSpecialization, getCrossedFeature, getCrossFeatureOf) and FeatureUtil
 * (getCrossFeatureOf, getOwnedCrossFeatureOf, isOwnedCrossFeature) and the derived Feature.ownedCrossSubsetting
 * (org.omg.sysml.logic), each (c) Model Driven Solutions, Inc. (and 2026 Obeo). Changed: elements are numbers;
 * created elements are added to the model, held outside its files.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.Ref
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat}

object Features {

  /** FeatureUtil.getOwnedCrossFeatureOf: of an end feature with an owning type, its first owned member that is a
    * feature (not a multiplicity, metadata feature or binding connector) not owned through a feature membership or
    * a feature value. */
  def ownedCrossFeatureOf(r: Resolver, ns: Z): Z = {
    if (!Derived.isA(r, ns, Cls.Feature) || !Derived.bool(r, ns, Feat.Feature_isEnd) || Derived.owningType(r, ns) < 0) {
      return -1
    }
    for (e <- Inheritance.ownedMembers(r, ns)) {
      val m = Derived.owningMembership(r, e)
      if (Derived.isA(r, e, Cls.Feature) && !Derived.isA(r, e, Cls.Multiplicity) && !Derived.isA(r, e, Cls.MetadataFeature) &&
        !Derived.isA(r, e, Cls.BindingConnector) && !Derived.isA(r, m, Cls.FeatureMembership) &&
        !Derived.isA(r, m, Cls.FeatureValue)) {
        return e
      }
    }
    return -1
  }

  /** FeatureUtil.isOwnedCrossFeature: the owned cross feature of its owning namespace. */
  def isOwnedCrossFeature(r: Resolver, f: Z): B = {
    return f >= 0 && f == ownedCrossFeatureOf(r, Derived.owningNamespace(r, f))
  }

  /** Feature.ownedCrossSubsetting: the first owned subsetting that is a cross subsetting. */
  def ownedCrossSubsetting(r: Resolver, f: Z): Z = {
    for (s <- Derived.ownedSpecializations(r, f) if Derived.isA(r, s, Cls.CrossSubsetting)) {
      return s
    }
    return -1
  }

  /** FeatureAdapter.getCrossedFeature: the owned cross subsetting's crossed feature, else the first implied one. */
  def crossedFeature(r: Resolver, f: Z): Z = {
    val cs = ownedCrossSubsetting(r, f)
    if (cs >= 0) {
      return r.refValue(cs, Feat.CrossSubsetting_crossedFeature)
    }
    Implied.computeImplicitGeneralTypes(r, f)
    val implied = Implied.implicitGeneralTypesOnly(r, f, Cls.CrossSubsetting)
    return if (implied.isEmpty) -1 else implied(0)
  }

  /** Feature.crossFeature (FeatureUtil.getCrossFeatureOf): the second chaining feature of the crossed feature. */
  def crossFeatureOf(r: Resolver, f: Z): Z = {
    val crossed = crossedFeature(r, f)
    if (crossed >= 0) {
      val cs = Usages.chainingFeaturesOf(r, crossed)
      if (cs.size >= 2) {
        return cs(1)
      }
    }
    return -1
  }

  /** FeatureAdapter.getCrossFeatureOf: its cross feature, else, after it is transformed, the basic feature of its
    * first implied cross subsetting. */
  def adapterCrossFeatureOf(r: Resolver, f: Z): Z = {
    val cf = crossFeatureOf(r, f)
    if (cf >= 0) {
      return cf
    }
    Transform.transform(r, f)
    val implied = Implied.implicitGeneralTypesOnly(r, f, Cls.CrossSubsetting)
    return if (implied.isEmpty) -1 else Naming.basicFeatureOf(r, implied(0))
  }

  /** FeatureAdapter.addOwnedCrossFeatureSpecialization: an owned cross feature is typed by its owner's types and
    * subsets the cross features of the ends its owner redefines. */
  def addOwnedCrossFeatureSpecialization(r: Resolver, g: Z): Unit = {
    if (!isOwnedCrossFeature(r, g)) {
      return
    }
    val owner = Derived.owningNamespace(r, g)
    for (t <- Inheritance.typesOf(r, owner)) {
      Implied.addImplicitGeneralType(r = r, g = g, kind = Cls.FeatureTyping, general = t)
    }
    for (rf <- Redefinitions.redefinedFeaturesWithComputed(r, owner) if Derived.bool(r, rf, Feat.Feature_isEnd)) {
      val cf = adapterCrossFeatureOf(r, rf)
      if (cf >= 0) {
        Implied.addImplicitGeneralType(r = r, g = g, kind = Cls.Subsetting, general = cf)
      }
    }
  }

  /** FeatureAdapter.getBoundValueResult: for a feature value that is not a default, after its value is transformed,
    * the chain of the value and its result (a new feature); -1 if none. */
  def boundValueResult(r: Resolver, g: Z): Z = {
    val valuation = Expressions.valuationFor(r, g)
    if (valuation < 0 || Derived.bool(r, valuation, Feat.FeatureValue_isDefault)) {
      return -1
    }
    val value = Derived.ownedMemberElement(r, valuation)
    if (value < 0) {
      return -1
    }
    Transform.transform(r, value)
    val valueResult = Inheritance.resultParameterOf(r, value)
    return if (valueResult < 0) -1 else Usages.chainFeatures(r, ISZ(value, valueResult))
  }

  /** FeatureAdapter.addBoundValueSubsetting: a feature with no owned specializations and no direction subsets its
    * bound value's result. */
  def addBoundValueSubsetting(r: Resolver, g: Z): Unit = {
    val result = boundValueResult(r, g)
    if (result >= 0 && Derived.ownedSpecializations(r, g).isEmpty && Expressions.direction(r, g) < 0) {
      Implied.addImplicitGeneralType(r = r, g = g, kind = Cls.Subsetting, general = result)
    }
  }

  /** FeatureAdapter.addCrossingSpecialization: an end with an owned cross feature, and no cross subsetting owned or
    * implied, cross-subsets the chain of the other end (of two) and the cross feature; with other than two ends,
    * the chain of a new feature (featured by the owning type, owned by the chain's first feature chaining) and the
    * cross feature, after which the cross feature gets its type featuring and the new feature is typed by the cross
    * feature's featuring types. */
  def addCrossingSpecialization(r: Resolver, g: Z): Unit = {
    val ownedCrossFeature = ownedCrossFeatureOf(r, g)
    if (ownedCrossFeature < 0 || ownedCrossSubsetting(r, g) >= 0 ||
      Implied.implicitGeneralTypesOnly(r, g, Cls.CrossSubsetting).nonEmpty) {
      return
    }
    val owningType = Derived.owningType(r, g)
    if (owningType < 0) {
      return
    }
    val ends = Implied.ownedEndFeatures(r, owningType)
    if (ends.size == 2) {
      val otherEnd: Z = if (ends(0) == g) ends(1) else ends(0)
      Implied.addImplicitGeneralType(r = r, g = g, kind = Cls.CrossSubsetting,
        general = Usages.chainFeatures(r, ISZ(otherEnd, ownedCrossFeature)))
    } else {
      val firstFeature = r.md.newElement(Cls.Feature, -1)
      Featuring.addFeaturingTypes(r, firstFeature, ISZ(owningType))
      val chain = Usages.chainFeatures(r, ISZ(firstFeature, ownedCrossFeature))
      val firstChaining = Derived.ownedFeatureChainings(r, chain)(0)
      r.md.insertChild(parent = firstChaining, feature = Feat.Relationship_ownedRelatedElement, position = 0,
        child = firstFeature)
      Implied.addImplicitGeneralType(r = r, g = g, kind = Cls.CrossSubsetting, general = chain)
      Featuring.addOwnedCrossFeatureTypeFeaturing(r, ownedCrossFeature)
      for (t <- Featuring.featuringTypesOf(r, ownedCrossFeature)) {
        val typing = r.md.newElement(Cls.FeatureTyping, -1)
        r.md.setRefs(typing, Feat.FeatureTyping_typedFeature, ISZ(Ref.Known(firstFeature)))
        r.md.setRefs(typing, Feat.FeatureTyping_type, if (t >= 0) ISZ(Ref.Known(t)) else ISZ())
        r.md.insertChild(parent = firstFeature, feature = Feat.Element_ownedRelationship,
          position = r.md.childrenOf(firstFeature, Feat.Element_ownedRelationship).size, child = typing)
      }
    }
  }
}
