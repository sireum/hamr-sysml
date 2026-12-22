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
 * ConjugatedPortDefinition_originalPortDefinition, Feature_ownedReferenceSubsetting, Feature_featureTarget,
 * AcceptActionUsage_payloadParameter, and the invocation delegates ActionUsage_inputParameter(s) and
 * TransitionUsage_triggerPayloadParameter), and
 * FeatureUtil.computeEffectiveName, computeEffectiveShortName, getEffectiveReferencedFeatureOf, getBasicFeatureOf,
 * FeatureAdapter.getReferencedFeature and UsageUtil.getOwningVariantMembershipFor, each (c) Model Driven Solutions,
 * Inc. Changed: an operation's delegate is chosen by a function over the class (the implementation classes'
 * single inheritance, along each class's first superclass); the caches are the resolver's.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, FeatureDirectionKind, Metamodel}

object Naming {

  /** The class among cs that an element's implementation class inherits an operation from: the nearest along the
    * class and its first superclasses (Java's single inheritance of the EMF implementation classes); -1 if none. */
  @pure def implementingClass(r: Resolver, g: Z, cs: ISZ[Z]): Z = {
    return implementingClassOf(r.md.classOf(g), cs)
  }

  /** The class among cs that the implementation class of class c0 inherits an operation from (implementingClass). */
  @pure def implementingClassOf(c0: Z, cs: ISZ[Z]): Z = {
    var c = c0
    while (c >= 0) {
      if (ops.ISZOps(cs).contains(c)) {
        return c
      }
      val supers = Metamodel.table.classes(c).supers
      c = if (supers.isEmpty) -1 else supers(0)
    }
    return -1
  }

  /** For each class, the class its effectiveName comes from (implementingClass among Feature and
    * ConjugatedPortDefinition). */
  val nameClasses: ISZ[Z] = for (c <- Metamodel.table.classes.indices) yield
    implementingClassOf(c, ISZ(Cls.Feature, Cls.ConjugatedPortDefinition))

  /** For each class, whether its effectiveShortName is a feature's (implementingClass among Feature). */
  val shortNameIsFeatures: ISZ[B] = for (c <- Metamodel.table.classes.indices) yield
    implementingClassOf(c, ISZ(Cls.Feature)) == Cls.Feature

  /** Element.effectiveName(), by the class's delegate. */
  def effectiveName(r: Resolver, g: Z): Option[String] = {
    // (LifeClass, whose name is "Life", is not a metamodel class here: nothing in the pilot 2026-10 creates one, only
    // its effectiveName delegate is left.)
    val c = nameClasses(r.md.classOf(g))
    if (c == Cls.Feature) {
      return computeEffectiveName(r = r, f = g, visited0 = HashSet.empty, isName = T)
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
    if (shortNameIsFeatures(r.md.classOf(g))) {
      return computeEffectiveName(r = r, f = g, visited0 = HashSet.empty, isName = F)
    }
    return Derived.str(r, g, Feat.Element_declaredShortName)
  }

  /** FeatureUtil.computeEffectiveName (isName) and computeEffectiveShortName: the declared one if a name or short
    * name is declared; else the naming feature's, cached (FeatureAdapter.storeEffectiveName). */
  def computeEffectiveName(r: Resolver, f: Z, visited0: HashSet[Z], isName: B): Option[String] = {
    if (f < 0) {
      return None() // a proxy has no name
    }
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
    if (namingFeature != -1 && !visited.contains(namingFeature)) {
      result = computeEffectiveName(r = r, f = namingFeature, visited0 = visited, isName = isName)
      result match {
        case Some(n) =>
          if (isName) {
            r.effectiveNames.put(f, n)
          } else {
            r.effectiveShortNames.put(f, n)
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
      // ReferenceUsage_namingFeature: a transition's second input parameter (TransitionUsage.inputParameter(2): of its
      // owned features that are in or inout) is named by the trigger's payload parameter
      // (TransitionUsage.triggerPayloadParameter: the first trigger action's AcceptActionUsage.payloadParameter, its
      // first parameter if a reference usage); none without a trigger action
      val typ = Derived.owningType(r, f)
      if (Derived.isA(r, typ, Cls.TransitionUsage)) {
        val inputs: ISZ[Z] = for (x <- Inheritance.ownedFeatures(r, typ)
                                  if Expressions.direction(r, x) == FeatureDirectionKind.IN ||
                                    Expressions.direction(r, x) == FeatureDirectionKind.INOUT) yield x
        if (inputs.size >= 2 && inputs(1) == f) {
          val triggers = Usages.triggerActions(r, typ)
          if (triggers.isEmpty) {
            return -1
          }
          val parameters = Inheritance.directedFeatureOf(r, triggers(0))
          return if (parameters.nonEmpty && Derived.isA(r, parameters(0), Cls.ReferenceUsage)) parameters(0) else -1
        }
      }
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

  /** Feature_namingFeature: the first feature it redefines (FeatureUtil.getRedefinedFeaturesWithComputedOf). */
  def featureNamingFeature(r: Resolver, f: Z): Z = {
    val rs = Redefinitions.redefinedFeaturesWithComputed(r, f)
    return if (rs.isEmpty) -1 else rs(0)
  }

  /** Feature_ownedReferenceSubsetting: the first owned subsetting that is a reference subsetting. */
  def ownedReferenceSubsetting(r: Resolver, f: Z): Z = {
    for (x <- Derived.ownedSpecializations(r, f) if Derived.isA(r, x, Cls.ReferenceSubsetting)) {
      return x
    }
    return -1
  }

  /** FeatureAdapter.getReferencedFeature: the owned reference subsetting's referenced feature, else the first
    * implied one (after the implicit general types are computed). */
  def referencedFeatureOf(r: Resolver, f: Z): Z = {
    val rs = ownedReferenceSubsetting(r, f)
    if (rs >= 0) {
      return r.refValue(rs, Feat.ReferenceSubsetting_referencedFeature)
    }
    Implied.computeImplicitGeneralTypes(r, f)
    val implied = Implied.implicitGeneralTypesOnly(r, f, Cls.ReferenceSubsetting)
    return if (implied.isEmpty) -1 else implied(0)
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
