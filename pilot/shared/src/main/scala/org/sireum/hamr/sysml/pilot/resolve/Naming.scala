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
 * KerML/SysML front end: effective names, from org.omg.sysml.logic/.../delegate/invocation (Element_effectiveName,
 * Element_effectiveShortName, Feature_effectiveName, Feature_effectiveShortName, ConjugatedPortDefinition_effectiveName,
 * and the namingFeature delegates of Feature, Usage, ReferenceUsage, ConstraintUsage,
 * PerformActionUsage, ExhibitStateUsage, IncludeUseCaseUsage and RenderingUsage), the setting delegates they read
 * (PerformActionUsage_performedAction, ExhibitStateUsage_exhibitedState, IncludeUseCaseUsage_useCaseIncluded,
 * ConjugatedPortDefinition_originalPortDefinition, Feature_ownedReferenceSubsetting, Feature_featureTarget), and
 * FeatureUtil.computeEffectiveName, computeEffectiveShortName, getEffectiveReferencedFeatureOf, getBasicFeatureOf,
 * FeatureAdapter.getReferencedFeature and UsageUtil.getOwningVariantMembershipFor, each (c) Model Driven Solutions,
 * Inc. Changed: an operation's delegate is chosen by a function over the class (the implementation classes'
 * single inheritance, along each class's first superclass); the caches are the resolver's.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat}

object Naming {

  /** The class among cs that an element's implementation class inherits an operation from: the nearest along the
    * class and its first superclasses (Java's single inheritance of the EMF implementation classes); -1 if none. */
  @pure def implementingClass(r: Resolver, g: Z, cs: ISZ[Z]): Z = {
    var c = r.md.classOf(g)
    while (c >= 0) {
      if (ops.ISZOps(cs).contains(c)) {
        return c
      }
      val supers = r.t.classes(c).supers
      c = if (supers.isEmpty) -1 else supers(0)
    }
    return -1
  }

  /** Element.effectiveName(), by the class's delegate. */
  def effectiveName(r: Resolver, g: Z): Option[String] = {
    // (LifeClass, whose name is "Life", is not a metamodel class: the pilot creates its elements while transforming.
    // TO DO (phase 2 step 5).)
    val c = implementingClass(r, g, ISZ(Cls.Feature, Cls.ConjugatedPortDefinition))
    if (c == Cls.Feature) {
      return computeEffectiveName(r, g, HashSet.empty, T)
    } else if (c == Cls.ConjugatedPortDefinition) {
      val original = originalPortDefinition(r, g)
      if (original >= 0) {
        effectiveName(r, original) match {
          case Some(n) => return Some(st"~$n".render)
          case _ =>
        }
      }
      return None()
    } else {
      return Derived.str(r, g, Feat.Element_declaredName)
    }
  }

  /** Element.effectiveShortName() */
  def effectiveShortName(r: Resolver, g: Z): Option[String] = {
    if (implementingClass(r, g, ISZ(Cls.Feature)) == Cls.Feature) {
      return computeEffectiveName(r, g, HashSet.empty, F)
    }
    return Derived.str(r, g, Feat.Element_declaredShortName)
  }

  /** FeatureUtil.computeEffectiveName (isName) and computeEffectiveShortName: the declared one if a name or short
    * name is declared; else the naming feature's, cached (FeatureAdapter.storeEffectiveName). */
  def computeEffectiveName(r: Resolver, f: Z, visited0: HashSet[Z], isName: B): Option[String] = {
    val declaredName = Derived.str(r, f, Feat.Element_declaredName)
    val declaredShortName = Derived.str(r, f, Feat.Element_declaredShortName)
    if (declaredName.nonEmpty || declaredShortName.nonEmpty) {
      return if (isName) declaredName else declaredShortName
    }
    val cached: Option[String] = if (isName) r.effectiveNames.get(f) else r.effectiveShortNames.get(f)
    if (cached.nonEmpty) {
      return cached
    }
    val visited = visited0 + f
    var result: Option[String] = None()
    val namingFeature = namingFeatureOf(r, f)
    if (namingFeature >= 0 && !visited.contains(namingFeature)) {
      result = computeEffectiveName(r, namingFeature, visited, isName)
      result match {
        case Some(n) =>
          if (isName) {
            r.effectiveNames = r.effectiveNames + f ~> n
          } else {
            r.effectiveShortNames = r.effectiveShortNames + f ~> n
          }
        case _ =>
      }
    }
    return result
  }

