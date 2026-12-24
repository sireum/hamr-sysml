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
 * KerML/SysML front end: from org.omg.sysml.logic/.../adapter: ElementAdapterFactory (which adapter an element
 * gets), and TypeAdapter's, ClassifierAdapter's and FeatureAdapter's implicit general types
 * (computeImplicitGeneralTypes, addDefaultGeneralType, addImplicitGeneralType, getImplicitGeneralTypes,
 * getImplicitGeneralTypesOnly, getImplicitGeneralTypeKinds, isImplicitSpecializationFor, getSpecializationEClass,
 * getDefaultSupertype, getBaseTypes, addParticipantSubsetting, hasStructureType, hasClassType, hasDataType,
 * isSubobject, isSuboccurrence, isPortion, isAssociationEnd); from .../util: ImplicitGeneralizationMap.get,
 * SysMLLibraryUtil.getLibraryType and getLibraryElement, with org.omg.kerml.xtext/.../library/KerMLLibraryProvider
 * .getElement; each (c) Model Driven Solutions, Inc. (and 2026 Obeo). Changed: an adapter's state is the
 * resolver's (ImpliedState), and its virtual methods are functions that choose the override along the adapter
 * classes' hierarchy (Metamodel.adapterParents).
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.{ClassTable, Value}
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, Metamodel, PortionKind, StateSubactionKind, TransitionFeatureKind}

/** The state of a type's adapter that implicit general types keep: the general types by kind (a specialization
  * class; in the order kinds were first added), and its flags: whether they are computed
  * (isComputeImplicitGeneralTypes, inverted), whether more can be added (isAddImplicitGeneralTypes), and whether a
  * feature's redefinitions are to be computed (isComputeRedefinitions). */
@datatype class ImpliedState(val kinds: ISZ[Z], val generals: ISZ[ISZ[Z]], val computed: B, val addAllowed: B,
                             val computeRedefinitions: B)

object Adapters {

  val t: ClassTable = Metamodel.table

  /** ElementAdapterFactory: the adapter class (by its metaclass) for each class: the first of the EMF switch's cases
    * for the class that the factory has. */
  val adapterClassOf: ISZ[Z] = for (c <- t.classes.indices) yield firstCase(c)

  @pure def firstCase(c: Z): Z = {
    for (x <- Metamodel.switchOrder(c) if ops.ISZOps(Metamodel.adapterCases).contains(x)) {
      return x
    }
    return -1
  }

  /** The parent of each adapter class (by its metaclass; -1: none or not an adapter class), from
    * Metamodel.adapterParents. */
  val adapterParent: ISZ[Z] = {
    val ps = MSZ.create(t.classes.size, -1)
    for (p <- Metamodel.adapterParents) {
      ps(p._1) = p._2
    }
    ps.toIS
  }

  /** The override of a virtual method that applies to element g: the first adapter class, from g's own up the
    * adapter classes' hierarchy, among those that override it (cs); -1 if none. */
  @pure def overriding(r: Resolver, g: Z, cs: ISZ[Z]): Z = {
    return overridingFrom(adapterClassOf(r.md.classOf(g)), cs)
  }

  /** The first adapter class among cs from adapter class from up its hierarchy; -1 if none. */
  @pure def overridingFrom(from: Z, cs: ISZ[Z]): Z = {
    var a = from
    while (a >= 0) {
      if (ops.ISZOps(cs).contains(a)) {
        return a
      }
      a = adapterParent(a)
    }
    return -1
  }

  /** The parent of adapter class a (-1: none), where a super call goes. */
  @pure def parentOf(a: Z): Z = {
    return if (a >= 0) adapterParent(a) else -1
  }

  /** Whether g's adapter is an instance of adapter class a: a is g's adapter class or above it (adapterIsTable). */
  @pure def adapterIs(r: Resolver, g: Z, a: Z): B = {
    return adapterIsTable(r.md.classOf(g) * t.classes.size + a)
  }

  /** For class c and adapter class a, at c * (the number of classes) + a: whether the adapter of an element of
    * class c is an instance of a. */
  val adapterIsTable: ISZ[B] = {
    val n = t.classes.size
    val table = MSZ.create(n * n, F)
    for (c <- 0 until n) {
      var x = adapterClassOf(c)
      while (x >= 0) {
        table(c * n + x) = T
        x = adapterParent(x)
      }
    }
    table.toIS
  }

  val defaultSupertypes: HashMap[(Z, String), String] = {
    var m = HashMap.empty[(Z, String), String]
    for (e <- Metamodel.implicitGeneralizations) {
      m = m + (e._1, e._2) ~> e._3
    }
    m
  }

  /** ImplicitGeneralizationMap.get: the default supertype's qualified name for a class and kind, along the class's
    * implementation class's superclasses (its first superclasses). */
  @pure def defaultSupertypeFor(c0: Z, kind: String): Option[String] = {
    var c = c0
    while (c >= 0) {
      defaultSupertypes.get((c, kind)) match {
        case Some(n) => return Some(n)
        case _ =>
      }
      val supers = t.classes(c).supers
      c = if (supers.isEmpty) -1 else supers(0)
    }
    return None()
  }
}

object Implied {

  val t: ClassTable = Metamodel.table

  val initial: ImpliedState = ImpliedState(kinds = ISZ(), generals = ISZ(), computed = F, addAllowed = T,
    computeRedefinitions = T)

  @pure def state(r: Resolver, g: Z): ImpliedState = {
    return r.implied.get(g).getOrElse(initial)
  }

  /** Sets g's implied state: a change to g's stamp (Model.stamps), which what is computed from it is kept by. */
  def setState(r: Resolver, g: Z, s: ImpliedState): Unit = {
    r.implied.put(g, s)
    r.md.touch(g)
  }

  // ---------------------------------------------------------------- library types

  /** SysMLLibraryUtil.getLibraryType: the first of the names that names a type in the library
    * (KerMLLibraryProvider.getElement: the first exported element with that qualified name, in the resource set's
    * order); -1 if none. */
  def libraryType(r: Resolver, names: ISZ[String]): Z = {
    var i: Z = 0
    while (i < names.size) {
      val e = r.exportedByName(names(i))
      if (Derived.isA(r, e, Cls.Type)) {
        return e
      }
      i = i + 1
    }
    return -1
  }

  /** The index of kind in kinds, or kinds.size (ISZOps.indexOf, by a while loop: a return from a for loop's body is
    * an exception on the JVM). */
  @pure def kindIndex(kinds: ISZ[Z], kind: Z): Z = {
    var i: Z = 0
    while (i < kinds.size) {
      if (kinds(i) == kind) {
        return i
      }
      i = i + 1
    }
    return i
  }

  // ---------------------------------------------------------------- TypeAdapter's implicit general types

  /** TypeAdapter.addImplicitGeneralType */
  def addImplicitGeneralType(r: Resolver, g: Z, kind: Z, general: Z): Unit = {
    val s = state(r, g)
    if (s.addAllowed && general >= 0 && general != g && !isImplicitSpecializationFor(r = r, g = g, kind = kind,
      general = general)) {
      val k = kindIndex(s.kinds, kind)
      if (k < s.kinds.size) {
        setState(r, g, s(generals = s.generals(k ~> (s.generals(k) :+ general))))
      } else {
        setState(r, g, s(kinds = s.kinds :+ kind, generals = s.generals :+ ISZ(general)))
      }
      // (the pilot also attaches a created general type to g as its VirtualContainer, which only library lookup
      // reads; the port's library lookup does not need it: the design doc, phase 2 step 5)
    }
  }

