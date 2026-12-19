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
 * KerML/SysML front end: from org.omg.sysml.logic/.../adapter: NamespaceAdapter (getMembershipsOfVisibility,
 * getVisibleMemberships, getImportedMembership), PackageAdapter.getImportedMembership, NamespaceImportAdapter and
 * MembershipImportAdapter.importMemberships, TypeAdapter (getVisibleMemberships, getNonPrivateMembership,
 * addNonPrivateMembership, getInheritableMemberships, removeRedefinedFeatures, getInheritedMemberships,
 * getInheritedMembership, getFeaturesRedefinedByType, getFeatureMembership), FeatureAdapter's computed
 * redefinitions (addComputedRedefinitions, isComputeRedefinitions, addRedefinitions, getGeneralTypes,
 * getRelevantFeatures, getEndRelevantFeatures, getConstructorRelevantFeatures, getParameterRelevantFeatures,
 * getRelevantParameters, filterIgnoredParameters, isIgnoredParameter); from .../util: TypeUtil (getSupertypesOf,
 * getGeneralTypesOf, getFeatureOf, getEndFeatureOf, getDirectedFeatureOf, getOwnedParametersOf,
 * getAllParametersOf, getResultParameterOf, getOwnedResultParameterOf), FeatureUtil (isParameter, isResultParameter,
 * getBasicFeatureOf), ExpressionUtil.isConstructorResult; from .../delegate: Type_allSupertypes, Type_supertypes,
 * Namespace_ownedMember; each (c) Model Driven Solutions, Inc. (and 2026 Obeo). Changed: lists are sequences of
 * element ids, the pilot's unique ELists by appending only what is not there; the adapters' caches are the
 * resolver's.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, VisibilityKind}

object Inheritance {

  /** Appends the elements of xs not in acc (a unique EList's addAll). */
  @pure def addAllUnique(acc: ISZ[Z], xs: ISZ[Z]): ISZ[Z] = {
    var r = acc
    for (x <- xs if !ops.ISZOps(r).contains(x)) {
      r = r :+ x
    }
    return r
  }

  /** Namespace.ownedMember: the owned member elements of the owned owning memberships. */
  @pure def ownedMembers(r: Resolver, ns: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (m <- Derived.ownedMemberships(r, ns) if Derived.isA(r, m, Cls.OwningMembership)) {
      val e = Derived.ownedMemberElement(r, m)
      if (e >= 0) {
        out = out :+ e
      }
    }
    return out
  }

  // ---------------------------------------------------------------- imports and visibility

  /** NamespaceAdapter.getMembershipsOfVisibility (visibility -1 for any): the owned memberships of the visibility,
    * then those imported by the owned imports of the visibility. */
  def membershipsOfVisibility(r: Resolver, ns: Z, visibility: Z, excluded: ZSet): ISZ[Z] = {
    var mems = ISZ[Z]()
    for (m <- Derived.ownedMemberships(r, ns) if visibility < 0 || Derived.visibility(r, m) == visibility) {
      mems = addAllUnique(mems, ISZ(m))
    }
    val imports: ISZ[Z] = for (i <- Derived.ownedImports(r, ns) if visibility < 0 || Derived.visibility(r, i) == visibility) yield i
    excluded.add(ns)
    for (i <- imports) {
      mems = importMemberships(r, i, mems, excluded)
    }
    excluded.remove(ns)
    return mems
  }

  /** NamespaceImportAdapter and MembershipImportAdapter.importMemberships: acc with what the import brings. */
  def importMemberships(r: Resolver, imp: Z, acc: ISZ[Z], excluded: ZSet): ISZ[Z] = {
    val isRecursive = Derived.bool(r, imp, Feat.Import_isRecursive)
    val isImportAll = Derived.bool(r, imp, Feat.Import_isImportAll)
    if (Derived.isA(r, imp, Cls.NamespaceImport)) {
      val ns = r.refValue(imp, Feat.NamespaceImport_importedNamespace)
      if (ns >= 0 && !excluded.contains(ns)) {
        return addAllUnique(acc, visibleMemberships(r, ns, excluded, isRecursive, isImportAll))
      }
      return acc
    }
    val m = r.refValue(imp, Feat.MembershipImport_importedMembership)
    if (m < 0) {
      return acc
    }
    var out = addAllUnique(acc, ISZ(m))
    if (isRecursive) {
      val e = Derived.memberElement(r, m)
      if (Derived.isA(r, e, Cls.Namespace) && !excluded.contains(e)) {
        out = addAllUnique(out, visibleMemberships(r, e, excluded, T, isImportAll))
      }
    }
    return out
  }

