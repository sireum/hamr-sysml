// #Sireum
/*****************************************************************************
 * SysML 2 Pilot Implementation
 * Copyright (c) 2019-2026 Model Driven Solutions, Inc.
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
 * KerML/SysML front end: the derived properties that name lookup reads, from org.omg.sysml.logic/.../delegate
 * (Relationship_owningRelatedElement, Element_owningRelationship, Element_owningMembership,
 * Element_owningNamespace, Membership_membershipOwningNamespace, Import_importOwningNamespace,
 * Namespace_ownedMembership, Namespace_ownedImport, Type_ownedSpecialization, Type_ownedConjugator,
 * OwningMembership_ownedMemberElement, OwningMembership_ownedMemberName, Element_name, Element_effectiveName,
 * Feature_owningType, FeatureChaining_featureChained, Feature_ownedFeatureChaining), each (c) Model Driven
 * Solutions, Inc., and from org.omg.sysml.logic/.../util/NamespaceUtil.java ((c) 2021-2025 Model Driven
 * Solutions, Inc.): getParentNamespaceOf, getExpressionNamespaceOf, getNonExpressionNamespaceFor. Changed: they read
 * HAMR's Model through a Resolver, which resolves references when they are read.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.{ClassTable, Value}
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, Metamodel, VisibilityKind}

/** The derived properties that lookup reads, as functions of the resolver and an element. -1 stands for null. */
object Derived {

  val t: ClassTable = Metamodel.table

  @pure def isA(r: Resolver, g: Z, c: Z): B = {
    return g >= 0 && t.isSubclass(r.md.classOf(g), c)
  }

  /** Element.ownedRelationship */
  @pure def ownedRelationships(r: Resolver, g: Z): ISZ[Z] = {
    return r.md.childrenOf(g, Feat.Element_ownedRelationship)
  }

  /** g's owned relationships of a class (or a subclass): computed from g's children alone, so cached with them
    * (Model.childDerived, under key -1 - c). */
  def ownedRelationshipsOf(r: Resolver, g: Z, c: Z): ISZ[Z] = {
    val key = -1 - c
    r.md.childDerived(g, key) match {
      case Some(xs) => return xs
      case _ =>
    }
    val xs: ISZ[Z] = for (x <- ownedRelationships(r, g) if isA(r, x, c)) yield x
    r.md.putChildDerived(g, key, xs)
    return xs
  }

  /** Relationship.ownedRelatedElement */
  @pure def ownedRelatedElements(r: Resolver, g: Z): ISZ[Z] = {
    return r.md.childrenOf(g, Feat.Relationship_ownedRelatedElement)
  }

  /** Relationship_owningRelatedElement: the element whose ownedRelationship g is. */
  @pure def owningRelatedElement(r: Resolver, g: Z): Z = {
    return if (r.md.containmentOf(g) == Feat.Element_ownedRelationship) r.md.containerOf(g) else -1
  }

  /** Element.owningRelationship: the relationship whose ownedRelatedElement g is. */
  @pure def owningRelationship(r: Resolver, g: Z): Z = {
    return if (r.md.containmentOf(g) == Feat.Relationship_ownedRelatedElement) r.md.containerOf(g) else -1
  }

  /** Element_owningMembership */
  @pure def owningMembership(r: Resolver, g: Z): Z = {
    val m = owningRelationship(r, g)
    return if (isA(r, m, Cls.OwningMembership)) m else -1
  }

  /** Membership_membershipOwningNamespace (and Import_importOwningNamespace): the owning related element, if a
    * namespace. */
  @pure def membershipOwningNamespace(r: Resolver, m: Z): Z = {
    val o = owningRelatedElement(r, m)
    return if (isA(r, o, Cls.Namespace)) o else -1
  }

  /** Element_owningNamespace: the owning membership's namespace. */
  @pure def owningNamespace(r: Resolver, g: Z): Z = {
    val m = owningMembership(r, g)
    return if (m < 0) -1 else membershipOwningNamespace(r, m)
  }

  /** Namespace.ownedMembership: the owned relationships that are memberships. */
  @pure def ownedMemberships(r: Resolver, ns: Z): ISZ[Z] = {
    return ownedRelationshipsOf(r, ns, Cls.Membership)
  }

  /** Namespace.ownedImport */
  @pure def ownedImports(r: Resolver, ns: Z): ISZ[Z] = {
    return ownedRelationshipsOf(r, ns, Cls.Import)
  }