  /** TypeAdapter.removeImplicitGeneralType */
  def removeImplicitGeneralType(r: Resolver, g: Z, kind: Z): Unit = {
    val s = state(r, g)
    val k = kindIndex(s.kinds, kind)
    if (k < s.kinds.size) {
      setState(r, g, s(kinds = ops.ISZOps(s.kinds).slice(0, k) ++ ops.ISZOps(s.kinds).slice(k + 1, s.kinds.size),
        generals = ops.ISZOps(s.generals).slice(0, k) ++ ops.ISZOps(s.generals).slice(k + 1, s.generals.size)))
    }
  }

  /** TypeAdapter.isImplicitSpecializationFor: an equivalent general type is already implied for the kind. */
  def isImplicitSpecializationFor(r: Resolver, g: Z, kind: Z, general: Z): B = {
    return ops.ISZOps(implicitGeneralTypesOnly(r, g, kind)).exists((x: Z) => areEquivalentImplicitGeneralTypes(r, x, general))
  }

  /** TypeAdapter.areEquivalentImplicitGeneralTypes: the same type, or two features with the same non-empty sequence
    * of chaining features (feature chains created independently). */
  def areEquivalentImplicitGeneralTypes(r: Resolver, first: Z, second: Z): B = {
    if (first == second) {
      return T
    }
    if (first >= 0 && second >= 0 && Derived.isA(r, first, Cls.Feature) && Derived.isA(r, second, Cls.Feature)) {
      val a = Usages.chainingFeaturesOf(r, first)
      return a.nonEmpty && a == Usages.chainingFeaturesOf(r, second)
    }
    return F
  }

  /** TypeAdapter.isImplicitSpecializationDeclaredFor */
  @pure def isImplicitSpecializationDeclaredFor(r: Resolver, g: Z, kind: Z): B = {
    return ops.ISZOps(state(r, g).kinds).contains(kind)
  }

  /** TypeAdapter.getImplicitGeneralTypesOnly: those of exactly this kind (not computed here). */
  @pure def implicitGeneralTypesOnly(r: Resolver, g: Z, kind: Z): ISZ[Z] = {
    val s = state(r, g)
    val k = kindIndex(s.kinds, kind)
    return if (k < s.kinds.size) s.generals(k) else ISZ()
  }

  /** TypeAdapter.getImplicitGeneralTypeKinds: the kinds, by EMF classifier id. */
  @pure def kindsSorted(r: Resolver, g: Z): ISZ[Z] = {
    return ops.ISZOps(state(r, g).kinds).sortWith((a: Z, b: Z) => Metamodel.classifierId(a) < Metamodel.classifierId(b))
  }

  /** TypeAdapter.getImplicitGeneralTypes(eClass): those of the kinds that are kind or a subclass of it, by kind
    * (not computed here). */
  @pure def implicitGeneralTypesOfKind(r: Resolver, g: Z, kind: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (k <- kindsSorted(r, g) if t.isSubclass(k, kind)) {
      out = out ++ implicitGeneralTypesOnly(r, g, k)
    }
    return out
  }

  /** TypeAdapter.getImplicitGeneralTypes (TypeUtil.getImplicitGeneralTypesFor): computed, then all of them by kind. */
  def implicitGeneralTypes(r: Resolver, g: Z): ISZ[Z] = {
    computeImplicitGeneralTypes(r, g)
    var out = ISZ[Z]()
    for (k <- kindsSorted(r, g)) {
      out = out ++ implicitGeneralTypesOnly(r, g, k)
    }
    return out
  }

  /** computeImplicitGeneralTypes, by the adapter's override: AcceptActionUsageAdapter's, FlowEndAdapter's,
    * SendActionUsageAdapter's and TerminateActionUsageAdapter's only compute their redefinitions (the actions' add
    * their default general types first); TriggerInvocationExpressionAdapter's adds its kind's function first;
    * OperatorExpressionAdapter's adds the operator's function; SatisfyRequirementUsageAdapter's adds a satisfied
    * viewpoint's subsetting first; ConstraintUsageAdapter's adds its requirement constraint subsetting first
    * (addRequirementConstraintSubsetting), and its checked constraint and performance kinds after; FeatureAdapter computes its redefinitions first. */
  def computeImplicitGeneralTypes(r: Resolver, g: Z): Unit = {
    if (Adapters.adapterIs(r, g, Cls.AcceptActionUsage) || Adapters.adapterIs(r, g, Cls.FlowEnd) ||
      Adapters.adapterIs(r, g, Cls.SendActionUsage) || Adapters.adapterIs(r, g, Cls.TerminateActionUsage)) {
      addComputedRedefinitions(r, g, -1)
      return
    }
    if (Adapters.adapterIs(r, g, Cls.TriggerInvocationExpression)) {
      // TriggerInvocationExpressionAdapter: typed by the library function for its kind (when, at, after), first
      Inheritance.enumName(ISZ("when", "at", "after"), Inheritance.enumLiteral(r, g, Feat.TriggerInvocationExpression_kind)) match {
        case Some(kind) =>
          addDefaultGeneralTypeNamed(r = r, g = g, kind = Cls.FeatureTyping,
            name = Adapters.defaultSupertypeFor(r.md.classOf(g), kind))
        case _ =>
      }
    }
    if (Adapters.adapterIs(r, g, Cls.OperatorExpression)) {
      // OperatorExpressionAdapter: typed by the operator's library function
      operator(r, g) match {
        case Some(op) => addImplicitGeneralType(r = r, g = g, kind = Cls.FeatureTyping,
          general = libraryType(r, operatorQualifiedNames(op)))
        case _ =>
      }
    }
    if (Adapters.adapterIs(r, g, Cls.SatisfyRequirementUsage)) {
      addSatisfiedViewpointSubsetting(r, g)
    }
    val constraint = Adapters.adapterIs(r, g, Cls.ConstraintUsage)
    if (constraint) {
      addRequirementConstraintSubsetting(r, g)
    }
    if (Adapters.adapterIs(r, g, Cls.Feature)) {
      addComputedRedefinitions(r, g, -1)
    }
    typeComputeImplicitGeneralTypes(r, g)
    if (constraint) {
      // ConstraintUsageAdapter: then a checked constraint's and the performance kinds that apply
      val o = Derived.owningType(r, g)
      if (Derived.bool(r, g, Feat.Feature_isComposite) && (Derived.isA(r, o, Cls.ItemDefinition) || Derived.isA(r, o, Cls.ItemUsage))) {
        addDefaultGeneralTypeOfKind(r, g, "checkedConstraint")
      }
      if (isStructureOwnedComposite(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "ownedPerformance")
      }
      if (isBehaviorOwnedComposite(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "subperformance")
      }
      if (isBehaviorOwned(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "enclosedPerformance")
      }
    }
  }

