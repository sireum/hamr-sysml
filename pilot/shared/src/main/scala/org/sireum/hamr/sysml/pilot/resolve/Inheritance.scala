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
 * Feature_supertypes, Namespace_ownedMember; each (c) Model Driven Solutions, Inc. (and 2026 Obeo). Changed: lists are sequences of
 * element ids, the pilot's unique ELists by appending only what is not there; the adapters' caches are the
 * resolver's.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.Value
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, TransitionFeatureKind, VisibilityKind}

object Inheritance {

  /** Appends the elements of xs not in acc, each once (a unique EList's addAll). Searching acc for each element of xs
    * takes about (acc.size + xs.size) * xs.size steps: a single element, few steps, or a negative number (a proxy)
    * are done so; otherwise acc and xs are checked with the resolver's scratch set, in linear time. Adding to a list
    * one element at a time in a loop is quadratic either way: collect the elements, then add them in one call (the
    * same list, as xs's duplicates are dropped too). */
  def addAllUnique(r: Resolver, acc: ISZ[Z], xs: ISZ[Z]): ISZ[Z] = {
    if (xs.isEmpty) {
      return acc
    }
    if (xs.size == 1 || (acc.size + xs.size) * xs.size <= 128 || ops.ISZOps(acc).exists((x: Z) => x < 0) ||
      ops.ISZOps(xs).exists((x: Z) => x < 0)) {
      var out = acc
      for (x <- xs if !ops.ISZOps(out).contains(x)) {
        out = out :+ x
      }
      return out
    }
    // in the scratch set: acc and the elements of xs added; left empty
    val keep = MSZ.create(xs.size, F)
    for (a <- acc) {
      r.scratch.add(a)
    }
    for (i <- xs.indices) {
      if (!r.scratch.contains(xs(i))) {
        r.scratch.add(xs(i))
        keep(i) = T
      }
    }
    for (a <- acc) {
      r.scratch.remove(a)
    }
    for (x <- xs) {
      r.scratch.remove(x)
    }
    val added: ISZ[Z] = for (i <- xs.indices if keep(i)) yield xs(i)
    return acc ++ added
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
    val owned: ISZ[Z] = for (m <- Derived.ownedMemberships(r, ns) if visibility < 0 || Derived.visibility(r, m) == visibility) yield m
    var mems = addAllUnique(r, ISZ(), owned)
    val imports: ISZ[Z] = for (i <- Derived.ownedImports(r, ns) if visibility < 0 || Derived.visibility(r, i) == visibility) yield i
    excluded.add(ns)
    for (i <- imports) {
      mems = importMemberships(r = r, imp = i, acc = mems, excluded = excluded)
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
        return addAllUnique(r, acc, visibleMemberships(r = r, ns = ns, excluded = excluded, isRecursive = isRecursive,
          includeAll = isImportAll))
      }
      return acc
    }
    val m = r.refValue(imp, Feat.MembershipImport_importedMembership)
    if (m < 0) {
      return acc
    }
    var out = addAllUnique(r, acc, ISZ(m))
    if (isRecursive) {
      val e = Derived.memberElement(r, m)
      if (Derived.isA(r, e, Cls.Namespace) && !excluded.contains(e)) {
        out = addAllUnique(r, out, visibleMemberships(r = r, ns = e, excluded = excluded, isRecursive = T,
          includeAll = isImportAll))
      }
    }
    return out
  }

  /** getVisibleMemberships, by the adapter: NamespaceAdapter's (the public memberships, or all with includeAll; and
    * recursively those of the visible owned namespaces), with TypeAdapter's the inherited ones (public unless
    * includeAll; a cached list is filtered in the cache, as the pilot's removeIf on it). */
  def visibleMemberships(r: Resolver, ns: Z, excluded: ZSet, isRecursive: B, includeAll: B): ISZ[Z] = {
    var vm = membershipsOfVisibility(r = r, ns = ns, visibility = if (includeAll) -1 else VisibilityKind.PUBLIC,
      excluded = ZSet(excluded.s))
    if (isRecursive) {
      excluded.add(ns)
      for (member <- ownedMembers(r, ns)) {
        if (Derived.isA(r, member, Cls.Namespace) &&
          (includeAll || Derived.visibility(r, Derived.owningMembership(r, member)) == VisibilityKind.PUBLIC)) {
          vm = addAllUnique(r, vm, visibleMemberships(r = r, ns = member, excluded = excluded, isRecursive = T,
            includeAll = includeAll))
        }
      }
      excluded.remove(ns)
    }
    if (Adapters.adapterIs(r, ns, Cls.Type)) {
      excluded.add(ns)
      val cached = !isRecursive && r.inheritedCache.contains(ns)
      var inherited = inheritedMemberships(r = r, t = ns, excludedNamespaces = excluded, excludedTypes = Scopes.newSet,
        excludeImplied = isRecursive)
      excluded.remove(ns)
      if (!includeAll) {
        inherited = for (m <- inherited if Derived.visibility(r, m) == VisibilityKind.PUBLIC) yield m
        if (cached) {
          // the pilot's removeIf filters the cached list itself: later reads see it filtered
          r.inheritedCache.put(ns, inherited)
        }
      }
      vm = addAllUnique(r, vm, inherited)
    }
    return vm
  }

  /** NamespaceAdapter.getImportedMembership, with PackageAdapter's filter: of a package, only the memberships whose
    * member element its filter conditions include (Package.includeAsMember). */
  def importedMembership(r: Resolver, ns: Z, excluded: ZSet): ISZ[Z] = {
    var out = ISZ[Z]()
    excluded.add(ns)
    for (i <- Derived.ownedImports(r, ns)) {
      out = importMemberships(r = r, imp = i, acc = out, excluded = excluded)
    }
    excluded.remove(ns)
    // (with no filter conditions every member is kept: the pilot drops only a membership with no member element,
    // which there is not; an unresolved one is the pilot's proxy)
    if (Adapters.adapterIs(r, ns, Cls.Package) && Evaluation.filterConditionsOf(r, ns).nonEmpty) {
      out = for (m <- out if Evaluation.includeAsMember(r, ns, Derived.memberElement(r, m))) yield m
    }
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

  /** supertypesOf, and whether the specific type of every owned specialization of t resolved
    * (Derived.ownedSpecializationsChecked), reading each reference as supertypesOf does. */
  def supertypesChecked(r: Resolver, t: Z, excludeImplied: B): (ISZ[Z], B) = {
    val (specs, specificsResolved) = Derived.ownedSpecializationsChecked(r, t)
    var out: ISZ[Z] = for (s <- specs) yield r.refValue(s, Feat.Specialization_general)
    if (!excludeImplied) {
      out = out ++ Implied.implicitGeneralTypes(r, t)
    }
    return (out, specificsResolved)
  }

  /** TypeUtil.getGeneralTypesOf: the supertypes, then a feature's last chaining feature (unless skip is one of its
    * chainings). With the implied ones and no skip, they are kept (r.generalTypes, with t's stamp) when every one
    * resolved, the specific type of every owned specialization of t resolved when it was read for them
    * (supertypesChecked: it is not read again, which could resolve one that failed, after the file changed while they
    * were computed) and computing the implied ones would do nothing (Implied.isSettled), and read from there while
    * t's stamp is the same: they depend on t's owned specializations and chainings and their references (a resolved
    * reference stays resolved; one that failed may resolve when tried again, with no change to the stamp, hence
    * nothing is kept while one has failed) and on t's implied state, a change to any of which changes the stamp. */
  def generalTypesOf(r: Resolver, t: Z, excludeImplied: B, skip: Z): ISZ[Z] = {
    val keep = !excludeImplied && skip < 0
    val stamp = r.md.stampOf(t)
    if (keep) {
      r.generalTypes.get(t) match {
        case Some((s, gs)) =>
          if (s == stamp) {
            return gs
          }
        case _ =>
      }
    }
    val (supertypes, specificsResolved) = supertypesChecked(r, t, excludeImplied)
    var out = supertypes
    var complete = specificsResolved
    if (Derived.isA(r, t, Cls.Feature)) {
      val chs = Derived.ownedFeatureChainings(r, t)
      if (chs.nonEmpty && !ops.ISZOps(chs).contains(skip)) {
        val last = r.refValue(chs(chs.size - 1), Feat.FeatureChaining_chainingFeature)
        if (last >= 0) {
          out = out :+ last
        } else {
          complete = F
        }
      }
    }
    if (keep && complete && allResolved(out) && Implied.isSettled(r, t) && r.md.stampOf(t) == stamp) {
      r.generalTypes.put(t, (stamp, out))
    }
    return out
  }

  /** Whether no element of gs is -1 (one that did not resolve). */
  @pure def allResolved(gs: ISZ[Z]): B = {
    var i: Z = 0
    while (i < gs.size) {
      if (gs(i) < 0) {
        return F
      }
      i = i + 1
    }
    return T
  }

  /** Type.supertypes(excludeImplied) (Type_supertypes: TypeUtil.getSupertypesOf); for a feature
    * (Feature_supertypes), then its feature target (its last chaining feature) if that is not the feature itself. */
  def supertypesOperation(r: Resolver, t: Z, excludeImplied: B): ISZ[Z] = {
    val out = supertypesOf(r, t, excludeImplied)
    if (Derived.isA(r, t, Cls.Feature)) {
      val target = Naming.basicFeatureOf(r, t)
      if (target != t) {
        return out :+ target
      }
    }
    return out
  }

  /** Type_allSupertypes: the supertypes (Type.supertypes(false)), depth first, each once. */
  def allSupertypes(r: Resolver, t: Z): ISZ[Z] = {
    val visited = Scopes.newSet
    return allSupertypesFrom(r, t, visited)
  }

  def allSupertypesFrom(r: Resolver, t: Z, visited: ZSet): ISZ[Z] = {
    var out = ISZ[Z]()
    for (s <- supertypesOperation(r, t, F) if s >= 0 && !visited.contains(s)) {
      visited.add(s)
      out = (out :+ s) ++ allSupertypesFrom(r, s, visited)
    }
    return out
  }

  /** TypeAdapter.getNonPrivateMembership: public, then protected (owned and imported), then inherited memberships. */
  def nonPrivateMembership(r: Resolver, t: Z, excludedNamespaces: ZSet, excludedTypes: ZSet, excludeImplied: B): ISZ[Z] = {
    var out = membershipsOfVisibility(r = r, ns = t, visibility = VisibilityKind.PUBLIC, excluded = excludedNamespaces)
    out = addAllUnique(r, out, membershipsOfVisibility(r = r, ns = t, visibility = VisibilityKind.PROTECTED,
      excluded = excludedNamespaces))
    out = addAllUnique(r, out, inheritedMemberships(r = r, t = t, excludedNamespaces = excludedNamespaces,
      excludedTypes = excludedTypes, excludeImplied = excludeImplied))
    return out
  }

  /** TypeAdapter.addNonPrivateMembership: unless t is excluded, its non-private memberships computed again (and
    * kept); the kept ones, if any, added to acc. */
  def addNonPrivateMembership(r: Resolver, t: Z, acc: ISZ[Z], excludedNamespaces: ZSet, excludedTypes: ZSet,
                              excludeImplied: B): ISZ[Z] = {
    if (!excludedTypes.contains(t)) {
      // computed before the cache is read again: the computation fills the cache for other types
      val np = nonPrivateMembership(r = r, t = t, excludedNamespaces = excludedNamespaces,
        excludedTypes = excludedTypes, excludeImplied = excludeImplied)
      r.nonPrivateCache.put(t, np)
    }
    r.nonPrivateCache.get(t) match {
      case Some(np) => return addAllUnique(r, acc, np)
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
    for (general <- generalTypesOf(r = r, t = t, excludeImplied = excludeImplied, skip = -1) if general >= 0) {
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
    r.redefinedByTypeCache.put(t, x)
    return x
  }

  /** TypeAdapter.removeRedefinedFeatures: without the memberships of features that redefine a feature the type
    * redefines, then without those whose member another membership's member redefines. The features redefined are
    * gathered in a buffer, then checked with the resolver's scratch set once nothing more is called (the member
    * elements are read again first, as the pilot does after the loop). */
  def removeRedefinedFeatures(r: Resolver, t: Z, memberships: ISZ[Z]): ISZ[Z] = {
    val byType = featuresRedefinedByType(r, t)
    val kept = Buffer.create[Z]()
    val allRedefined = Buffer.create[Z]()
    for (m <- memberships) {
      val me = Derived.memberElement(r, m)
      if (Derived.isA(r, me, Cls.Feature)) {
        val rs = Redefinitions.allRedefinedFeaturesOf(r, me)
        if (!ops.ISZOps(byType).exists((x: Z) => ops.ISZOps(rs).contains(x))) {
          kept.append(m)
        }
        for (x <- rs if x != me) {
          allRedefined.append(x)
        }
      } else {
        kept.append(m)
      }
    }
    val keptIS = kept.toIS
    val elements: ISZ[Z] = for (m <- keptIS) yield Derived.memberElement(r, m)
    // allRedefined.contains: negative numbers (proxies) by search, the others in the scratch set (left empty)
    val redefined = allRedefined.toIS
    val negatives: ISZ[Z] = for (x <- redefined if x < 0) yield x
    for (x <- redefined if x >= 0) {
      r.scratch.add(x)
    }
    val out: ISZ[Z] = for (i <- keptIS.indices
                           if !(if (elements(i) < 0) ops.ISZOps(negatives).contains(elements(i))
                                else r.scratch.contains(elements(i)))) yield keptIS(i)
    for (x <- redefined if x >= 0) {
      r.scratch.remove(x)
    }
    return out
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
    r.inheritedCache.put(t, x)
    return x
  }

  /** TypeAdapter.getFeatureMembership (cached): the owned feature memberships, then the inherited ones owned by a
    * supertype. */
  def featureMembership(r: Resolver, t: Z): ISZ[Z] = {
    r.featureMembershipCache.get(t) match {
      case Some(x) => return x
      case _ =>
    }
    val owned: ISZ[Z] = for (m <- Derived.ownedMemberships(r, t) if Derived.isA(r, m, Cls.FeatureMembership)) yield m
    val supers = allSupertypes(r, t)
    val inherited: ISZ[Z] = for (m <- inheritedMembership(r, t)
                                 if Derived.isA(r, m, Cls.FeatureMembership) &&
                                   ops.ISZOps(supers).contains(Derived.membershipOwningNamespace(r, m))) yield m
    val out = addAllUnique(r, owned, inherited)
    r.featureMembershipCache.put(t, out)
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

  // ---------------------------------------------------------------- types (FeatureAdapter)

  /** Feature.type (FeatureAdapter.getAllTypes, cached until the feature's caches are cleared): its types and those
    * of its typing features, each once, without the ones another of them specializes. */
  def typesOf(r: Resolver, f: Z): ISZ[Z] = {
    r.typesCache.get(f) match {
      case Some(ts) => return ts
      case _ =>
    }
    // a unique list, as the pilot's: a type added again is not
    var types = addAllUnique(r, ISZ(), collectTypes(r, f, Scopes.newSet))
    // removeRedundantTypes, from the last
    var i = types.size - 1
    while (i >= 0) {
      val typ = types(i)
      if (ops.ISZOps(types).exists((o: Z) => o != typ && Transform.specializes(r = r, sub = o, sup = typ, visited = Scopes.newSet))) {
        types = ops.ISZOps(types).slice(0, i) ++ ops.ISZOps(types).slice(i + 1, types.size)
      }
      i = i - 1
    }
    r.typesCache.put(f, types)
    return types
  }

  /** FeatureAdapter.getTypes: after the implicit general types are computed, the owned typings' types and the
    * implied typings, then the types of each typing feature not visited. */
  def collectTypes(r: Resolver, f: Z, visited: ZSet): ISZ[Z] = {
    visited.add(f)
    Implied.computeImplicitGeneralTypes(r, f)
    var out = ISZ[Z]()
    for (x <- Implied.ownedTypingTypes(r, f) if x >= 0) {
      out = out :+ x
    }
    out = out ++ Implied.implicitGeneralTypesOfKind(r, f, Cls.FeatureTyping)
    for (tf <- typingFeatures(r, f) if tf >= 0 && !visited.contains(tf)) {
      out = out ++ collectTypes(r, tf, visited)
    }
    return out
  }

  /** Feature.typingFeatures: unless conjugated, its subsetted features that are not crossed, then its last chaining
    * feature; if conjugated, its original type if a feature. */
  def typingFeatures(r: Resolver, f: Z): ISZ[Z] = {
    val conjugator = Derived.ownedConjugator(r, f)
    if (conjugator >= 0) {
      val original = r.refValue(conjugator, Feat.Conjugation_originalType)
      return if (Derived.isA(r, original, Cls.Feature)) ISZ(original) else ISZ()
    }
    var out = subsettedNotCrossedFeatures(r, f)
    val chaining = Usages.chainingFeaturesOf(r, f)
    if (chaining.nonEmpty && !ops.ISZOps(out).contains(chaining(chaining.size - 1))) {
      out = out :+ chaining(chaining.size - 1)
    }
    return out
  }

  /** FeatureAdapter.getSubsettedNotCrossedFeatures: after the implicit general types are computed, the subsetted
    * features of the owned subsettings that are not cross subsettings, then the implied subsettings, reference
    * subsettings and redefinitions. */
  def subsettedNotCrossedFeatures(r: Resolver, f: Z): ISZ[Z] = {
    Implied.computeImplicitGeneralTypes(r, f)
    var out = ISZ[Z]()
    for (s <- Derived.ownedSpecializations(r, f)
         if Derived.isA(r, s, Cls.Subsetting) && !Derived.isA(r, s, Cls.CrossSubsetting)) {
      val x = r.refValue(s, Feat.Subsetting_subsettedFeature)
      if (x >= 0) {
        out = out :+ x
      }
    }
    return out ++ Implied.implicitGeneralTypesOnly(r, f, Cls.Subsetting) ++
      Implied.implicitGeneralTypesOnly(r, f, Cls.ReferenceSubsetting) ++
      Implied.implicitGeneralTypesOnly(r, f, Cls.Redefinition)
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
    for (general <- generalTypesOf(r = r, t = t, excludeImplied = F,
      skip = -1) if general >= 0 && !visited.contains(general)) {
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

  /** isComputeRedefinitions, by the adapter's override: ActionUsageAdapter's (a state's or transition's action: the
    * flag alone), else FeatureAdapter's. */
  def isComputeRedefinitions(r: Resolver, f: Z): B = {
    val s = Implied.state(r, f)
    if (Adapters.adapterIs(r, f, Cls.ActionUsage) && redefinedActionFeature(r, f).nonEmpty) {
      // ActionUsageAdapter: a state's or transition's action always gets its redefinition (the flag alone)
      return s.computeRedefinitions
    }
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

  /** FeatureAdapter.addComputedRedefinitions: once (until forced again), the implied redefinitions recomputed: an
    * assignment action's feature write types, then the redefinitions. */
  def addComputedRedefinitions(r: Resolver, f: Z, skip: Z): Unit = {
    if (isComputeRedefinitions(r, f)) {
      Implied.removeImplicitGeneralType(r, f, Cls.Redefinition)
      Implied.setState(r, f, Implied.state(r, f)(computeRedefinitions = F))
      addFeatureWriteTypes(r, f)
      addRedefinitions(r, f, skip)
    }
  }

  /** FeatureAdapter.addFeatureWriteTypes: a starting-at feature redefines the library's startingAt; an accessed
    * feature redefines the library's accessedFeature and the assignment's referent. */
  def addFeatureWriteTypes(r: Resolver, f: Z): Unit = {
    val c = r.md.classOf(f)
    if (isStartingAtFeature(r, f)) {
      Implied.addDefaultGeneralTypeNamed(r = r, g = f, kind = Cls.Redefinition,
        name = Adapters.defaultSupertypeFor(c, "startingAt"))
    } else if (isAccessedFeature(r, f)) {
      Implied.addDefaultGeneralTypeNamed(r = r, g = f, kind = Cls.Redefinition,
        name = Adapters.defaultSupertypeFor(c, "accessedFeature"))
      val action = ownerOf(r, ownerOf(r, ownerOf(r, f)))
      val referent = assignmentReferent(r, action)
      if (referent >= 0) {
        Implied.addImplicitGeneralType(r = r, g = f, kind = Cls.Redefinition, general = referent)
      }
    }
  }

  /** Element.owner: the owning related element of its owning relationship (-1: none, as for a root). */
  @pure def ownerOf(r: Resolver, g: Z): Z = {
    if (g < 0) {
      return -1
    }
    val rel = Derived.owningRelationship(r, g)
    return if (rel < 0) -1 else Derived.owningRelatedElement(r, rel)
  }

  /** FeatureAdapter.isStartingAtFeature: owned by a feature that is the first parameter of the assignment action
    * owning it. */
  def isStartingAtFeature(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    if (Derived.isA(r, o, Cls.Feature)) {
      val action = Derived.owningType(r, o)
      if (Derived.isA(r, action, Cls.AssignmentActionUsage)) {
        val ps = directedFeatureOf(r, action)
        return ps.nonEmpty && ps(0) == o
      }
    }
    return F
  }

  /** FeatureAdapter.isAccessedFeature: the first owned feature of a starting-at feature. */
  def isAccessedFeature(r: Resolver, f: Z): B = {
    val o = Derived.owningType(r, f)
    if (Derived.isA(r, o, Cls.Feature) && isStartingAtFeature(r, o)) {
      val fs = ownedFeatures(r, o)
      return fs.nonEmpty && fs(0) == f
    }
    return F
  }

  /** AssignmentActionUsage.referent: the first member, through a membership that is not a feature membership, that
    * is a feature but not a metadata feature. */
  def assignmentReferent(r: Resolver, action: Z): Z = {
    if (!Derived.isA(r, action, Cls.AssignmentActionUsage)) {
      return -1
    }
    for (m <- Derived.ownedMemberships(r, action) if !Derived.isA(r, m, Cls.FeatureMembership)) {
      val e = Derived.memberElement(r, m)
      if (Derived.isA(r, e, Cls.Feature) && !Derived.isA(r, e, Cls.MetadataFeature)) {
        return e
      }
    }
    return -1
  }

  /** addRedefinitions, by the adapter's override: PayloadFeatureAdapter's (the library's Transfer::payload only);
    * ReferenceUsageAdapter's (a transition's link feature redefines TransitionPerformance::transitionLink, else as a
    * feature); RenderingUsageAdapter's (as a feature, then a view rendering redefines the library's view
    * rendering); else FeatureAdapter's. */
  def addRedefinitions(r: Resolver, f: Z, skip: Z): Unit = {
    if (Adapters.adapterIs(r, f, Cls.PayloadFeature)) {
      Implied.addDefaultGeneralTypeNamed(r = r, g = f, kind = Cls.Redefinition,
        name = Adapters.defaultSupertypeFor(r.md.classOf(f), "payload"))
      return
    }
    if (Adapters.adapterIs(r, f, Cls.ReferenceUsage)) {
      val t = Derived.owningType(r, f)
      if (Derived.isA(r, t, Cls.TransitionUsage) && f == transitionLinkFeatureOf(r, t)) {
        Implied.addDefaultGeneralTypeNamed(r = r, g = f, kind = Cls.Redefinition, name = Some(transitionLinkFeature))
        return
      }
    }
    featureAddRedefinitions(r, f, skip)
    if (Adapters.adapterIs(r, f, Cls.RenderingUsage) &&
      Derived.isA(r, Derived.owningRelationship(r, f), Cls.ViewRenderingMembership)) {
      Implied.addDefaultGeneralTypeNamed(r = r, g = f, kind = Cls.Redefinition,
        name = Adapters.defaultSupertypeFor(r.md.classOf(f), "viewRendering"))
    }
  }

  /** ReferenceUsageAdapter.TRANSITION_LINK_FEATURE */
  val transitionLinkFeature: String = "TransitionPerformances::TransitionPerformance::transitionLink"

  /** UsageUtil.getTransitionLinkFeatureOf: the feature of the first owned feature membership that is neither a
    * transition feature membership nor a parameter membership. */
  def transitionLinkFeatureOf(r: Resolver, t: Z): Z = {
    for (m <- Derived.ownedMemberships(r, t) if Derived.isA(r, m, Cls.FeatureMembership) &&
      !Derived.isA(r, m, Cls.TransitionFeatureMembership) && !Derived.isA(r, m, Cls.ParameterMembership)) {
      return Derived.ownedMemberFeature(r, m)
    }
    return -1
  }

  /** FeatureAdapter.addRedefinitions: the feature at the same index among the relevant features of each general
    * type of the owning type (getGeneralTypes, with ExpressionAdapter's override for transition guards). */
  def featureAddRedefinitions(r: Resolver, f: Z, skip: Z): Unit = {
    val typ = Derived.owningType(r, f)
    if (typ >= 0) {
      val own = relevantFeatures(r, f, typ)
      val i = ops.ISZOps(own).indexOf(f)
      if (i < own.size) {
        // getGeneralTypes: ExpressionAdapter's, for a transition guard in its owning type, the library default of the
        // type's class; else the general types, each once
        var generals = ISZ[Z]()
        if (Adapters.adapterIs(r, f, Cls.Expression) && isTransitionGuard(r, f)) {
          val base: Z = Adapters.defaultSupertypeFor(r.md.classOf(typ), "base") match {
            case Some(n) => Implied.libraryType(r, ISZ(n))
            case _ => -1
          }
          generals = ISZ(base)
        } else {
          for (g <- generalTypesOf(r = r, t = typ, excludeImplied = F, skip = skip) if !ops.ISZOps(generals).contains(g)) {
            generals = generals :+ g
          }
        }
        for (general <- generals) {
          val features = relevantFeatures(r, f, general)
          if (i < features.size) {
            val redefined = features(i)
            if (redefined >= 0 && redefined != f) {
              Implied.addImplicitGeneralType(r = r, g = f, kind = Cls.Redefinition, general = redefined)
            }
          }
        }
      }
    }
  }

  val relevantFeaturesOverrides: ISZ[Z] = ISZ(Cls.ActionUsage, Cls.Expression, Cls.Multiplicity, Cls.RequirementUsage,
    Cls.Feature)

  /** getRelevantFeatures, by the adapter's override. */
  def relevantFeatures(r: Resolver, f: Z, typ: Z): ISZ[Z] = {
    return relevantFeaturesFrom(r = r, f = f, typ = typ, from = Adapters.adapterClassOf(r.md.classOf(f)))
  }

  /** getRelevantFeatures as the first override from adapter class from up: ActionUsageAdapter's (a state's or
    * transition's action: itself in its owning type, else the library feature for its kind), ExpressionAdapter's (a
    * transition guard: itself, else TransitionPerformance::guard; none for an expression owned by a feature value),
    * MultiplicityAdapter's (none), RequirementUsageAdapter's (an objective: the owned objective of its owning type,
    * else the objective of a case), else FeatureAdapter's. A missing one is -1, as the pilot's null. */
  def relevantFeaturesFrom(r: Resolver, f: Z, typ: Z, from: Z): ISZ[Z] = {
    val a = Adapters.overridingFrom(from, relevantFeaturesOverrides)
    val o = Derived.owningType(r, f)
    if (a == Cls.ActionUsage) {
      redefinedActionFeature(r, f) match {
        case Some(n) => return if (typ == o) ISZ(f) else ISZ(Implied.libraryType(r, ISZ(n)))
        case _ => return relevantFeaturesFrom(r = r, f = f, typ = typ, from = Adapters.parentOf(a))
      }
    } else if (a == Cls.Expression) {
      if (isTransitionGuard(r, f)) {
        return if (typ == o) ISZ(f) else ISZ(Implied.libraryType(r, ISZ(expressionGuardFeature)))
      } else if (Derived.isA(r, o, Cls.FeatureValue)) {
        return ISZ()
      }
      return relevantFeaturesFrom(r = r, f = f, typ = typ, from = Adapters.parentOf(a))
    } else if (a == Cls.Multiplicity) {
      return ISZ()
    } else if (a == Cls.RequirementUsage) {
      if (Derived.isA(r, Derived.owningRelationship(r, f), Cls.ObjectiveMembership)) {
        return if (typ == o) ISZ(ownedObjectiveRequirementOf(r, typ)) else ISZ(objectiveRequirementOf(r, typ))
      }
      return relevantFeaturesFrom(r = r, f = f, typ = typ, from = Adapters.parentOf(a))
    }
    return featureRelevantFeatures(r, f, typ)
  }

  /** ExpressionAdapter.EXPRESSION_GUARD_FEATURE */
  val expressionGuardFeature: String = "TransitionPerformances::TransitionPerformance::guard"

  /** ExpressionUtil.isTransitionGuard: owned through a transition feature membership of kind guard. */
  def isTransitionGuard(r: Resolver, e: Z): B = {
    val m = Derived.owningRelationship(r, e)
    return Derived.isA(r, m, Cls.TransitionFeatureMembership) &&
      enumLiteral(r, m, Feat.TransitionFeatureMembership_kind) == TransitionFeatureKind.GUARD
  }

  /** An enum attribute's literal number (-1: none). */
  @pure def enumLiteral(r: Resolver, g: Z, f: Z): Z = {
    r.md.value(g, f) match {
      case Some(v: Value.Enum) => return v.literal
      case _ => return -1
    }
  }

  /** ActionUsageAdapter.getRedefinedFeature: for an action owned through a state subaction membership or a
    * transition feature membership, the library feature for its kind (entry, do, exit; trigger, guard, effect). */
  def redefinedActionFeature(r: Resolver, f: Z): Option[String] = {
    val m = Derived.owningRelationship(r, f)
    val kind: Option[String] =
      if (Derived.isA(r, m, Cls.StateSubactionMembership))
        enumName(ISZ("entry", "do", "exit"), enumLiteral(r, m, Feat.StateSubactionMembership_kind))
      else if (Derived.isA(r, m, Cls.TransitionFeatureMembership))
        enumName(ISZ("trigger", "guard", "effect"), enumLiteral(r, m, Feat.TransitionFeatureMembership_kind))
      else None()
    kind match {
      case Some(k) => return Adapters.defaultSupertypeFor(r.md.classOf(f), k)
      case _ => return None()
    }
  }

  @strictpure def enumName(names: ISZ[String], literal: Z): Option[String] =
    if (0 <= literal && literal < names.size) Some(names(literal)) else None()

  /** UsageUtil.getOwnedObjectiveRequirementOf: of the type (a feature's target), the first owned feature through an
    * objective membership. */
  def ownedObjectiveRequirementOf(r: Resolver, t0: Z): Z = {
    val t: Z = if (Derived.isA(r, t0, Cls.Feature)) Naming.basicFeatureOf(r, t0) else t0
    for (m <- Derived.ownedMemberships(r, t) if Derived.isA(r, m, Cls.ObjectiveMembership)) {
      return Derived.ownedMemberFeature(r, m)
    }
    return -1
  }

  /** UsageUtil.getObjectiveRequirementOf: of a case definition or usage (a feature's target), the first feature
    * through an objective membership, owned or inherited. */
  def objectiveRequirementOf(r: Resolver, t0: Z): Z = {
    val t: Z = if (Derived.isA(r, t0, Cls.Feature)) Naming.basicFeatureOf(r, t0) else t0
    if (!(Derived.isA(r, t, Cls.CaseDefinition) || Derived.isA(r, t, Cls.CaseUsage))) {
      return -1
    }
    val fs = Usages.featuresByMembershipIn(r, t, Cls.ObjectiveMembership)
    return if (fs.isEmpty) -1 else fs(0)
  }

  /** FeatureAdapter.getRelevantFeatures: an end's ends, a constructor result's features, a parameter's
    * parameters; else none. */
  def featureRelevantFeatures(r: Resolver, f: Z, typ: Z): ISZ[Z] = {
    if (typ < 0) {
      return ISZ()
    } else if (Derived.bool(r, f, Feat.Feature_isEnd)) {
      return if (Derived.owningType(r, f) == typ) for (x <- ownedFeatures(r, typ) if Derived.bool(r, x, Feat.Feature_isEnd)) yield x
        else endFeatureOf(r, typ)
    } else if (isConstructorResult(r, Derived.owningType(r, f))) {
      // getConstructorRelevantFeatures: the result's own features; of the instantiated type, its public features
      val o = Derived.owningType(r, f)
      if (o == typ) {
        return ownedFeatures(r, typ)
      }
      val instantiated = Implied.instantiatedType(r, Derived.owningNamespace(r, o))
      return if (typ != instantiated) ISZ()
        else for (x <- featureOf(r, instantiated)
                  if Derived.visibility(r, Derived.owningRelationship(r, x)) == VisibilityKind.PUBLIC) yield x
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