  /** getVisibleMemberships, by the adapter: NamespaceAdapter's (the public memberships, or all with includeAll; and
    * recursively those of the visible owned namespaces), with TypeAdapter's the inherited ones (public unless
    * includeAll). */
  def visibleMemberships(r: Resolver, ns: Z, excluded: ZSet, isRecursive: B, includeAll: B): ISZ[Z] = {
    var vm = membershipsOfVisibility(r, ns, if (includeAll) -1 else VisibilityKind.PUBLIC, ZSet(excluded.s))
    if (isRecursive) {
      excluded.add(ns)
      for (member <- ownedMembers(r, ns)) {
        if (Derived.isA(r, member, Cls.Namespace) &&
          (includeAll || Derived.visibility(r, Derived.owningMembership(r, member)) == VisibilityKind.PUBLIC)) {
          vm = addAllUnique(vm, visibleMemberships(r, member, excluded, T, includeAll))
        }
      }
      excluded.remove(ns)
    }
    if (Adapters.adapterIs(r, ns, Cls.Type)) {
      excluded.add(ns)
      var inherited = inheritedMemberships(r = r, t = ns, excludedNamespaces = excluded, excludedTypes = Scopes.newSet,
        excludeImplied = isRecursive)
      excluded.remove(ns)
      if (!includeAll) {
        inherited = for (m <- inherited if Derived.visibility(r, m) == VisibilityKind.PUBLIC) yield m
      }
      vm = addAllUnique(vm, inherited)
    }
    return vm
  }

  /** NamespaceAdapter.getImportedMembership, with PackageAdapter's filter. TO DO (phase 2 step 6): a package's
    * filter conditions (includeAsMember). */
  def importedMembership(r: Resolver, ns: Z, excluded: ZSet): ISZ[Z] = {
    var out = ISZ[Z]()
    excluded.add(ns)
    for (i <- Derived.ownedImports(r, ns)) {
      out = importMemberships(r, i, out, excluded)
    }
    excluded.remove(ns)
    return out
  }

  // ---------------------------------------------------------------- inheritance

  /** TypeUtil.getSupertypesOf: the general types of the owned specializations, then (unless excluded) the implied
    * ones. A general type that does not resolve is -1 (the pilot's null or proxy, which bring nothing). */
  def supertypesOf(r: Resolver, t: Z, excludeImplied: B): ISZ[Z] = {
    var out: ISZ[Z] = for (s <- Derived.ownedSpecializations(r, t)) yield r.refValue(s, Feat.Specialization_general)
    if (!excludeImplied) {
      out = out ++ Implied.implicitGeneralTypes(r, t)
    }
    return out
  }

  /** TypeUtil.getGeneralTypesOf: the supertypes, then a feature's last chaining feature (unless skip is one of its
    * chainings). */
  def generalTypesOf(r: Resolver, t: Z, excludeImplied: B, skip: Z): ISZ[Z] = {
    var out = supertypesOf(r, t, excludeImplied)
    if (Derived.isA(r, t, Cls.Feature)) {
      val chs = Derived.ownedFeatureChainings(r, t)
      if (chs.nonEmpty && !ops.ISZOps(chs).contains(skip)) {
        val last = r.refValue(chs(chs.size - 1), Feat.FeatureChaining_chainingFeature)
        if (last >= 0) {
          out = out :+ last
        }
      }
    }
    return out
  }

  /** Type_allSupertypes: the supertypes, depth first, each once. */
  def allSupertypes(r: Resolver, t: Z): ISZ[Z] = {
    val visited = Scopes.newSet
    return allSupertypesFrom(r, t, visited)
  }

  def allSupertypesFrom(r: Resolver, t: Z, visited: ZSet): ISZ[Z] = {
    var out = ISZ[Z]()
    for (s <- supertypesOf(r, t, F) if s >= 0 && !visited.contains(s)) {
      visited.add(s)
      out = (out :+ s) ++ allSupertypesFrom(r, s, visited)
    }
    return out
  }