  /** addRequirementConstraintSubsetting, by the adapter's override. ConcernUsageAdapter's: a framed concern subsets
    * the library feature for its class's "concern" kind (UsageAdapter.addSubsetting). RequirementUsageAdapter's: a
    * verified requirement (UsageUtil.isVerifiedRequirement: owned through a requirement verification membership of an
    * objective of a verification case definition or usage) gets the default for "verification". Else
    * ConstraintUsageAdapter's: a constraint owned through a requirement constraint membership gets the default for
    * its kind. */
  def addRequirementConstraintSubsetting(r: Resolver, g: Z): Unit = {
    val m = Derived.owningRelationship(r, g)
    if (Adapters.adapterIs(r, g, Cls.ConcernUsage) && Derived.isA(r, m, Cls.FramedConcernMembership)) {
      Adapters.defaultSupertypeFor(r.md.classOf(g), "concern") match {
        case Some(n) =>
          val feature = libraryType(r, ISZ(n))
          if (Derived.isA(r, feature, Cls.Feature)) {
            addImplicitGeneralType(r = r, g = g, kind = Cls.Subsetting, general = feature)
          }
        case _ =>
      }
      return
    }
    if (Adapters.adapterIs(r, g, Cls.RequirementUsage) && Derived.isA(r, m, Cls.RequirementVerificationMembership)) {
      val owningType = Derived.owningType(r, g)
      if (Derived.isA(r, owningType, Cls.RequirementUsage) &&
        Derived.isA(r, Derived.owningMembership(r, owningType), Cls.ObjectiveMembership)) {
        val caseType = Derived.owningType(r, owningType)
        if (Derived.isA(r, caseType, Cls.VerificationCaseDefinition) || Derived.isA(r, caseType, Cls.VerificationCaseUsage)) {
          addDefaultGeneralTypeOfKind(r, g, "verification")
          return
        }
      }
    }
    if (Derived.isA(r, m, Cls.RequirementConstraintMembership)) {
      Inheritance.enumName(ISZ("assumption", "requirement"),
        Inheritance.enumLiteral(r, m, Feat.RequirementConstraintMembership_kind)) match {
        case Some(kind) => addDefaultGeneralTypeOfKind(r, g, kind)
        case _ =>
      }
    }
  }

  /** SatisfyRequirementUsageAdapter.addSatisfiedViewpointSubsetting: in a view definition or usage, without a
    * subject parameter with a feature value (UsageUtil.getSatisfyingFeatureValueOf), a satisfied requirement
    * (SatisfyRequirementUsage.satisfiedRequirement: the effective referenced requirement) that is a viewpoint
    * subsets the library feature for its class's "satisfied" kind (UsageAdapter.addSubsetting). */
  def addSatisfiedViewpointSubsetting(r: Resolver, g: Z): Unit = {
    val owningType = Derived.owningType(r, g)
    if (!(Derived.isA(r, owningType, Cls.ViewDefinition) || Derived.isA(r, owningType, Cls.ViewUsage))) {
      return
    }
    val subject = Connectors.ownedFeatureByMembership(r, g, Cls.SubjectMembership)
    if (subject >= 0 && Expressions.valuationFor(r, subject) >= 0) {
      return
    }
    val satisfied = Naming.effectiveReferencedFeatureOf(r, g, Cls.RequirementUsage)
    if (Derived.isA(r, satisfied, Cls.ViewpointUsage)) {
      Adapters.defaultSupertypeFor(r.md.classOf(satisfied), "satisfied") match {
        case Some(n) =>
          val feature = libraryType(r, ISZ(n))
          if (Derived.isA(r, feature, Cls.Feature)) {
            addImplicitGeneralType(r = r, g = g, kind = Cls.Subsetting, general = feature)
          }
        case _ =>
      }
    }
  }

  /** Whether computeImplicitGeneralTypes(g) would do nothing (no change, nothing read that may resolve), and so
    * would not until g's implied state changes: g's default general types computed, not an adapter whose
    * computeImplicitGeneralTypes adds or computes something on every call, and, for a feature, its redefinitions
    * computed (FeatureAdapter.addComputedRedefinitions then only reads values). */
  def isSettled(r: Resolver, g: Z): B = {
    val s = state(r, g)
    return s.computed && !(Adapters.adapterIs(r, g, Cls.AcceptActionUsage) || Adapters.adapterIs(r, g, Cls.FlowEnd) ||
      Adapters.adapterIs(r, g, Cls.SendActionUsage) || Adapters.adapterIs(r, g, Cls.TerminateActionUsage) ||
      Adapters.adapterIs(r, g, Cls.TriggerInvocationExpression) || Adapters.adapterIs(r, g, Cls.OperatorExpression) ||
      Adapters.adapterIs(r, g, Cls.SatisfyRequirementUsage) || Adapters.adapterIs(r, g, Cls.ConstraintUsage) ||
      (Adapters.adapterIs(r, g, Cls.Feature) && s.computeRedefinitions))
  }

  /** TypeAdapter.computeImplicitGeneralTypes: once, unless the type is conjugated. */
  def typeComputeImplicitGeneralTypes(r: Resolver, g: Z): Unit = {
    if (!state(r, g).computed && Derived.ownedConjugator(r, g) < 0) {
      addDefaultGeneralType(r, g)
      setState(r, g, state(r, g)(computed = T))
    }
  }

  /** The adapter classes that override addDefaultGeneralType. */
  val addDefaultOverrides: ISZ[Z] = ISZ(Cls.AcceptActionUsage, Cls.ActionUsage, Cls.ConcernUsage, Cls.ConnectionUsage,
    Cls.ExhibitStateUsage, Cls.Expression, Cls.Feature, Cls.Flow, Cls.FlowUsage, Cls.IfActionUsage,
    Cls.IncludeUseCaseUsage, Cls.InvocationExpression, Cls.OccurrenceDefinition, Cls.OccurrenceUsage,
    Cls.PerformActionUsage, Cls.PortUsage, Cls.ReferenceUsage, Cls.RenderingUsage, Cls.SuccessionAsUsage, Cls.Usage,
    Cls.ViewUsage)

  /** addDefaultGeneralType, by the adapter's override. */
  def addDefaultGeneralType(r: Resolver, g: Z): Unit = {
    addDefaultGeneralTypeFrom(r, g, Adapters.adapterClassOf(r.md.classOf(g)))
  }