  /** Feature.namingFeature(), by the class's delegate. */
  def namingFeatureOf(r: Resolver, f: Z): Z = {
    val c = implementingClass(r, f, ISZ(Cls.ConstraintUsage, Cls.ExhibitStateUsage, Cls.IncludeUseCaseUsage,
      Cls.PerformActionUsage, Cls.ReferenceUsage, Cls.RenderingUsage, Cls.Usage, Cls.Feature))
    if (c == Cls.ConstraintUsage) {
      val m = Derived.owningRelationship(r, f)
      return if (Derived.isA(r, m, Cls.RequirementConstraintMembership)) effectiveReferencedFeatureOf(r, f, Cls.ConstraintUsage)
        else featureNamingFeature(r, f)
    } else if (c == Cls.ExhibitStateUsage) {
      val s = effectiveReferencedFeatureOf(r, f, Cls.StateUsage)
      return if (s != f) s else featureNamingFeature(r, f)
    } else if (c == Cls.RenderingUsage) {
      if (Derived.isA(r, Derived.owningRelationship(r, f), Cls.ViewRenderingMembership)) {
        val rs = ownedReferenceSubsetting(r, f)
        if (rs >= 0) {
          val referenced = r.refValue(rs, Feat.ReferenceSubsetting_referencedFeature)
          if (referenced >= 0) {
            return basicFeatureOf(r, referenced) // featureTarget
          }
        }
      }
      return featureNamingFeature(r, f)
    } else if (c == Cls.IncludeUseCaseUsage) {
      val u = effectiveReferencedFeatureOf(r, f, Cls.UseCaseUsage)
      return if (u != f) u else usageNamingFeature(r, f)
    } else if (c == Cls.PerformActionUsage) {
      val a = effectiveReferencedFeatureOf(r, f, Cls.ActionUsage)
      return if (a != f) a else usageNamingFeature(r, f)
    } else if (c == Cls.ReferenceUsage) {
      // TO DO (phase 2 step 5): a transition's payload parameter (TransitionUsage.inputParameter(2)) is named by
      // its trigger's payload parameter
      return usageNamingFeature(r, f)
    } else if (c == Cls.Usage) {
      return usageNamingFeature(r, f)
    } else {
      return featureNamingFeature(r, f)
    }
  }

  /** Usage_namingFeature: a variant's referenced feature, else as for any feature. */
  def usageNamingFeature(r: Resolver, f: Z): Z = {
    if (Derived.isA(r, Derived.owningRelationship(r, f), Cls.VariantMembership)) {
      val referenced = referencedFeatureOf(r, f)
      if (referenced >= 0) {
        return referenced
      }
    }
    return featureNamingFeature(r, f)
  }

  /** Feature_namingFeature: the first feature it redefines (FeatureUtil.getRedefinedFeaturesWithComputedOf: owned
    * redefinitions, then computed ones). TO DO (phase 2 step 5): computed redefinitions. */
  def featureNamingFeature(r: Resolver, f: Z): Z = {
    for (x <- Derived.ownedRelationships(r, f) if Derived.isA(r, x, Cls.Redefinition)) {
      // owned redefinitions: those whose redefining feature is f (Feature_ownedRedefinition)
      if (r.refValue(x, Feat.Redefinition_redefiningFeature) == f) {
        val redefined = r.refValue(x, Feat.Redefinition_redefinedFeature)
        if (redefined >= 0) {
          return redefined
        }
      }
    }
    return -1
  }

  /** Feature_ownedReferenceSubsetting: the first owned subsetting that is a reference subsetting. */
  def ownedReferenceSubsetting(r: Resolver, f: Z): Z = {
    for (x <- Derived.ownedSpecializations(r, f) if Derived.isA(r, x, Cls.ReferenceSubsetting)) {
      return x
    }
    return -1
  }

  /** FeatureAdapter.getReferencedFeature: the owned reference subsetting's referenced feature. TO DO (phase 2 step
    * 5): else the implied one (computed implicit general types of kind ReferenceSubsetting). */
  def referencedFeatureOf(r: Resolver, f: Z): Z = {
    val rs = ownedReferenceSubsetting(r, f)
    return if (rs >= 0) r.refValue(rs, Feat.ReferenceSubsetting_referencedFeature) else -1
  }

  /** FeatureUtil.getEffectiveReferencedFeatureOf: the basic feature of the owned reference subsetting's referenced
    * feature, if of class kind; else the feature itself. */
  def effectiveReferencedFeatureOf(r: Resolver, f: Z, kind: Z): Z = {
    val rs = ownedReferenceSubsetting(r, f)
    if (rs >= 0) {
      val referenced = basicFeatureOf(r, r.refValue(rs, Feat.ReferenceSubsetting_referencedFeature))
      if (Derived.isA(r, referenced, kind)) {
        return referenced
      }
    }
    return f
  }

  /** FeatureUtil.getBasicFeatureOf (Feature_featureTarget): the last chaining feature, else the feature. */
  def basicFeatureOf(r: Resolver, f: Z): Z = {
    if (f < 0) {
      return -1
    }
    val chs = Derived.ownedFeatureChainings(r, f)
    return if (chs.isEmpty) f else r.refValue(chs(chs.size - 1), Feat.FeatureChaining_chainingFeature)
  }

  /** ConjugatedPortDefinition_originalPortDefinition: the owned port conjugator's original port definition. */
  def originalPortDefinition(r: Resolver, d: Z): Z = {
    for (x <- Derived.ownedRelationships(r, d) if Derived.isA(r, x, Cls.PortConjugation)) {
      return r.refValue(x, Feat.PortConjugation_originalPortDefinition)
    }
    return -1
  }
}