  /** Type_ownedSpecialization: the owned specializations whose specific type is the type (reading specific can
    * resolve a reference). */
  def ownedSpecializations(r: Resolver, typ: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (x <- ownedRelationshipsOf(r, typ, Cls.Specialization)) {
      if (specificOf(r, x) == typ) {
        out = out :+ x
      }
    }
    return out
  }

  /** ownedSpecializations, and whether the specific type of every owned specialization resolved (one that did not
    * is left out, and may resolve when read again), each specific read once. */
  def ownedSpecializationsChecked(r: Resolver, typ: Z): (ISZ[Z], B) = {
    var out = ISZ[Z]()
    var resolved = T
    for (x <- ownedRelationshipsOf(r, typ, Cls.Specialization)) {
      val s = specificOf(r, x)
      if (s == typ) {
        out = out :+ x
      } else if (s < 0) {
        resolved = F
      }
    }
    return (out, resolved)
  }

  /** Specialization.specific: stored (resolved), or, where a derived feature redefines it (a reference subsetting's
    * referencingFeature, a cross subsetting's crossingFeature), the owning feature (Subsetting_owningFeature). */
  def specificOf(r: Resolver, spec: Z): Z = {
    if (t.storedFeature(r.md.classOf(spec), Feat.Specialization_specific) >= 0) {
      return r.refValue(spec, Feat.Specialization_specific)
    }
    val o = owningRelatedElement(r, spec)
    return if (isA(r, o, Cls.Feature)) o else -1
  }

  /** Type_ownedConjugator: the first owned conjugation. */
  @pure def ownedConjugator(r: Resolver, typ: Z): Z = {
    for (x <- ownedRelationshipsOf(r, typ, Cls.Conjugation)) {
      return x
    }
    return -1
  }

  /** OwningMembership_ownedMemberElement: the first owned related element. */
  @pure def ownedMemberElement(r: Resolver, m: Z): Z = {
    val rs = ownedRelatedElements(r, m)
    return if (rs.isEmpty) -1 else rs(0)
  }

  /** Membership.memberElement: the owned member element of an owning membership, else the reference (resolved). */
  def memberElement(r: Resolver, m: Z): Z = {
    if (isA(r, m, Cls.OwningMembership)) {
      return ownedMemberElement(r, m)
    }
    return r.refValue(m, Feat.Membership_memberElement)
  }

  @pure def str(r: Resolver, g: Z, f: Z): Option[String] = {
    val sf = t.storedFeature(r.md.classOf(g), f)
    if (sf < 0) {
      return None()
    }
    r.md.value(g, sf) match {
      case Some(v: Value.Str) => return Some(v.value)
      case _ => return None()
    }
  }

  /** Element_name: the effective name (Naming). */
  def name(r: Resolver, g: Z): Option[String] = {
    return Naming.effectiveName(r, g)
  }

  /** Element_shortName: the effective short name (Naming). */
  def shortName(r: Resolver, g: Z): Option[String] = {
    return Naming.effectiveShortName(r, g)
  }

  /** Membership.memberName: an owning membership's is its member element's name (OwningMembership_ownedMemberName). */
  def memberName(r: Resolver, m: Z): Option[String] = {
    if (isA(r, m, Cls.OwningMembership)) {
      val e = ownedMemberElement(r, m)
      return if (e < 0) None() else name(r, e)
    }
    return str(r, m, Feat.Membership_memberName)
  }

  def memberShortName(r: Resolver, m: Z): Option[String] = {
    if (isA(r, m, Cls.OwningMembership)) {
      val e = ownedMemberElement(r, m)
      return if (e < 0) None() else shortName(r, e)
    }
    return str(r, m, Feat.Membership_memberShortName)
  }

  /** A visibility (memberships and imports): the value written, else public (the metamodel's default). */
  @pure def visibility(r: Resolver, g: Z): Z = {
    val f: Z = if (isA(r, g, Cls.Import)) Feat.Import_visibility else Feat.Membership_visibility
    r.md.value(g, f) match {
      case Some(v: Value.Enum) => return v.literal
      case _ => return VisibilityKind.PUBLIC
    }
  }

  /** A boolean feature's value: the value written or set, else the class's default (phase 1's Initialization), else
    * false. */
  @pure def bool(r: Resolver, g: Z, f: Z): B = {
    val sf = t.storedFeature(r.md.classOf(g), f)
    if (sf < 0) {
      return F
    }
    r.md.value(g, sf) match {
      case Some(v: Value.Bool) => return v.value
      case _ =>
    }
    org.sireum.hamr.sysml.pilot.build.Initialization.default(r.md.classOf(g), sf) match {
      case Some(v: Value.Bool) => return v.value
      case _ => return F
    }
  }