  /** addDefaultGeneralType as the first override from adapter class from up (a super call starts at the overriding
    * class's parent; TypeAdapter's at the top). */
  def addDefaultGeneralTypeFrom(r: Resolver, g: Z, from: Z): Unit = {
    val a = Adapters.overridingFrom(from, addDefaultOverrides)
    val up = Adapters.parentOf(a)
    val o = Derived.owningType(r, g)
    if (a == Cls.AcceptActionUsage) {
      // a transition's trigger action redefines TransitionAction::accepter instead
      val m = Derived.owningRelationship(r, g)
      val isTrigger = Derived.isA(r, m, Cls.TransitionFeatureMembership) &&
        Inheritance.enumLiteral(r, m, Feat.TransitionFeatureMembership_kind) == TransitionFeatureKind.TRIGGER
      if (!isTrigger) {
        addDefaultGeneralTypeFrom(r, g, up)
      }
    } else if (a == Cls.ActionUsage) {
      addDefaultGeneralTypeFrom(r, g, up)
      subactionType(r, g) match {
        case Some(kind) => addDefaultGeneralTypeOfKind(r, g, kind)
        case _ =>
      }
      // from StepAdapter
      addPerformanceKind(r, g)
    } else if (a == Cls.ConcernUsage) {
      addDefaultGeneralTypeFrom(r, g, up)
      val sub = Derived.bool(r, g, Feat.Feature_isComposite) &&
        (Derived.isA(r, o, Cls.RequirementDefinition) || Derived.isA(r, o, Cls.RequirementUsage)) &&
        !Derived.isA(r, Derived.owningRelationship(r, g), Cls.RequirementConstraintMembership)
      if (sub) {
        addDefaultGeneralTypeOfKind(r, g, "subrequirement")
      }
    } else if (a == Cls.ConnectionUsage || a == Cls.RenderingUsage || a == Cls.ViewUsage) {
      addDefaultGeneralTypeFrom(r, g, up)
      if (isSubitem(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "subpart")
      }
    } else if (a == Cls.ExhibitStateUsage || a == Cls.IncludeUseCaseUsage || a == Cls.PerformActionUsage) {
      addDefaultGeneralTypeFrom(r, g, up)
      // ActionUsageAdapter.isPerformedAction
      if (Derived.isA(r, o, Cls.PartDefinition) || Derived.isA(r, o, Cls.PartUsage)) {
        addDefaultGeneralTypeOfKind(r, g, "performedAction")
      }
    } else if (a == Cls.Flow) {
      addDefaultGeneralTypeFrom(r, g, up)
      if (isStructureOwnedComposite(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "ownedPerformance")
      }
      if (isBehaviorOwnedComposite(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "subperformance")
      }
      if (isBehaviorOwned(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "enclosedPerformance")
      }
    } else if (a == Cls.FlowUsage) {
      addDefaultGeneralTypeFrom(r, g, up)
      if (isSuboccurrence(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "suboccurrence")
      }
      addPortionKind(r, g)
      if (isActionOwnedComposite(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "subaction")
      } else if (isPartOwnedComposite(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "ownedAction")
      }
      addPerformanceKind(r, g)
    } else if (a == Cls.IfActionUsage) {
      addDefaultGeneralTypeFrom(r, g, up)
      // isIfThenElse: an else action (the third owned parameter, an action usage)
      val ps = Inheritance.ownedParametersOf(r, g)
      if (ps.size > 2 && Derived.isA(r, ps(2), Cls.ActionUsage)) {
        addDefaultGeneralTypeOfKind(r, g, "ifThenElse")
      }
    } else if (a == Cls.OccurrenceDefinition) {
      addDefaultGeneralTypeFrom(r, g, up)
      if (Derived.bool(r, g, Feat.OccurrenceDefinition_isIndividual)) {
        addDefaultGeneralTypeOfKind(r, g, "life")
      }
    } else if (a == Cls.OccurrenceUsage) {
      addDefaultGeneralTypeFrom(r, g, up)
      if (hasDataType(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "dataValue")
      }
      if (hasStructureType(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, if (isSubobject(r, g)) "subobject" else "object")
      } else if (isSuboccurrence(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "suboccurrence")
      }
      addPortionKind(r, g)
    } else if (a == Cls.PortUsage) {
      addDefaultGeneralTypeFrom(r, g, up)
      if (isStructureOwnedComposite(r, g)) {
        addDefaultGeneralTypeOfKind(r, g, "subobject")
      }
    } else if (a == Cls.ReferenceUsage) {
      if (referenceUsageAddDefaultGeneralType(r, g)) {
        addDefaultGeneralTypeFrom(r, g, up)
      }
    } else if (a == Cls.SuccessionAsUsage) {
      addDefaultGeneralTypeFrom(r, g, up)
      addDecisionMergeSpecializations(r, g)
    } else if (a == Cls.Usage) {
      usageAddVariationTyping(r, g)
      addDefaultGeneralTypeFrom(r, g, up)
    } else if (a == Cls.InvocationExpression) {
      // InvocationExpressionAdapter: as an expression, then specialized by what it instantiates
      addDefaultGeneralTypeFrom(r, g, up)
      val it = instantiatedType(r, g)
      if (it >= 0) {
        val kind: Z = if (Derived.isA(r, it, Cls.Feature)) Cls.Subsetting else Cls.FeatureTyping
        addImplicitGeneralType(r = r, g = g, kind = kind, general = it)
      }
    } else if (a == Cls.Expression) {
      expressionAddDefaultGeneralType(r, g)
    } else if (a == Cls.Feature) {
      featureAddDefaultGeneralType(r, g)
    } else {
      typeAddDefaultGeneralType(r, g)
    }
  }

  val subactionTypeOverrides: ISZ[Z] = ISZ(Cls.AnalysisCaseUsage, Cls.CalculationUsage, Cls.CaseUsage, Cls.StateUsage,
    Cls.UseCaseUsage, Cls.VerificationCaseUsage, Cls.ActionUsage)

  /** getSubactionType, by the adapter's override. */
  def subactionType(r: Resolver, g: Z): Option[String] = {
    return subactionTypeFrom(r, g, Adapters.adapterClassOf(r.md.classOf(g)))
  }

  /** getSubactionType as the first override from adapter class from up: a composite owned by a definition or usage
    * of its own kind is a subAnalysisCase, subcalculation, subcase, subUseCase (an included use case composite or
    * not: IncludeUseCaseUsageAdapter.isSubUseCase) or subVerificationCase; StateUsageAdapter's: an exclusive state, or a substate, of a state definition or usage
    * that is not or is parallel; each else as its parent; ActionUsageAdapter's: an action owned composite is a
    * subaction, a part owned composite an owned action. */
  def subactionTypeFrom(r: Resolver, g: Z, from: Z): Option[String] = {
    val a = Adapters.overridingFrom(from, subactionTypeOverrides)
    val o = Derived.owningType(r, g)
    val composite = Derived.bool(r, g, Feat.Feature_isComposite)
    val up = Adapters.parentOf(a)
    if (a == Cls.AnalysisCaseUsage) {
      return if (composite && (Derived.isA(r, o, Cls.AnalysisCaseDefinition) || Derived.isA(r, o, Cls.AnalysisCaseUsage)))
        Some("subAnalysisCase") else subactionTypeFrom(r, g, up)
    } else if (a == Cls.CalculationUsage) {
      return if (composite && (Derived.isA(r, o, Cls.CalculationDefinition) || Derived.isA(r, o, Cls.CalculationUsage)))
        Some("subcalculation") else subactionTypeFrom(r, g, up)
    } else if (a == Cls.CaseUsage) {
      return if (composite && (Derived.isA(r, o, Cls.CaseDefinition) || Derived.isA(r, o, Cls.CaseUsage)))
        Some("subcase") else subactionTypeFrom(r, g, up)
    } else if (a == Cls.UseCaseUsage) {
      // isSubUseCase: IncludeUseCaseUsageAdapter's needs no composite
      val sub = (composite || Adapters.adapterIs(r, g, Cls.IncludeUseCaseUsage)) &&
        (Derived.isA(r, o, Cls.UseCaseDefinition) || Derived.isA(r, o, Cls.UseCaseUsage))
      return if (sub) Some("subUseCase") else subactionTypeFrom(r, g, up)
    } else if (a == Cls.VerificationCaseUsage) {
      return if (composite && (Derived.isA(r, o, Cls.VerificationCaseDefinition) || Derived.isA(r, o, Cls.VerificationCaseUsage)))
        Some("subVerificationCase") else subactionTypeFrom(r, g, up)
    } else if (a == Cls.StateUsage) {
      return if (isSubstateUsage(r, g, F)) Some("exclusiveState")
        else if (isSubstateUsage(r, g, T)) Some("substate")
        else subactionTypeFrom(r, g, up)
    } else if (a == Cls.ActionUsage) {
      return if (isActionOwnedComposite(r, g)) Some("subaction")
        else if (isPartOwnedComposite(r, g)) Some("ownedAction")
        else None()
    }
    return None()
  }