  /** TypeAdapter.getNonPrivateMembership: public, then protected (owned and imported), then inherited memberships. */
  def nonPrivateMembership(r: Resolver, t: Z, excludedNamespaces: ZSet, excludedTypes: ZSet, excludeImplied: B): ISZ[Z] = {
    var out = membershipsOfVisibility(r, t, VisibilityKind.PUBLIC, excludedNamespaces)
    out = addAllUnique(out, membershipsOfVisibility(r, t, VisibilityKind.PROTECTED, excludedNamespaces))
    out = addAllUnique(out, inheritedMemberships(r = r, t = t, excludedNamespaces = excludedNamespaces,
      excludedTypes = excludedTypes, excludeImplied = excludeImplied))
    return out
  }

  /** TypeAdapter.addNonPrivateMembership: unless t is excluded, its non-private memberships computed again (and
    * kept); the kept ones, if any, added to acc. */
  def addNonPrivateMembership(r: Resolver, t: Z, acc: ISZ[Z], excludedNamespaces: ZSet, excludedTypes: ZSet,
                              excludeImplied: B): ISZ[Z] = {
    if (!excludedTypes.contains(t)) {
      r.nonPrivateCache = r.nonPrivateCache + t ~> nonPrivateMembership(r = r, t = t,
        excludedNamespaces = excludedNamespaces, excludedTypes = excludedTypes, excludeImplied = excludeImplied)
    }
    r.nonPrivateCache.get(t) match {
      case Some(np) => return addAllUnique(acc, np)
      case _ => return acc
    }
  }

  /** TypeAdapter.getInheritableMemberships: the non-private memberships of the conjugator's original type and of
    * the general types. */
  def inheritableMemberships(r: Resolver, t: Z, excludedNamespaces: ZSet, excludedTypes: ZSet, excludeImplied: B): ISZ[Z] = {
    excludedTypes.add(t)
    var out = ISZ[Z]()
    val conjugator = Derived.ownedConjugator(r, t)
    if (conjugator >= 0) {
      val original = r.refValue(conjugator, Feat.Conjugation_originalType)
      if (original >= 0) {
        out = addNonPrivateMembership(r = r, t = original, acc = out, excludedNamespaces = excludedNamespaces,
          excludedTypes = excludedTypes, excludeImplied = excludeImplied)
      }
    }
    for (general <- generalTypesOf(r, t, excludeImplied, -1) if general >= 0) {
      out = addNonPrivateMembership(r = r, t = general, acc = out, excludedNamespaces = excludedNamespaces,
        excludedTypes = excludedTypes, excludeImplied = excludeImplied)
    }
    return out
  }

  /** TypeAdapter.getFeaturesRedefinedByType (cached; after addAdditionalMembers). */
  def featuresRedefinedByType(r: Resolver, t: Z): ISZ[Z] = {
    r.redefinedByTypeCache.get(t) match {
      case Some(x) => return x
      case _ =>
    }
    Transformations.addAdditionalMembersTo(r, t)
    val x = Redefinitions.featuresRedefinedBy(r, t, -1)
    r.redefinedByTypeCache = r.redefinedByTypeCache + t ~> x
    return x
  }

  /** TypeAdapter.removeRedefinedFeatures: without the memberships of features that redefine a feature the type
    * redefines, then without those whose member another membership's member redefines. */
  def removeRedefinedFeatures(r: Resolver, t: Z, memberships: ISZ[Z]): ISZ[Z] = {
    val byType = featuresRedefinedByType(r, t)
    var kept = ISZ[Z]()
    var allRedefined = HashSet.empty[Z]
    for (m <- memberships) {
      val me = Derived.memberElement(r, m)
      if (Derived.isA(r, me, Cls.Feature)) {
        val rs = Redefinitions.allRedefinedFeaturesOf(r, me)
        if (!ops.ISZOps(byType).exists((x: Z) => rs.contains(x))) {
          kept = kept :+ m
        }
        for (x <- rs.elements if x != me) {
          allRedefined = allRedefined + x
        }
      } else {
        kept = kept :+ m
      }
    }
    return for (m <- kept if !allRedefined.contains(Derived.memberElement(r, m))) yield m
  }

  /** TypeAdapter.getInheritedMemberships: the cached ones (unless excludeImplied), else computed. */
  def inheritedMemberships(r: Resolver, t: Z, excludedNamespaces: ZSet, excludedTypes: ZSet, excludeImplied: B): ISZ[Z] = {
    if (!excludeImplied) {
      r.inheritedCache.get(t) match {
        case Some(x) => return x
        case _ =>
      }
    }
    val inheritable = inheritableMemberships(r = r, t = t, excludedNamespaces = excludedNamespaces,
      excludedTypes = excludedTypes, excludeImplied = excludeImplied)
    return removeRedefinedFeatures(r, t, inheritable)
  }