  /** NamespaceUtil.getParentNamespaceOf: the nearest container that is a namespace. */
  @pure def parentNamespaceOf(r: Resolver, g: Z): Z = {
    var c: Z = if (g < 0) -1 else r.md.containerOf(g)
    while (c >= 0 && !isA(r, c, Cls.Namespace)) {
      c = r.md.containerOf(c)
    }
    return c
  }

  /** NamespaceUtil.getExpressionNamespaceOf */
  @pure def expressionNamespaceOf(r: Resolver, element: Z): Z = {
    val ns = parentNamespaceOf(r, element)
    val owningNs = owningNamespace(r, ns)
    val e: Z = if (!isA(r, element, Cls.Relationship)) owningMembership(r, element) else element
    return if (isA(r, e, Cls.FeatureValue) && isA(r, owningNs, Cls.InstantiationExpression)) owningNs else ns
  }

  /** NamespaceUtil.getNonExpressionNamespaceFor */
  @pure def nonExpressionNamespaceFor(r: Resolver, element0: Z): Z = {
    if (element0 < 0) {
      return -1
    }
    var element = element0
    var ns = expressionNamespaceOf(r, element)
    while (isA(r, element, Cls.FeatureValue) || isA(r, ns, Cls.InstantiationExpression) ||
      isA(r, ns, Cls.FeatureReferenceExpression)) {
      element = owningMembership(r, ns)
      ns = expressionNamespaceOf(r, element)
    }
    return ns
  }

  /** Feature_owningType: the owning feature membership's type. */
  @pure def owningType(r: Resolver, feature: Z): Z = {
    val m = owningRelationship(r, feature)
    if (!isA(r, m, Cls.FeatureMembership)) {
      return -1
    }
    val o = owningRelatedElement(r, m)
    return if (isA(r, o, Cls.Type)) o else -1
  }

  /** FeatureChaining_featureChained: the feature that owns the chaining. */
  @pure def featureChained(r: Resolver, ch: Z): Z = {
    val o = owningRelatedElement(r, ch)
    return if (isA(r, o, Cls.Feature)) o else -1
  }

  /** The class a membership's owned member feature must have (FeatureMembership_ownedMemberFeature and the
    * delegates of the features that redefine it, such as ParameterMembership's ownedMemberParameter). */
  @pure def memberFeatureClass(r: Resolver, membership: Z): Z = {
    return memberFeatureClasses(r.md.classOf(membership))
  }

  /** memberFeatureClassOf for each class. */
  val memberFeatureClasses: ISZ[Z] = for (c <- t.classes.indices) yield memberFeatureClassOf(c)

  /** The class of the member feature of a membership of class c (memberFeatureClass). */
  @pure def memberFeatureClassOf(c: Z): Z = {
    if (t.isSubclass(c, Cls.ActorMembership) || t.isSubclass(c, Cls.StakeholderMembership)) {
      return Cls.PartUsage
    } else if (t.isSubclass(c, Cls.SubjectMembership)) {
      return Cls.Usage
    } else if (t.isSubclass(c, Cls.ObjectiveMembership)) {
      return Cls.RequirementUsage
    } else if (t.isSubclass(c, Cls.RequirementConstraintMembership)) {
      return Cls.ConstraintUsage
    } else if (t.isSubclass(c, Cls.ResultExpressionMembership)) {
      return Cls.Expression
    } else if (t.isSubclass(c, Cls.StateSubactionMembership)) {
      return Cls.ActionUsage
    } else if (t.isSubclass(c, Cls.TransitionFeatureMembership)) {
      return Cls.Step
    } else if (t.isSubclass(c, Cls.ViewRenderingMembership)) {
      return Cls.RenderingUsage
    } else {
      return Cls.Feature
    }
  }

  /** FeatureMembership.ownedMemberFeature: the first owned related element, if of the membership's member class. */
  @pure def ownedMemberFeature(r: Resolver, membership: Z): Z = {
    val rs = ownedRelatedElements(r, membership)
    return if (rs.nonEmpty && isA(r, rs(0), memberFeatureClass(r, membership))) rs(0) else -1
  }

  /** Feature.ownedFeatureChaining */
  @pure def ownedFeatureChainings(r: Resolver, f: Z): ISZ[Z] = {
    return ownedRelationshipsOf(r, f, Cls.FeatureChaining)
  }
}