  /** StateUsage.isSubstateUsage: composite, owned by a state definition or usage whose isParallel is the given one,
    * and not through a state subaction membership. */
  def isSubstateUsage(r: Resolver, s: Z, isParallel: B): B = {
    val o = Derived.owningType(r, s)
    val parallelOk = (Derived.isA(r, o, Cls.StateDefinition) && Derived.bool(r, o, Feat.StateDefinition_isParallel) == isParallel) ||
      (Derived.isA(r, o, Cls.StateUsage) && Derived.bool(r, o, Feat.StateUsage_isParallel) == isParallel)
    return Derived.bool(r, s, Feat.Feature_isComposite) && o >= 0 && parallelOk &&
      !Derived.isA(r, Derived.owningRelationship(r, s), Cls.StateSubactionMembership)
  }

  /** StepAdapter's performance kinds, as ActionUsageAdapter and FlowUsageAdapter add them: the first that applies. */
  def addPerformanceKind(r: Resolver, g: Z): Unit = {
    if (isStructureOwnedComposite(r, g)) {
      addDefaultGeneralTypeOfKind(r, g, "ownedPerformance")
    } else if (isBehaviorOwnedComposite(r, g)) {
      addDefaultGeneralTypeOfKind(r, g, "subperformance")
    } else if (isBehaviorOwned(r, g)) {
      addDefaultGeneralTypeOfKind(r, g, "enclosedPerformance")
    }
  }

  /** OccurrenceUsageAdapter's (and FlowUsageAdapter's) portion kinds: snapshot or timeslice. */
  def addPortionKind(r: Resolver, g: Z): Unit = {
    val k = Inheritance.enumLiteral(r, g, Feat.OccurrenceUsage_portionKind)
    if (k == PortionKind.SNAPSHOT) {
      addDefaultGeneralTypeOfKind(r, g, "snapshot")
    } else if (k == PortionKind.TIMESLICE) {
      addDefaultGeneralTypeOfKind(r, g, "timeslice")
    }
  }

  /** SuccessionAsUsageAdapter: a succession from a decision node specializes the chain of the node and its decision
    * feature; one to a merge node, the chain of the node and its merge feature (UsageUtil.getSourceOf and
    * getTargetOf: an end's referenced feature, else the source or target feature). */
  def addDecisionMergeSpecializations(r: Resolver, g: Z): Unit = {
    val ends = ownedEndFeatures(r, g)
    val source: Z =
      if (ends.nonEmpty && Naming.ownedReferenceSubsetting(r, ends(0)) >= 0)
        r.refValue(Naming.ownedReferenceSubsetting(r, ends(0)), Feat.ReferenceSubsetting_referencedFeature)
      else Usages.sourceFeature(r, g)
    if (Derived.isA(r, source, Cls.DecisionNode)) {
      addDecisionMergeChain(r = r, g = g, node = source, kind = "decision")
    }
    val target: Z =
      if (ends.size > 1 && Naming.ownedReferenceSubsetting(r, ends(1)) >= 0)
        r.refValue(Naming.ownedReferenceSubsetting(r, ends(1)), Feat.ReferenceSubsetting_referencedFeature)
      else Usages.targetFeature(r, g)
    if (Derived.isA(r, target, Cls.MergeNode)) {
      addDecisionMergeChain(r = r, g = g, node = target, kind = "merge")
    }
  }

  def addDecisionMergeChain(r: Resolver, g: Z, node: Z, kind: String): Unit = {
    Adapters.defaultSupertypeFor(r.md.classOf(g), kind) match {
      case Some(n) =>
        val chain = Usages.chainFeatures(r, ISZ(node, libraryType(r, ISZ(n))))
        addImplicitGeneralType(r = r, g = g, kind = specializationEClass(r, g), general = chain)
      case _ =>
    }
  }

  /** ReferenceUsageAdapter.addDefaultGeneralType: a transition's payload parameter subsets the chain of its trigger
    * action and that action's payload parameter, and takes that parameter's declared name (and nothing else); the
    * first two ends of a succession as usage, without a reference subsetting, reference its source and target
    * features; whether to go on as a usage (the super call). (The pilot sets a declared name that is null; here a
    * missing name is not set.) */
  def referenceUsageAddDefaultGeneralType(r: Resolver, g: Z): B = {
    val typ = Derived.owningType(r, g)
    if (Derived.isA(r, typ, Cls.TransitionUsage)) {
      if (g == Usages.payloadParameterOf(r, typ)) {
        val accepterParameter = Usages.accepterPayloadParameterOf(r, typ)
        if (accepterParameter >= 0) {
          val chain = Usages.chainFeatures(r, ISZ(Derived.owningType(r, accepterParameter), accepterParameter))
          addImplicitGeneralType(r = r, g = g, kind = Cls.Subsetting, general = chain)
          Derived.str(r, accepterParameter, Feat.Element_declaredName) match {
            case Some(n) => r.md.setValue(g, Feat.Element_declaredName, Value.Str(n))
            case _ =>
          }
          return F
        }
      }
    } else if (Derived.isA(r, typ, Cls.SuccessionAsUsage)) {
      val ends: ISZ[Z] = for (f <- Inheritance.ownedFeatures(r, typ) if Derived.bool(r, f, Feat.Feature_isEnd)) yield f
      val j = ops.ISZOps(ends).indexOf(g)
      val i: Z = if (j < ends.size) j else -1 // Java's indexOf
      if (i < 2 && Naming.ownedReferenceSubsetting(r, g) < 0 &&
        !isImplicitSpecializationDeclaredFor(r, g, Cls.ReferenceSubsetting)) {
        if (i == 0) {
          addImplicitGeneralType(r = r, g = g, kind = Cls.ReferenceSubsetting, general = Usages.sourceFeature(r, typ))
        } else if (i == 1) {
          addImplicitGeneralType(r = r, g = g, kind = Cls.ReferenceSubsetting, general = Usages.targetFeature(r, typ))
        }
      }
    }
    return T
  }

  /** UsageAdapter.addVariationTyping: a variant is typed by its owning variation definition, or subsets its owning
    * variation usage. */
  def usageAddVariationTyping(r: Resolver, g: Z): Unit = {
    if (Usages.isVariant(r, g)) {
      val definition = Usages.owningVariationDefinitionFor(r, g)
      if (definition >= 0) {
        addImplicitGeneralType(r = r, g = g, kind = Cls.FeatureTyping, general = definition)
      } else {
        val usage = Usages.owningVariationUsageFor(r, g)
        if (usage >= 0) {
          addImplicitGeneralType(r = r, g = g, kind = Cls.Subsetting, general = usage)
        }
      }
    }
  }

  /** ExpressionAdapter.addDefaultGeneralType: as a feature, then the performance kinds that apply. */
  def expressionAddDefaultGeneralType(r: Resolver, g: Z): Unit = {
    featureAddDefaultGeneralType(r, g)
    if (isStructureOwnedComposite(r, g)) {
      addDefaultGeneralTypeOfKind(r, g, "ownedPerformance")
    }
    if (isBehaviorOwnedComposite(r, g)) {
      addDefaultGeneralTypeOfKind(r, g, "subperformance")
    }
    if (isBehaviorOwned(r, g)) {
      addDefaultGeneralTypeOfKind(r, g, "enclosedPerformance")
    }
  }

  /** FeatureAdapter.addDefaultGeneralType: an owned cross feature's specializations, the type's, the bound value
    * subsetting, the participant subsetting and the crossing specialization (Features). */
  def featureAddDefaultGeneralType(r: Resolver, g: Z): Unit = {
    // before the type's: the default supertype depends on the typings
    Features.addOwnedCrossFeatureSpecialization(r, g)
    typeAddDefaultGeneralType(r, g)
    Features.addBoundValueSubsetting(r, g)
    addParticipantSubsetting(r, g)
    Features.addCrossingSpecialization(r, g)
  }

