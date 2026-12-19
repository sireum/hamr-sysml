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
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, Metamodel}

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

  val adapterParent: HashMap[Z, Z] = HashMap.empty[Z, Z] ++ Metamodel.adapterParents

  /** The override of a virtual method that applies to element g: the first adapter class, from g's own up the
    * adapter classes' hierarchy, among those that override it (cs); -1 if none. */
  @pure def overriding(r: Resolver, g: Z, cs: ISZ[Z]): Z = {
    var a = adapterClassOf(r.md.classOf(g))
    while (a >= 0) {
      if (ops.ISZOps(cs).contains(a)) {
        return a
      }
      a = adapterParent.get(a).getOrElse(-1)
    }
    return -1
  }

  /** Whether g's adapter is an instance of adapter class a. */
  @pure def adapterIs(r: Resolver, g: Z, a: Z): B = {
    return overriding(r, g, ISZ(a)) == a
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

  val initial: ImpliedState = ImpliedState(ISZ(), ISZ(), F, T, T)

  @pure def state(r: Resolver, g: Z): ImpliedState = {
    return r.implied.get(g).getOrElse(initial)
  }

  def setState(r: Resolver, g: Z, s: ImpliedState): Unit = {
    r.implied = r.implied + g ~> s
  }

  // ---------------------------------------------------------------- library types

  /** SysMLLibraryUtil.getLibraryType: the first of the names that names a type in the library
    * (KerMLLibraryProvider.getElement: the first exported element with that qualified name, in the resource set's
    * order); -1 if none. */
  def libraryType(r: Resolver, names: ISZ[String]): Z = {
    for (n <- names) {
      val e = r.exportedElement(Names.toQualifiedName(n).segments)
      if (Derived.isA(r, e, Cls.Type)) {
        return e
      }
    }
    return -1
  }

  // ---------------------------------------------------------------- TypeAdapter's implicit general types

  /** TypeAdapter.addImplicitGeneralType */
  def addImplicitGeneralType(r: Resolver, g: Z, kind: Z, general: Z): Unit = {
    val s = state(r, g)
    if (s.addAllowed && general >= 0 && general != g && !isImplicitSpecializationFor(r, g, kind, general)) {
      val k = ops.ISZOps(s.kinds).indexOf(kind)
      if (k < s.kinds.size) {
        setState(r, g, s(generals = s.generals(k ~> (s.generals(k) :+ general))))
      } else {
        setState(r, g, s(kinds = s.kinds :+ kind, generals = s.generals :+ ISZ(general)))
      }
      // TO DO (phase 2 step 5b): VirtualContainer.attach(general, g) for a general type created for g
    }
  }

  /** TypeAdapter.removeImplicitGeneralType */
  def removeImplicitGeneralType(r: Resolver, g: Z, kind: Z): Unit = {
    val s = state(r, g)
    val k = ops.ISZOps(s.kinds).indexOf(kind)
    if (k < s.kinds.size) {
      setState(r, g, s(kinds = ops.ISZOps(s.kinds).slice(0, k) ++ ops.ISZOps(s.kinds).slice(k + 1, s.kinds.size),
        generals = ops.ISZOps(s.generals).slice(0, k) ++ ops.ISZOps(s.generals).slice(k + 1, s.generals.size)))
    }
  }

  /** TypeAdapter.isImplicitSpecializationFor. TO DO (step 5b): general types that are feature chains created
    * for this type are equivalent when their chaining features are the same. */
  @pure def isImplicitSpecializationFor(r: Resolver, g: Z, kind: Z, general: Z): B = {
    return ops.ISZOps(implicitGeneralTypesOnly(r, g, kind)).contains(general)
  }

  /** TypeAdapter.isImplicitSpecializationDeclaredFor */
  @pure def isImplicitSpecializationDeclaredFor(r: Resolver, g: Z, kind: Z): B = {
    return ops.ISZOps(state(r, g).kinds).contains(kind)
  }

  /** TypeAdapter.getImplicitGeneralTypesOnly: those of exactly this kind (not computed here). */
  @pure def implicitGeneralTypesOnly(r: Resolver, g: Z, kind: Z): ISZ[Z] = {
    val s = state(r, g)
    val k = ops.ISZOps(s.kinds).indexOf(kind)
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

  /** computeImplicitGeneralTypes, by the adapter's override: FeatureAdapter computes its redefinitions first.
    * TO DO (step 5c): the overrides of AcceptActionUsage, ConstraintUsage, FlowEnd, OperatorExpression,
    * SatisfyRequirementUsage, SendActionUsage, TerminateActionUsage and TriggerInvocationExpression. */
  def computeImplicitGeneralTypes(r: Resolver, g: Z): Unit = {
    if (Adapters.adapterIs(r, g, Cls.OperatorExpression)) {
      // OperatorExpressionAdapter: typed by the operator's library function
      operator(r, g) match {
        case Some(op) => addImplicitGeneralType(r = r, g = g, kind = Cls.FeatureTyping,
          general = libraryType(r, operatorQualifiedNames(op)))
        case _ =>
      }
    }
    if (Adapters.adapterIs(r, g, Cls.Feature)) {
      addComputedRedefinitions(r, g, -1)
    }
    typeComputeImplicitGeneralTypes(r, g)
  }

  /** TypeAdapter.computeImplicitGeneralTypes: once, unless the type is conjugated. */
  def typeComputeImplicitGeneralTypes(r: Resolver, g: Z): Unit = {
    if (!state(r, g).computed && Derived.ownedConjugator(r, g) < 0) {
      addDefaultGeneralType(r, g)
      setState(r, g, state(r, g)(computed = T))
    }
  }

  /** addDefaultGeneralType, by the adapter's override: ReferenceUsage's, Usage's, InvocationExpression's,
    * Expression's, Feature's, else Type's. TO DO (step 5c): the other adapters that override it. */
  def addDefaultGeneralType(r: Resolver, g: Z): Unit = {
    val a = Adapters.overriding(r, g, ISZ(Cls.InvocationExpression, Cls.Expression, Cls.ReferenceUsage, Cls.Usage,
      Cls.Feature))
    if (a == Cls.ReferenceUsage) {
      referenceUsageAddDefaultGeneralType(r, g)
    } else if (a == Cls.Usage) {
      usageAddDefaultGeneralType(r, g)
    } else if (a == Cls.InvocationExpression) {
      // InvocationExpressionAdapter: as an expression, then specialized by what it instantiates
      expressionAddDefaultGeneralType(r, g)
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

  /** ReferenceUsageAdapter.addDefaultGeneralType: a transition's payload parameter subsets the chain of its trigger
    * action and that action's payload parameter, and takes that parameter's declared name (and nothing else); the
    * first two ends of a succession as usage, without a reference subsetting, reference its source and target
    * features; then as a usage. (The pilot sets a declared name that is null; here a missing name is not set.) */
  def referenceUsageAddDefaultGeneralType(r: Resolver, g: Z): Unit = {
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
          return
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
    usageAddDefaultGeneralType(r, g)
  }

  /** UsageAdapter.addDefaultGeneralType: a variant is typed by its owning variation definition, or subsets its
    * owning variation usage; then as a feature. */
  def usageAddDefaultGeneralType(r: Resolver, g: Z): Unit = {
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
    featureAddDefaultGeneralType(r, g)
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

  /** FeatureAdapter.addDefaultGeneralType */
  def featureAddDefaultGeneralType(r: Resolver, g: Z): Unit = {
    // TO DO (step 5b): addOwnedCrossFeatureSpecialization, addBoundValueSubsetting and addCrossingSpecialization,
    // which create features (FeatureUtil.chainFeatures)
    typeAddDefaultGeneralType(r, g)
    addParticipantSubsetting(r, g)
  }

  /** TypeAdapter.addDefaultGeneralType: the base types (from semantic metadata), then the default supertype. */
  def typeAddDefaultGeneralType(r: Resolver, g: Z): Unit = {
    val kind = specializationEClass(r, g)
    for (b <- baseTypes(r, g)) {
      addImplicitGeneralType(r, g, kind, b)
    }
    addDefaultGeneralTypeNamed(r, g, kind, defaultSupertype(r, g))
  }

  /** TypeAdapter.addDefaultGeneralType(eClass, names): the library type with the name, if any. */
  def addDefaultGeneralTypeNamed(r: Resolver, g: Z, kind: Z, name: Option[String]): Unit = {
    name match {
      case Some(n) => addImplicitGeneralType(r, g, kind, libraryType(r, ISZ(n)))
      case _ =>
    }
  }

  /** TypeAdapter.addDefaultGeneralType(kind): the default supertype of a kind ("participant", ...). */
  def addDefaultGeneralTypeOfKind(r: Resolver, g: Z, kind: String): Unit = {
    addDefaultGeneralTypeNamed(r, g, specializationEClass(r, g), Adapters.defaultSupertypeFor(r.md.classOf(g), kind))
  }

  /** getSpecializationEClass: Subsetting for a feature, Subclassification for a classifier, else Specialization. */
  @pure def specializationEClass(r: Resolver, g: Z): Z = {
    val a = Adapters.overriding(r, g, ISZ(Cls.Feature, Cls.Classifier))
    return if (a == Cls.Feature) Cls.Subsetting else if (a == Cls.Classifier) Cls.Subclassification else Cls.Specialization
  }

  /** getBaseTypes: from the type's semantic metadata, which needs evaluating its base type expressions. TO DO
    * (phase 2 step 6): none for now. */
  def baseTypes(r: Resolver, g: Z): ISZ[Z] = {
    return ISZ()
  }

  /** getDefaultSupertype, by the adapter's override: FeatureAdapter's chooses the kind by the feature's types and
    * place; TypeAdapter's is "base". TO DO (step 5c): the 31 other adapters that override it. */
  def defaultSupertype(r: Resolver, g: Z): Option[String] = {
    val c = r.md.classOf(g)
    val a = Adapters.overriding(r, g, ISZ(Cls.Expression, Cls.Step, Cls.Feature))
    if (a == Cls.Expression) {
      return Adapters.defaultSupertypeFor(c, "base")
    }
    if (a == Cls.Step) {
      val kind: String =
        if (isStructureOwnedComposite(r, g)) "ownedPerformance"
        else if (isBehaviorOwnedComposite(r, g)) "subperformance"
        else if (isBehaviorOwned(r, g)) "enclosedPerformance"
        else if (isIncomingTransfer(r, g)) "incomingTransfer"
        else "base"
      return Adapters.defaultSupertypeFor(c, kind)
    }
    if (a == Cls.Feature) {
      val kind: String =
        if (hasStructureType(r, g)) (if (isSubobject(r, g)) "subobject" else "object")
        else if (hasClassType(r, g)) (if (isSuboccurrence(r, g)) "suboccurrence" else if (isPortion(r, g)) "portion" else "occurrence")
        else if (hasDataType(r, g)) "dataValue"
        else "base"
      return Adapters.defaultSupertypeFor(c, kind)
    }
    return Adapters.defaultSupertypeFor(c, "base")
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

  def isSubobject(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return Derived.bool(r, f, Feat.Feature_isComposite) &&
      (Derived.isA(r, o, Cls.Structure) || (Derived.isA(r, o, Cls.Feature) && hasStructureType(r, o)))
  }

  def isSuboccurrence(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return Derived.bool(r, f, Feat.Feature_isComposite) &&
      (Derived.isA(r, o, Cls.Class) || (Derived.isA(r, o, Cls.Feature) && hasClassType(r, o)))
  }

  def isPortion(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return Derived.bool(r, f, Feat.Feature_isPortion) &&
      (Derived.isA(r, o, Cls.Class) || (Derived.isA(r, o, Cls.Feature) && hasClassType(r, o)))
  }

  /** FeatureAdapter.isBehaviorOwned (FeatureUtil.isPerformanceFeature): owned by a behavior or step. */
  def isBehaviorOwned(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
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

  /** FeatureAdapter.addComputedRedefinitions (Inheritance). */
  def addComputedRedefinitions(r: Resolver, f: Z, skip: Z): Unit = {
    Inheritance.addComputedRedefinitions(r, f, skip)
  }
}