  /** TypeAdapter.getInheritedMembership (Type.inheritedMembership): computed once, then kept. */
  def inheritedMembership(r: Resolver, t: Z): ISZ[Z] = {
    val x = inheritedMemberships(r = r, t = t, excludedNamespaces = Scopes.newSet, excludedTypes = Scopes.newSet,
      excludeImplied = F)
    r.inheritedCache = r.inheritedCache + t ~> x
    return x
  }

  /** TypeAdapter.getFeatureMembership (cached): the owned feature memberships, then the inherited ones owned by a
    * supertype. */
  def featureMembership(r: Resolver, t: Z): ISZ[Z] = {
    r.featureMembershipCache.get(t) match {
      case Some(x) => return x
      case _ =>
    }
    var out: ISZ[Z] = for (m <- Derived.ownedMemberships(r, t) if Derived.isA(r, m, Cls.FeatureMembership)) yield m
    val supers = allSupertypes(r, t)
    for (m <- inheritedMembership(r, t)) {
      if (Derived.isA(r, m, Cls.FeatureMembership) && ops.ISZOps(supers).contains(Derived.membershipOwningNamespace(r, m))) {
        out = addAllUnique(out, ISZ(m))
      }
    }
    r.featureMembershipCache = r.featureMembershipCache + t ~> out
    return out
  }

  /** TypeUtil.getFeatureOf: the features of the feature memberships. */
  def featureOf(r: Resolver, t: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (m <- featureMembership(r, t)) {
      val f = Derived.ownedMemberFeature(r, m)
      if (f >= 0) {
        out = out :+ f
      }
    }
    return out
  }

  /** TypeUtil.getEndFeatureOf */
  def endFeatureOf(r: Resolver, t: Z): ISZ[Z] = {
    return for (f <- featureOf(r, t) if Derived.bool(r, f, Feat.Feature_isEnd)) yield f
  }

  /** TypeUtil.getDirectedFeatureOf (getAllParametersOf) */
  def directedFeatureOf(r: Resolver, t: Z): ISZ[Z] = {
    return for (f <- featureOf(r, t) if r.md.value(f, Feat.Feature_direction).nonEmpty) yield f
  }

  // ---------------------------------------------------------------- parameters

  /** FeatureUtil.isParameter: a directed feature of a behavior or step. */
  @pure def isParameter(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    return (Derived.isA(r, o, Cls.Behavior) || Derived.isA(r, o, Cls.Step)) && r.md.value(f, Feat.Feature_direction).nonEmpty
  }

  /** FeatureUtil.isResultParameter: owned through a return parameter membership. */
  @pure def isResultParameter(r: Resolver, f: Z): B = {
    return Derived.isA(r, Derived.owningMembership(r, f), Cls.ReturnParameterMembership)
  }

  /** Type.ownedFeature: the owned member features of the owned feature memberships. */
  def ownedFeatures(r: Resolver, t: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (m <- Derived.ownedMemberships(r, t) if Derived.isA(r, m, Cls.FeatureMembership)) {
      val f = Derived.ownedMemberFeature(r, m)
      if (f >= 0) {
        out = out :+ f
      }
    }
    return out
  }

  /** TypeUtil.getOwnedParametersOf: of a feature, its basic feature's. */
  def ownedParametersOf(r: Resolver, t0: Z): ISZ[Z] = {
    val t: Z = if (Derived.isA(r, t0, Cls.Feature)) Naming.basicFeatureOf(r, t0) else t0
    if (t < 0) {
      return ISZ()
    }
    return for (f <- ownedFeatures(r, t) if isParameter(r, f)) yield f
  }

  /** TypeUtil.getResultParameterOf: the owned result parameter, else a general type's. */
  def resultParameterOf(r: Resolver, t: Z): Z = {
    return resultParameterVisiting(r, t, Scopes.newSet)
  }

  def resultParameterVisiting(r: Resolver, t: Z, visited: ZSet): Z = {
    visited.add(t)
    Transformations.addAdditionalMembersTo(r, t)
    for (p <- ownedParametersOf(r, t) if isResultParameter(r, p)) {
      return p
    }
    for (general <- generalTypesOf(r, t, F, -1) if general >= 0 && !visited.contains(general)) {
      val p = resultParameterVisiting(r, general, visited)
      if (p >= 0) {
        return p
      }
    }
    return -1
  }