  /** TypeAdapter.addDefaultGeneralType: the base types (from semantic metadata), then the default supertype. */
  def typeAddDefaultGeneralType(r: Resolver, g: Z): Unit = {
    val kind = specializationEClass(r, g)
    for (b <- baseTypes(r, g)) {
      addImplicitGeneralType(r = r, g = g, kind = kind, general = b)
    }
    addDefaultGeneralTypeNamed(r = r, g = g, kind = kind, name = defaultSupertype(r, g))
  }

  /** TypeAdapter.addDefaultGeneralType(eClass, names): the library type with the name, if any. */
  def addDefaultGeneralTypeNamed(r: Resolver, g: Z, kind: Z, name: Option[String]): Unit = {
    name match {
      case Some(n) => addImplicitGeneralType(r = r, g = g, kind = kind, general = libraryType(r, ISZ(n)))
      case _ =>
    }
  }

  /** TypeAdapter.addDefaultGeneralType(kind): the default supertype of a kind ("participant", ...). */
  def addDefaultGeneralTypeOfKind(r: Resolver, g: Z, kind: String): Unit = {
    addDefaultGeneralTypeNamed(r = r, g = g, kind = specializationEClass(r, g),
      name = Adapters.defaultSupertypeFor(r.md.classOf(g), kind))
  }

  /** getSpecializationEClass: Subsetting for a feature, Subclassification for a classifier, else Specialization. */
  @pure def specializationEClass(r: Resolver, g: Z): Z = {
    val a = Adapters.overriding(r, g, ISZ(Cls.Feature, Cls.Classifier))
    return if (a == Cls.Feature) Cls.Subsetting else if (a == Cls.Classifier) Cls.Subclassification else Cls.Specialization
  }

  /** getBaseTypes: from the type's semantic metadata (Evaluation.baseTypes). */
  def baseTypes(r: Resolver, g: Z): ISZ[Z] = {
    return Evaluation.baseTypes(r, g)
  }

  /** The adapter classes that override getDefaultSupertype. */
  val defaultSupertypeOverrides: ISZ[Z] = ISZ(Cls.ActionUsage, Cls.AssertConstraintUsage, Cls.Association,
    Cls.ConcernUsage, Cls.ConnectionDefinition, Cls.ConnectionUsage, Cls.Connector, Cls.ConstraintUsage,
    Cls.EventOccurrenceUsage, Cls.Expression, Cls.Feature, Cls.Flow, Cls.FlowDefinition, Cls.FlowUsage, Cls.InvariantClass,
    Cls.ItemUsage, Cls.MetadataFeature, Cls.MetadataUsage, Cls.Multiplicity, Cls.OccurrenceUsage, Cls.PartUsage,
    Cls.PortUsage, Cls.RenderingUsage, Cls.RequirementUsage, Cls.SatisfyRequirementUsage, Cls.Step,
    Cls.TransitionUsage, Cls.ViewpointUsage, Cls.ViewUsage)

  /** getDefaultSupertype, by the adapter's override: the default supertype's qualified name for the kind the
    * override chooses (ImplicitGeneralizationMap, by g's implementation class). */
  def defaultSupertype(r: Resolver, g: Z): Option[String] = {
    return defaultSupertypeFrom(r, g, Adapters.adapterClassOf(r.md.classOf(g)))
  }

  /** getDefaultSupertype as the first override from adapter class from up (a super call starts at the overriding
    * class's parent). */
  def defaultSupertypeFrom(r: Resolver, g: Z, from: Z): Option[String] = {
    val c = r.md.classOf(g)
    val a = Adapters.overridingFrom(from, defaultSupertypeOverrides)
    val o = Derived.owningType(r, g)
    val composite = Derived.bool(r, g, Feat.Feature_isComposite)
    if (a == Cls.PartUsage) {
      val isActor = Derived.isA(r, Derived.owningRelationship(r, g), Cls.ActorMembership)
      val isStakeholder = Derived.isA(r, Derived.owningRelationship(r, g), Cls.StakeholderMembership)
      val inRequirement = Derived.isA(r, o, Cls.RequirementDefinition) || Derived.isA(r, o, Cls.RequirementUsage)
      if (isActor && inRequirement) {
        return Adapters.defaultSupertypeFor(c, "requirementActor")
      } else if (isStakeholder && inRequirement) {
        return Adapters.defaultSupertypeFor(c, "requirementStakeholder")
      } else if (isActor && (Derived.isA(r, o, Cls.CaseDefinition) || Derived.isA(r, o, Cls.CaseUsage))) {
        return Adapters.defaultSupertypeFor(c, "caseActor")
      }
      return defaultSupertypeFrom(r, g, Adapters.parentOf(Cls.PartUsage))
    } else if (a == Cls.EventOccurrenceUsage) {
      return if (isSuboccurrence(r, g)) Adapters.defaultSupertypeFor(c, "suboccurrence")
        else defaultSupertypeFrom(r, g, Adapters.parentOf(Cls.EventOccurrenceUsage))
    } else if (a == Cls.ItemUsage) {
      return Adapters.defaultSupertypeFor(c, if (isSubitem(r, g)) "subitem" else "base")
    } else if (a == Cls.PortUsage) {
      val kind: String =
        if (Derived.isA(r, o, Cls.PartDefinition) || Derived.isA(r, o, Cls.PartUsage)) "ownedPort"
        else if (composite && (Derived.isA(r, o, Cls.PortDefinition) || Derived.isA(r, o, Cls.PortUsage))) "subport"
        else "base"
      return Adapters.defaultSupertypeFor(c, kind)
    } else if (a == Cls.RenderingUsage) {
      val sub = Derived.isA(r, o, Cls.RenderingDefinition) || Derived.isA(r, o, Cls.RenderingUsage)
      return Adapters.defaultSupertypeFor(c, if (sub) "subrendering" else "base")
    } else if (a == Cls.ViewUsage) {
      val sub = Derived.isA(r, o, Cls.ViewDefinition) || Derived.isA(r, o, Cls.ViewUsage)
      return Adapters.defaultSupertypeFor(c, if (sub) "subview" else "base")
    } else if (a == Cls.ViewpointUsage) {
      val satisfied = Derived.isA(r, o, Cls.ViewDefinition) || Derived.isA(r, o, Cls.ViewUsage)
      return Adapters.defaultSupertypeFor(c, if (satisfied) "satisfied" else "base")
    } else if (a == Cls.RequirementUsage) {
      val sub = composite && (Derived.isA(r, o, Cls.RequirementDefinition) || Derived.isA(r, o, Cls.RequirementUsage)) &&
        !Derived.isA(r, Derived.owningRelationship(r, g), Cls.RequirementConstraintMembership)
      return Adapters.defaultSupertypeFor(c, if (sub) "subrequirement" else "base")
    } else if (a == Cls.AssertConstraintUsage || a == Cls.InvariantClass || a == Cls.SatisfyRequirementUsage) {
      return Adapters.defaultSupertypeFor(c, if (Derived.bool(r, g, Feat.Invariant_isNegated)) "negated" else "base")
    } else if (a == Cls.Association || a == Cls.ConnectionDefinition || a == Cls.FlowDefinition ||
      a == Cls.ConnectionUsage) {
      return Adapters.defaultSupertypeFor(c, if (ownedEndFeatures(r, g).size != 2) "base" else "binary")
    } else if (a == Cls.Connector) {
      val binary = ownedEndFeatures(r, g).size == 2
      val kind: String =
        if (hasStructureType(r, g)) (if (binary) "binaryObject" else "object")
        else (if (binary) "binary" else "base")
      return Adapters.defaultSupertypeFor(c, kind)
    } else if (a == Cls.Flow) {
      return Adapters.defaultSupertypeFor(c, if (ownedEndFeatures(r, g).nonEmpty) "flow" else "base")
    } else if (a == Cls.FlowUsage) {
      return Adapters.defaultSupertypeFor(c, if (Usages.isMessage(r, g)) "message" else "base")
    } else if (a == Cls.TransitionUsage) {
      val source = Naming.basicFeatureOf(r, Usages.sourceFeatureOf(r, g))
      val fromState = Derived.isA(r, source, Cls.StateUsage)
      val kind: String =
        if (composite && (Derived.isA(r, o, Cls.StateDefinition) || Derived.isA(r, o, Cls.StateUsage)) && fromState)
          "stateTransition"
        else if (composite && (Derived.isA(r, o, Cls.ActionDefinition) || Derived.isA(r, o, Cls.ActionUsage)) && !fromState)
          "actionTransition"
        else "base"
      return Adapters.defaultSupertypeFor(c, kind)
    } else if (a == Cls.Multiplicity) {
      val owner = Derived.owningRelatedElement(r, Derived.owningRelationship(r, g))
      val kind: String =
        if (Derived.isA(r, owner, Cls.Classifier)) "classifier"
        else if (Derived.isA(r, owner, Cls.Feature)) "feature"
        else "base"
      return Adapters.defaultSupertypeFor(c, kind)
    } else if (a == Cls.Step) {
      val kind: String =
        if (isStructureOwnedComposite(r, g)) "ownedPerformance"
        else if (isBehaviorOwnedComposite(r, g)) "subperformance"
        else if (isBehaviorOwned(r, g)) "enclosedPerformance"
        else if (isIncomingTransfer(r, g)) "incomingTransfer"
        else "base"
      return Adapters.defaultSupertypeFor(c, kind)
    } else if (a == Cls.Feature) {
      val kind: String =
        if (hasStructureType(r, g)) (if (isSubobject(r, g)) "subobject" else "object")
        else if (hasClassType(r, g)) (if (isSuboccurrence(r, g)) "suboccurrence" else if (isPortion(r, g)) "portion" else "occurrence")
        else if (hasDataType(r, g)) "dataValue"
        else "base"
      return Adapters.defaultSupertypeFor(c, kind)
    }
    // ActionUsage, ConcernUsage, ConstraintUsage, Expression, MetadataFeature, MetadataUsage, OccurrenceUsage, Type
    return Adapters.defaultSupertypeFor(c, "base")
  }

  /** Type.ownedEndFeature: the owned features that are ends. */
  def ownedEndFeatures(r: Resolver, t: Z): ISZ[Z] = {
    return for (f <- Inheritance.ownedFeatures(r, t) if Derived.bool(r, f, Feat.Feature_isEnd)) yield f
  }

  /** ItemUsageAdapter.isSubitem: composite, owned by an item definition or usage. */
  def isSubitem(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return Derived.bool(r, f, Feat.Feature_isComposite) && (Derived.isA(r, o, Cls.ItemDefinition) || Derived.isA(r, o, Cls.ItemUsage))
  }

  /** UsageAdapter.isEntryExitAction: owned through a state subaction membership of kind entry or exit. */
  def isEntryExitAction(r: Resolver, f: Z): B = {
    val m = Derived.owningRelationship(r, f)
    if (!Derived.isA(r, m, Cls.StateSubactionMembership)) {
      return F
    }
    r.md.value(m, Feat.StateSubactionMembership_kind) match {
      case Some(v: org.sireum.hamr.sysml.kerml.model.Value.Enum) =>
        return v.literal == StateSubactionKind.ENTRY || v.literal == StateSubactionKind.EXIT
      case _ => return F
    }
  }

  /** UsageAdapter.isActionOwnedComposite: composite, not an entry or exit action, owned by an action definition or
    * usage. */
  def isActionOwnedComposite(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return Derived.bool(r, f, Feat.Feature_isComposite) && !isEntryExitAction(r, f) &&
      (Derived.isA(r, o, Cls.ActionDefinition) || Derived.isA(r, o, Cls.ActionUsage))
  }

  /** UsageAdapter.isPartOwnedComposite: composite, owned by a part definition or usage. */
  def isPartOwnedComposite(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return Derived.bool(r, f, Feat.Feature_isComposite) && (Derived.isA(r, o, Cls.PartDefinition) || Derived.isA(r, o, Cls.PartUsage))
  }

  // ---------------------------------------------------------------- FeatureAdapter

  /** Feature.ownedTyping's types (the owned specializations that are feature typings). */
  def ownedTypingTypes(r: Resolver, f: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (x <- Derived.ownedSpecializations(r, f) if Derived.isA(r, x, Cls.FeatureTyping)) {
      out = out :+ r.refValue(x, Feat.FeatureTyping_type)
    }
    return out
  }

  /** A feature typed (by an owned typing, or an implied one already added) by a type of class c. */
  def hasTypeOfClass(r: Resolver, f: Z, c: Z): B = {
    for (x <- ownedTypingTypes(r, f) if Derived.isA(r, x, c)) {
      return T
    }
    for (x <- implicitGeneralTypesOfKind(r, f, Cls.FeatureTyping) if Derived.isA(r, x, c)) {
      return T
    }
    return F
  }

  def hasStructureType(r: Resolver, f: Z): B = { return hasTypeOfClass(r, f, Cls.Structure) }

  def hasClassType(r: Resolver, f: Z): B = { return hasTypeOfClass(r, f, Cls.Class) }

  def hasDataType(r: Resolver, f: Z): B = { return hasTypeOfClass(r, f, Cls.DataType) }

  /** isSubobject, by the adapter's override: ItemUsageAdapter's (not a subitem), else FeatureAdapter's. */
  def isSubobject(r: Resolver, f: Z): B = {
    if (Adapters.adapterIs(r, f, Cls.ItemUsage)) {
      return featureIsSubobject(r, f) && !isSubitem(r, f)
    }
    return featureIsSubobject(r, f)
  }

  /** FeatureAdapter.isSubobject: composite, owned by a structure or a feature with a structure type. */
  def featureIsSubobject(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return Derived.bool(r, f, Feat.Feature_isComposite) &&
      (Derived.isA(r, o, Cls.Structure) || (Derived.isA(r, o, Cls.Feature) && hasStructureType(r, o)))
  }

  val suboccurrenceOverrides: ISZ[Z] = ISZ(Cls.ActionUsage, Cls.EventOccurrenceUsage, Cls.FlowUsage, Cls.ItemUsage,
    Cls.OccurrenceUsage, Cls.Feature)

  /** isSuboccurrence, by the adapter's override. */
  def isSuboccurrence(r: Resolver, f: Z): B = {
    return isSuboccurrenceFrom(r, f, Adapters.adapterClassOf(r.md.classOf(f)))
  }