  /** ExpressionUtil.isConstructorResult */
  @pure def isConstructorResult(r: Resolver, t: Z): B = {
    return Derived.isA(r, t, Cls.Feature) && Derived.isA(r, Derived.owningType(r, t), Cls.ConstructorExpression) &&
      Derived.isA(r, Derived.owningRelationship(r, t), Cls.ReturnParameterMembership)
  }

  // ---------------------------------------------------------------- computed redefinitions (FeatureAdapter)

  /** FeatureAdapter.isComputeRedefinitions */
  def isComputeRedefinitions(r: Resolver, f: Z): B = {
    val s = Implied.state(r, f)
    val o = Derived.owningType(r, f)
    return s.addAllowed && s.computeRedefinitions &&
      (!(Derived.isA(r, o, Cls.InvocationExpression) || isConstructorResult(r, o)) || ownedRedefinitionsEmpty(r, f))
  }

  def ownedRedefinitionsEmpty(r: Resolver, f: Z): B = {
    for (x <- Derived.ownedRelationships(r, f) if Derived.isA(r, x, Cls.Redefinition)) {
      if (r.refValue(x, Feat.Redefinition_redefiningFeature) == f) {
        return F
      }
    }
    return T
  }

  /** FeatureAdapter.addComputedRedefinitions: once (until forced again), the implied redefinitions recomputed. TO
    * DO (phase 2 step 5c): addFeatureWriteTypes (assignment actions' startingAt and accessed features). */
  def addComputedRedefinitions(r: Resolver, f: Z, skip: Z): Unit = {
    if (isComputeRedefinitions(r, f)) {
      Implied.removeImplicitGeneralType(r, f, Cls.Redefinition)
      Implied.setState(r, f, Implied.state(r, f)(computeRedefinitions = F))
      addRedefinitions(r, f, skip)
    }
  }

  /** FeatureAdapter.addRedefinitions: the feature at the same index among the relevant features of each general
    * type of the owning type. */
  def addRedefinitions(r: Resolver, f: Z, skip: Z): Unit = {
    val typ = Derived.owningType(r, f)
    if (typ >= 0) {
      val own = relevantFeatures(r, f, typ)
      val i = ops.ISZOps(own).indexOf(f)
      if (i < own.size) {
        var generals = ISZ[Z]()
        for (g <- generalTypesOf(r, typ, F, skip) if !ops.ISZOps(generals).contains(g)) {
          generals = generals :+ g
        }
        for (general <- generals) {
          val features = relevantFeatures(r, f, general)
          if (i < features.size) {
            val redefined = features(i)
            if (redefined >= 0 && redefined != f) {
              Implied.addImplicitGeneralType(r, f, Cls.Redefinition, redefined)
            }
          }
        }
      }
    }
  }

  /** FeatureAdapter.getRelevantFeatures: an end's ends, a constructor result's features, a parameter's
    * parameters; else none. */
  def relevantFeatures(r: Resolver, f: Z, typ: Z): ISZ[Z] = {
    if (typ < 0) {
      return ISZ()
    } else if (Derived.bool(r, f, Feat.Feature_isEnd)) {
      return if (Derived.owningType(r, f) == typ) for (x <- ownedFeatures(r, typ) if Derived.bool(r, x, Feat.Feature_isEnd)) yield x
        else endFeatureOf(r, typ)
    } else if (isConstructorResult(r, Derived.owningType(r, f))) {
      // TO DO (phase 2 step 5c): another type's: the public features of the instantiated type
      return if (Derived.owningType(r, f) == typ) ownedFeatures(r, typ) else ISZ()
    } else if (isParameter(r, f)) {
      if (isResultParameter(r, f)) {
        val p = resultParameterOf(r, typ)
        return if (p >= 0) ISZ(p) else ISZ()
      }
      val ps: ISZ[Z] = if (Derived.owningType(r, f) == typ) ownedParametersOf(r, typ) else directedFeatureOf(r, typ)
      // filterIgnoredParameters: FeatureAdapter.isIgnoredParameter is being a result parameter
      return for (p <- ps if !isResultParameter(r, p)) yield p
    } else {
      return ISZ()
    }
  }
}