  /** isSuboccurrence as the first override from adapter class from up: ActionUsageAdapter's (not an action owned
    * composite), EventOccurrenceUsageAdapter's (owned by an occurrence definition or usage), FlowUsageAdapter's and
    * OccurrenceUsageAdapter's (or composite and owned by an occurrence usage), ItemUsageAdapter's (not a subitem),
    * else FeatureAdapter's. */
  def isSuboccurrenceFrom(r: Resolver, f: Z, from: Z): B = {
    val a = Adapters.overridingFrom(from, suboccurrenceOverrides)
    val o = Derived.owningType(r, f)
    if (a == Cls.ActionUsage) {
      return isSuboccurrenceFrom(r, f, Adapters.parentOf(a)) && !isActionOwnedComposite(r, f)
    } else if (a == Cls.EventOccurrenceUsage) {
      return Derived.isA(r, o, Cls.OccurrenceDefinition) || Derived.isA(r, o, Cls.OccurrenceUsage)
    } else if (a == Cls.FlowUsage || a == Cls.OccurrenceUsage) {
      return isSuboccurrenceFrom(r, f, Adapters.parentOf(a)) ||
        (Derived.bool(r, f, Feat.Feature_isComposite) && Derived.isA(r, o, Cls.OccurrenceUsage))
    } else if (a == Cls.ItemUsage) {
      return isSuboccurrenceFrom(r, f, Adapters.parentOf(a)) && !isSubitem(r, f)
    }
    return featureIsSuboccurrence(r, f)
  }

  /** FeatureAdapter.isSuboccurrence: composite, owned by a class or a feature with a class type. */
  def featureIsSuboccurrence(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return Derived.bool(r, f, Feat.Feature_isComposite) &&
      (Derived.isA(r, o, Cls.Class) || (Derived.isA(r, o, Cls.Feature) && hasClassTypeFor(r, f, o)))
  }

  def isPortion(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return Derived.bool(r, f, Feat.Feature_isPortion) &&
      (Derived.isA(r, o, Cls.Class) || (Derived.isA(r, o, Cls.Feature) && hasClassTypeFor(r, f, o)))
  }

  /** FeatureAdapter.hasClassType(feature), on f's adapter: the feature's owned typings, but f's own implied typings
    * (as the pilot's, which reads its receiver's implicit general types). */
  def hasClassTypeFor(r: Resolver, f: Z, feature: Z): B = {
    for (x <- ownedTypingTypes(r, feature) if Derived.isA(r, x, Cls.Class)) {
      return T
    }
    for (x <- implicitGeneralTypesOfKind(r, f, Cls.FeatureTyping) if Derived.isA(r, x, Cls.Class)) {
      return T
    }
    return F
  }

  /** isBehaviorOwned, by the adapter's override: AssertConstraintUsageAdapter's, owned by an action definition or
    * usage; FeatureAdapter's (FeatureUtil.isPerformanceFeature), owned by a behavior or step. */
  def isBehaviorOwned(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    if (Adapters.adapterIs(r, f, Cls.AssertConstraintUsage)) {
      // AssertConstraintUsageAdapter's: owned by an action definition or usage
      return Derived.isA(r, o, Cls.ActionDefinition) || Derived.isA(r, o, Cls.ActionUsage)
    }
    return Derived.isA(r, o, Cls.Behavior) || Derived.isA(r, o, Cls.Step)
  }

  def isBehaviorOwnedComposite(r: Resolver, f: Z): B = {
    return isBehaviorOwned(r, f) && Derived.bool(r, f, Feat.Feature_isComposite)
  }

  /** FeatureAdapter.isStructureOwnedComposite */
  def isStructureOwnedComposite(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return Derived.bool(r, f, Feat.Feature_isComposite) &&
      (Derived.isA(r, o, Cls.Structure) || (Derived.isA(r, o, Cls.Feature) && hasStructureType(r, o)))
  }

  /** StepAdapter.isIncomingTransfer: an owned feature is a payload feature. */
  def isIncomingTransfer(r: Resolver, f: Z): B = {
    for (x <- Inheritance.ownedFeatures(r, f) if Derived.isA(r, x, Cls.PayloadFeature)) {
      return T
    }
    return F
  }

  /** OperatorExpression.operator: the value written, else the class's (phase 1's Initialization). */
  def operator(r: Resolver, e: Z): Option[String] = {
    Derived.str(r, e, Feat.OperatorExpression_operator) match {
      case Some(op) => return Some(op)
      case _ =>
    }
    org.sireum.hamr.sysml.pilot.build.Initialization.default(r.md.classOf(e), Feat.OperatorExpression_operator) match {
      case Some(v: org.sireum.hamr.sysml.kerml.model.Value.Str) => return Some(v.value)
      case _ => return None()
    }
  }

  /** ExpressionUtil.getOperatorQualifiedNames: the operator in each library package of functions. */
  @pure def operatorQualifiedNames(op: String): ISZ[String] = {
    return for (p <- ISZ[String]("BaseFunctions", "DataFunctions", "ControlFunctions")) yield st"$p::'$op'".render
  }

  /** InstantiationExpression.instantiatedType(), by the class's delegate: an operator expression's library function,
    * a trigger's library type for its kind, else the first member element of a membership that is not a feature
    * membership, if a type. */
  def instantiatedType(r: Resolver, e: Z): Z = {
    val c = Naming.implementingClass(r, e, ISZ(Cls.OperatorExpression, Cls.TriggerInvocationExpression, Cls.InstantiationExpression))
    if (c == Cls.OperatorExpression) {
      operator(r, e) match {
        case Some(op) => return libraryType(r, operatorQualifiedNames(op))
        case _ => return -1
      }
    } else if (c == Cls.TriggerInvocationExpression) {
      r.md.value(e, Feat.TriggerInvocationExpression_kind) match {
        case Some(v: org.sireum.hamr.sysml.kerml.model.Value.Enum) =>
          val kind = t.enums(t.features(Feat.TriggerInvocationExpression_kind).typ).literals(v.literal)
          Adapters.defaultSupertypeFor(r.md.classOf(e), kind) match {
            case Some(n) => return libraryType(r, ISZ(n))
            case _ => return -1
          }
        case _ => return -1
      }
    } else {
      for (m <- Derived.ownedMemberships(r, e) if !Derived.isA(r, m, Cls.FeatureMembership)) {
        val me = Derived.memberElement(r, m)
        if (me >= 0) {
          return if (Derived.isA(r, me, Cls.Type)) me else -1
        }
      }
      return -1
    }
  }

  /** FeatureAdapter.isAssociationEnd: an end of an association or connector (Feature.endOwningType). */
  def isAssociationEnd(r: Resolver, f: Z): B = {
    val e: Z = if (Derived.bool(r, f, Feat.Feature_isEnd)) Derived.owningType(r, f) else -1
    return Derived.isA(r, e, Cls.Association) || Derived.isA(r, e, Cls.Connector)
  }

  /** FeatureAdapter.addParticipantSubsetting */
  def addParticipantSubsetting(r: Resolver, f: Z): Unit = {
    if (isAssociationEnd(r, f) && !isImplicitSpecializationDeclaredFor(r, f, Cls.Redefinition)) {
      addDefaultGeneralTypeOfKind(r, f, "participant")
    }
  }

  /** addComputedRedefinitions, by the adapter's override: AcceptActionUsageAdapter's, SendActionUsageAdapter's and
    * TerminateActionUsageAdapter's add their default general types first; then FeatureAdapter's (Inheritance). */
  def addComputedRedefinitions(r: Resolver, f: Z, skip: Z): Unit = {
    if (Adapters.adapterIs(r, f, Cls.AcceptActionUsage) || Adapters.adapterIs(r, f, Cls.SendActionUsage) ||
      Adapters.adapterIs(r, f, Cls.TerminateActionUsage)) {
      // AcceptActionUsageAdapter, SendActionUsageAdapter, TerminateActionUsageAdapter: default general types first
      addDefaultGeneralType(r, f)
    }
    Inheritance.addComputedRedefinitions(r, f, skip)
  }
}
