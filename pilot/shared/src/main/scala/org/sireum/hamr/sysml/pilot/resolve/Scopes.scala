// #Sireum
/*****************************************************************************
 * SysML 2 Pilot Implementation
 * Copyright (c) 2018 IncQuery Labs Ltd.
 * Copyright (c) 2018-2026 Model Driven Solutions, Inc.
 * Copyright (c) 2024 Budapest University of Technology and Economics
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
 * KerML/SysML front end: org.omg.kerml.xtext/.../scoping/KerMLScopeProvider.xtend, KerMLScope.xtend,
 * org.omg.sysml.xtext/.../scoping/SysMLScopeProvider.xtend, the TransitionUsage_succession delegate,
 * KerMLGlobalScope.xtend and KerMLGlobalScopeProvider.xtend (each (c) 2018 IncQuery Labs Ltd., 2018-2026 Model
 * Driven Solutions, Inc., 2024 Budapest University of Technology and Economics, 2026 Obeo, as stated in each),
 * with Xtext's DefaultLinkingService.getLinkedObjects and DefaultGlobalScopeProvider (the context resource is left
 * out of the global scope) (Eclipse Xtext, Eclipse Public License 2.0). Changed: a scope is a chain of frames
 * (datatypes) and a search's state is a record (Search); sets shared by a search are records (ZSet).
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, VisibilityKind}

/** A KerMLScope's fixed fields: the namespace searched, the type of element wanted (a class; Membership wants
  * memberships), and the flags and elements of KerMLScope's constructor (-1 for null). */
@datatype class ScopeFrame(val ns: Z,
                           val referenceType: Z,
                           val isInsideScope: B,
                           val isFirstScope: B,
                           val isRedefinition: B,
                           val element: Z,
                           val skip: Z)

/** A scope: its frames, innermost first (each one's parent is the next), and whether the outermost one's parent is
  * the global scope (for file file), or no scope. */
@datatype class ScopeChain(val frames: ISZ[ScopeFrame], val global: B, val file: Z)

/** A mutable set of elements, shared by the calls of one search (the pilot's Java sets). */
@record class ZSet(var s: HashSet[Z]) {
  @pure def contains(x: Z): B = { return s.contains(x) }
  def add(x: Z): Unit = { s = s + x }
  def remove(x: Z): Unit = { s = s - x }
}

/** A KerMLScope's search state (reset by resolveInScope, but isShadowing and importingPackages, which are kept by
  * the scope). */
@record class Search(var targetqn: Option[QName],
                     var findFirst: B,
                     var elements: HashSMap[QName, ISZ[Z]],
                     var visitedqns: HashSet[QName],
                     var isShadowing: B,
                     var importingPackages: HashSet[Z])

object Scopes {

  @strictpure def newSet: ZSet = ZSet(HashSet.empty)

  // ---------------------------------------------------------------- linking

  /** DefaultLinkingService.getLinkedObjects: the element (or membership) that a reference's text names (converted by
    * its resource's language's qualified name converter), looked up in the scope for its context element and
    * reference feature; -1 if none. */
  def linkedObject(r: Resolver, context: Z, feature: Z, spelling: String): Z = {
    // the converter of the resource's language
    val k = r.md.fileOf(context)
    val isSysML = k >= 0 && r.md.isSysML(k)
    val qn: QName = if (isSysML) Names.toQualifiedNameSysML(spelling) else Names.toQualifiedName(spelling)
    getScope(r, context, feature) match {
      case Some(chain) => return getSingleElement(r = r, chain = chain, i = 0, name = qn)
      case _ => return -1
    }
  }

  // ---------------------------------------------------------------- KerMLScopeProvider

  /** The scope provider of the context's resource's language: SysML's (SysMLScopeProvider.getScope) starts the
    * search for a transition's source and target outside the transition; otherwise KerML's. */
  def getScope(r: Resolver, context: Z, reference: Z): Option[ScopeChain] = {
    val k = r.md.fileOf(context)
    if (k >= 0 && r.md.isSysML(k)) {
      val relationship = featureRelationship(r, context)
      if (Derived.isA(r, relationship, Cls.Membership)) {
        // a transition's source: its first membership that is not a feature membership
        val ns = Derived.membershipOwningNamespace(r, relationship)
        if (Derived.isA(r, ns, Cls.TransitionUsage)) {
          val first = ops.ISZOps(Derived.ownedMemberships(r, ns)).filter((m: Z) => !Derived.isA(r, m, Cls.FeatureMembership))
          if (first.nonEmpty && first(0) == relationship) {
            return scopeOwningNamespace(r = r, element = ns, context = context, reference = reference)
          }
        }
      } else if (Derived.isA(r, relationship, Cls.ReferenceSubsetting)) {
        // a transition's target: the second end of its succession
        val owningFeature = Derived.owningRelatedElement(r, relationship)
        val owningType = Derived.owningType(r, owningFeature)
        if (Derived.isA(r, owningType, Cls.SuccessionAsUsage) &&
          ops.ISZOps(ownedEndFeatures(r, owningType)).indexOf(owningFeature) == 1) {
          val outer = Derived.owningNamespace(r, owningType)
          if (Derived.isA(r, outer, Cls.TransitionUsage) && succession(r, outer) == owningType) {
            return scopeOwningNamespace(r = r, element = outer, context = context, reference = reference)
          }
        }
      }
    }
    return kermlScope(r, context, reference)
  }

  /** SysMLScopeProvider.featureRelationship: for the first feature chaining of a chain, the chained feature's owning
    * relationship; else the context. */
  @pure def featureRelationship(r: Resolver, context: Z): Z = {
    if (Derived.isA(r, context, Cls.FeatureChaining)) {
      val featureChained = Derived.featureChained(r, context)
      val i = ops.ISZOps(Derived.ownedFeatureChainings(r, featureChained)).indexOf(context)
      if (i <= 0) {
        return Derived.owningRelationship(r, featureChained)
      }
    }
    return context
  }

  /** Type.ownedEndFeature: the owned features that are ends. */
  @pure def ownedEndFeatures(r: Resolver, typ: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (m <- Derived.ownedRelationships(r, typ) if Derived.isA(r, m, Cls.FeatureMembership)) {
      val rs = Derived.ownedRelatedElements(r, m)
      if (rs.nonEmpty && Derived.isA(r, rs(0), Cls.Feature) && Derived.bool(r, rs(0), Feat.Feature_isEnd)) {
        out = out :+ rs(0)
      }
    }
    return out
  }

  /** TransitionUsage_succession: the first owned member that is a succession. */
  @pure def succession(r: Resolver, transition: Z): Z = {
    for (m <- Derived.ownedMemberships(r, transition) if Derived.isA(r, m, Cls.OwningMembership)) {
      val e = Derived.ownedMemberElement(r, m)
      if (Derived.isA(r, e, Cls.Succession)) {
        return e
      }
    }
    return -1
  }

  /** KerMLScopeProvider.getScope: where the search for a reference starts, by the kind of its context. */
  def kermlScope(r: Resolver, context: Z, reference: Z): Option[ScopeChain] = {
    if (Derived.isA(r, context, Cls.Conjugation)) {
      return scopeOwningNamespace(r = r, element = r.md.containerOf(context), context = context, reference = reference)
    } else if (Derived.isA(r, context, Cls.ReferenceSubsetting)) {
      // referencingFeature: the feature that owns the reference subsetting
      val referencingFeature = Derived.owningRelatedElement(r, context)
      val owningType = Derived.owningType(r, referencingFeature)
      if (referencingFeature >= 0 && Derived.bool(r, referencingFeature, Feat.Feature_isEnd) && Derived.isA(r, owningType, Cls.Connector)) {
        return scopeOwningNamespace(r = r, element = owningType, context = context, reference = reference)
      } else {
        return scopeOwningNamespace(r = r, element = r.md.containerOf(context), context = context,
          reference = reference)
      }
    } else if (Derived.isA(r, context, Cls.FeatureTyping)) {
      return scopeNonExpressionNamespace(r = r, element = r.md.containerOf(context), context = context,
        reference = reference)
    } else if (Derived.isA(r, context, Cls.Specialization)) {
      return scopeOwningNamespace(r = r, element = r.md.containerOf(context), context = context, reference = reference)
    } else if (Derived.isA(r, context, Cls.FeatureChaining)) {
      return scopeFeatureChaining(r, context, reference)
    } else if (Derived.isA(r, context, Cls.Membership)) {
      return scopeRelativeNamespace(r = r, element = context, ns = Derived.membershipOwningNamespace(r, context),
        context = context, reference = reference)
    } else if (Derived.isA(r, context, Cls.Import)) {
      return scopeNamespace(r = r, element = context, ns = Derived.membershipOwningNamespace(r, context),
        context = context, reference = reference, isInsideScope = T)
    } else if (Derived.isA(r, context, Cls.Namespace)) {
      return Some(scopeFor(r = r, pack = context, reference = reference, element = -1, isInsideScope = T,
        isFirstScope = T, isRedefinition = F, skip = -1))
    } else {
      return scopeOwningNamespace(r = r, element = context, context = context, reference = reference)
    }
  }

  /** KerMLScopeProvider.scope_featureChaining */
  def scopeFeatureChaining(r: Resolver, ch: Z, reference: Z): Option[ScopeChain] = {
    var featureChained = Derived.featureChained(r, ch)
    val chainings = Derived.ownedFeatureChainings(r, featureChained)
    val i = ops.ISZOps(chainings).indexOf(ch)
    if (i <= 0) {
      val owningRelationship = Derived.owningRelationship(r, featureChained)
      var owningNamespace = Derived.owningNamespace(r, featureChained)
      if (Derived.isA(r, owningRelationship, Cls.Subsetting)) {
        // subsettingFeature (derived as the owning feature where a derived feature redefines it)
        val sf = r.refValue(owningRelationship, Feat.Subsetting_subsettingFeature)
        val owner = Derived.owningRelatedElement(r, owningRelationship)
        featureChained = if (sf >= 0) sf else if (Derived.isA(r, owner, Cls.Feature)) owner else -1
        owningNamespace = Derived.owningNamespace(r, featureChained)
        if (Derived.isA(r, owningNamespace, Cls.Connector) && Derived.isA(r, owningRelationship, Cls.ReferenceSubsetting)) {
          featureChained = owningNamespace
        }
      }
      return scopeRelativeNamespace(r = r, element = featureChained, ns = owningNamespace,
        context = owningRelationship, reference = reference)
    } else {
      val previous = r.refValue(chainings(i - 1), Feat.FeatureChaining_chainingFeature)
      return scopeNamespace(r = r, element = ch, ns = previous, context = ch, reference = reference, isInsideScope = F)
    }
  }

  def scopeOwningNamespace(r: Resolver, element: Z, context: Z, reference: Z): Option[ScopeChain] = {
    return scopeNamespace(r = r, element = element, ns = Derived.parentNamespaceOf(r, element), context = context,
      reference = reference, isInsideScope = T)
  }

  def scopeNonExpressionNamespace(r: Resolver, element: Z, context: Z, reference: Z): Option[ScopeChain] = {
    return scopeNamespace(r = r, element = element, ns = Derived.nonExpressionNamespaceFor(r, element),
      context = context, reference = reference, isInsideScope = T)
  }

  /** KerMLScopeProvider.scope_Namespace. With no namespace, the pilot falls back to Xtext's default scope, which
    * finds nothing here. */
  def scopeNamespace(r: Resolver, element: Z, ns: Z, context: Z, reference: Z, isInsideScope: B): Option[ScopeChain] = {
    if (ns < 0) {
      return None()
    }
    val isRedefinition = Derived.isA(r, context, Cls.Redefinition) &&
      (reference == Feat.Redefinition_redefinedFeature || reference == Feat.FeatureChaining_chainingFeature)
    return Some(scopeFor(r = r, pack = ns, reference = reference, element = element, isInsideScope = isInsideScope,
      isFirstScope = T, isRedefinition = isRedefinition, skip = context))
  }

  /** KerMLScopeProvider.scope_relativeNamespace: in the namespace NamespaceUtil.getRelativeNamespaceFor gives (the
    * result of an assignment's target or a feature chain expression's first argument), not inside its enclosing
    * namespaces; else as scope_nonExpressionNamespace. */
  def scopeRelativeNamespace(r: Resolver, element: Z, ns: Z, context: Z, reference: Z): Option[ScopeChain] = {
    val rel = Expressions.relativeNamespaceFor(r, ns)
    if (rel < 0) {
      return scopeNonExpressionNamespace(r = r, element = element, context = context, reference = reference)
    } else {
      return scopeNamespace(r = r, element = element, ns = rel, context = context, reference = reference,
        isInsideScope = F)
    }
  }

  /** KerMLScopeProvider.scopeFor: a scope for namespace pack, inside the scopes of its enclosing namespaces (and
    * the global scope) if isInsideScope. */
  def scopeFor(r: Resolver, pack: Z, reference: Z, element: Z, isInsideScope: B, isFirstScope: B, isRedefinition: B,
               skip: Z): ScopeChain = {
    val frame = ScopeFrame(ns = pack, referenceType = r.t.features(reference).typ, isInsideScope = isInsideScope,
      isFirstScope = isFirstScope, isRedefinition = isRedefinition, element = element, skip = skip)
    if (!isInsideScope) {
      return ScopeChain(ISZ(frame), F, -1)
    }
    val parent = Derived.parentNamespaceOf(r, pack)
    if (parent < 0) {
      return ScopeChain(ISZ(frame), T, r.md.fileOf(pack))
    }
    val outer = scopeFor(r = r, pack = parent, reference = reference, element = element, isInsideScope = T,
      isFirstScope = F, isRedefinition = F, skip = skip)
    return ScopeChain(frame +: outer.frames, outer.global, outer.file)
  }

  // ---------------------------------------------------------------- KerMLScope

  /** getSingleElement of the chain's frame i (then its parents), each frame a new scope (as resolution asks). */
  def getSingleElement(r: Resolver, chain: ScopeChain, i: Z, name: QName): Z = {
    if (i == chain.frames.size) {
      return if (chain.global) globalSingleElement(r = r, k = chain.file, referenceType = referenceTypeOf(chain),
        name = name) else -1
    }
    if (Names.isGlobalScopeQualification(name)) {
      return getSingleElement(r = r, chain = chain, i = i + 1, name = name)
    }
    val st = newSearch
    val result = singleInFrame(r = r, st = st, fr = chain.frames(i), name = name)
    return if (result >= 0) result else if (!st.isShadowing) getSingleElement(r = r, chain = chain, i = i + 1, name = name) else -1
  }

  /** getSingleElement with the chain's scopes kept by the caller: frame i's search is searches(i) (searchesFor), so
    * that what one call leaves in it (isShadowing, importingPackages) applies to the next, as on the pilot's
    * KerMLScope objects. Xpect's scope test lists a scope (allElements) and then looks names up in it. */
  def getSingleElementIn(r: Resolver, chain: ScopeChain, i: Z, name: QName, searches: MSZ[Search]): Z = {
    if (i == chain.frames.size) {
      return if (chain.global) globalSingleElement(r = r, k = chain.file, referenceType = referenceTypeOf(chain),
        name = name) else -1
    }
    if (Names.isGlobalScopeQualification(name)) {
      return getSingleElementIn(r = r, chain = chain, i = i + 1, name = name, searches = searches)
    }
    val result = singleInFrame(r = r, st = searches(i), fr = chain.frames(i), name = name)
    return if (result >= 0) result
    else if (!searches(i).isShadowing) getSingleElementIn(r = r, chain = chain, i = i + 1, name = name, searches = searches)
    else -1
  }

  /** The first element found for name in frame fr with search st, or -1. */
  def singleInFrame(r: Resolver, st: Search, fr: ScopeFrame, name: QName): Z = {
    val result = resolveInScope(r = r, st = st, fr = fr, targetqn = Some(name), findFirst = T)
    return if (result.nonEmpty) result(0) else -1
  }

  /** A KerMLScope's state when it is created. */
  @pure def newSearch: Search = {
    return Search(targetqn = None(), findFirst = F, elements = HashSMap.empty, visitedqns = HashSet.empty,
      isShadowing = F, importingPackages = HashSet.empty)
  }

  /** A new search for each frame of the chain: the state of the chain's scope objects, for a caller that asks the
    * same scope more than once (allElements, getSingleElementIn). */
  @pure def searchesFor(chain: ScopeChain): MSZ[Search] = {
    var out = MSZ[Search]()
    for (_ <- chain.frames.indices) {
      out = out :+ newSearch
    }
    return out
  }

  /** getAllElements of the chain's frame i (Xtext's AbstractScope.getAllElements): the frame's elements, each under
    * every name it can be resolved by (KerMLScope.getAllLocalElements), then those of its parent scope whose first
    * segment does not resolve in the frame (KerMLScope.isShadowed); after the last frame, the global scope's
    * (globalAllElements). Frame i's search is searches(i) (searchesFor): it serves the frame's listing and its
    * shadowing checks, and stays for later lookups (getSingleElementIn), as one KerMLScope does.
    * rootExcluded: root names the global scope provider's root filter leaves out (the pilot's Xpect tests leave out
    * Base). What "XPECT scope" lists; resolution never asks for it. The parent's elements are computed before they
    * are checked, where the pilot's lazy iterables interleave the two. */
  def allElements(r: Resolver, chain: ScopeChain, i: Z, rootExcluded: ISZ[String], searches: MSZ[Search]): ISZ[(QName, Z)] = {
    if (i == chain.frames.size) {
      return if (chain.global) globalAllElements(r = r, k = chain.file, referenceType = referenceTypeOf(chain),
        rootExcluded = rootExcluded) else ISZ()
    }
    val fr = chain.frames(i)
    var out = allLocalElements(r, searches(i), fr)
    for (e <- allElements(r = r, chain = chain, i = i + 1, rootExcluded = rootExcluded, searches = searches)) {
      val first = Names.qname(ISZ(e._1.firstSegment))
      if (resolveInScope(r = r, st = searches(i), fr = fr, targetqn = Some(first), findFirst = T).isEmpty) {
        out = out :+ e
      }
    }
    return out
  }

  /** KerMLScope.getAllLocalElements (resolveInScope(null, false)): every element of the frame with every name found
    * for it. */
  def allLocalElements(r: Resolver, st: Search, fr: ScopeFrame): ISZ[(QName, Z)] = {
    st.targetqn = None()
    st.findFirst = F
    st.elements = HashSMap.empty
    st.visitedqns = HashSet.empty
    resolve(r, st, fr)
    var out = ISZ[(QName, Z)]()
    for (e <- st.elements.entries; x <- e._2) {
      out = out :+ ((e._1, x))
    }
    return out
  }

  /** KerMLGlobalScope.getAllLocalElements: the one-segment names exported by the files other than file k (the
    * default global scope), without the excluded roots; those of the reference's type (any, for a membership), then,
    * for each that is a namespace, the elements of a scope for it alone (scopeFor) qualified by its name. */
  def globalAllElements(r: Resolver, k: Z, referenceType: Z, rootExcluded: ISZ[String]): ISZ[(QName, Z)] = {
    var roots = ISZ[(String, Z)]()
    for (j <- r.md.files.indices if j != k; e <- r.exportsOf(j).entries if !ops.ISZOps(rootExcluded).contains(e._1);
         x <- e._2) {
      roots = roots :+ ((e._1, x))
    }
    var out = ISZ[(QName, Z)]()
    for (root <- roots if referenceType == Cls.Membership || Derived.isA(r, root._2, referenceType)) {
      out = out :+ ((Names.qname(ISZ(root._1)), root._2))
    }
    for (root <- roots if Derived.isA(r, root._2, Cls.Namespace)) {
      // scopeFor: a new scope for the namespace on its own
      val chain = ScopeChain(ISZ(rootFrame(root._2, referenceType)), F, -1)
      for (e <- allElements(r = r, chain = chain, i = 0, rootExcluded = rootExcluded, searches = searchesFor(chain))) {
        out = out :+ ((Names.qname(root._1 +: e._1.segments), e._2))
      }
    }
    return out
  }

  @pure def referenceTypeOf(chain: ScopeChain): Z = {
    return chain.frames(0).referenceType
  }

  /** KerMLScope.resolveInScope: the elements found for targetqn (in the order found). */
  def resolveInScope(r: Resolver, st: Search, fr: ScopeFrame, targetqn: Option[QName], findFirst: B): ISZ[Z] = {
    st.targetqn = targetqn
    st.findFirst = findFirst
    st.elements = HashSMap.empty
    st.visitedqns = HashSet.empty
    resolve(r, st, fr)
    var out = ISZ[Z]()
    for (e <- st.elements.values; x <- e) {
      out = out :+ x
    }
    return out
  }

  /** KerMLScope.resolve() */
  def resolve(r: Resolver, st: Search, fr: ScopeFrame): Unit = {
    if (st.targetqn.nonEmpty && fr.skip >= 0) {
      r.visited.add(fr.skip)
    }
    if (Derived.isA(r, fr.ns, Cls.Type) && fr.isRedefinition) {
      // for a redefinition within a type, the search starts with the inherited members
      gen(r = r, st = st, fr = fr, ns = fr.ns, qn = Names.qname(ISZ()), visited = newSet, redefined = MNone(),
        isInheriting = T, includeImplicit = T)
    } else {
      val includeAll = fr.referenceType == Cls.Membership && Derived.isA(r, fr.element, Cls.Import) &&
        Derived.bool(r, fr.element, Feat.Import_isImportAll)
      resolveNs(r = r, st = st, fr = fr, ns = fr.ns, qn = Names.qname(ISZ()), ownedVisited = newSet, visited = newSet,
        redefined = newSet, checkIfAdded = F, isInsideScope = fr.isInsideScope, isInheriting = fr.isInsideScope,
        includeImplicitGen = T, includeAll = includeAll)
    }
    if (st.targetqn.nonEmpty && fr.skip >= 0) {
      r.visited.remove(fr.skip)
    }
  }

  /** KerMLScope.resolve(Namespace, ...): owned members, then inherited ones, then imported ones; a library namespace
    * the index says cannot have the name is skipped. */
  def resolveNs(r: Resolver, st: Search, fr: ScopeFrame, ns: Z, qn: QName, ownedVisited: ZSet, visited: ZSet,
                redefined: ZSet, checkIfAdded: B, isInsideScope: B, isInheriting: B, includeImplicitGen: B,
                includeAll: B): B = {
    if (fr.ns == ns || r.canContainMember(ns, qn, st.targetqn)) {
      return owned(r = r, st = st, fr = fr, ns = ns, qn = qn, ownedVisited = ownedVisited, visited = visited,
        redefined = redefined, checkIfAdded = checkIfAdded, isInsideScope = isInsideScope, isInheriting = isInheriting,
        includeImplicitGen = includeImplicitGen, includeAll = includeAll) ||
        gen(r = r, st = st, fr = fr, ns = ns, qn = qn, visited = visited, redefined = MSome(redefined),
          isInheriting = isInheriting, includeImplicit = includeImplicitGen) ||
        imp(r = r, st = st, fr = fr, ns = ns, qn = qn, visited = visited, isInsideScope = isInsideScope,
          includeImplicitGen = includeImplicitGen, includeAll = includeAll)
    } else {
      return F
    }
  }

  /** KerMLScope.addName */
  def addName(r: Resolver, st: Search, fr: ScopeFrame, qn: QName, mem: Z, elm: Z): B = {
    if (fr.referenceType != Cls.Membership && !Derived.isA(r, elm, fr.referenceType)) {
      return F
    }
    val el: Z = if (st.findFirst && fr.referenceType == Cls.Membership) mem else elm
    st.elements.get(qn) match {
      case Some(elms) =>
        if (st.findFirst && Derived.isA(r, el, Cls.Feature)) {
          // only while traversing general types: prefer an element that redefines one found already
          val redefinedByEl = Redefinitions.allRedefinedFeaturesOf(r, el)
          if (ops.ISZOps(elms).exists((old: Z) => ops.ISZOps(redefinedByEl).contains(old))) {
            st.elements = st.elements + qn ~> ISZ(el)
          }
        } else if (!ops.ISZOps(elms).contains(el)) {
          // the pilot keeps a hash set here, whose order is that of identity hash codes; this keeps the order found
          st.elements = st.elements + qn ~> (elms :+ el)
        }
      case _ => st.elements = st.elements + qn ~> ISZ(el)
    }
    return T
  }

  /** KerMLScope.isIncludeAsMember: every importing package's filter conditions hold for the element. */
  def isIncludeAsMember(r: Resolver, st: Search, el: Z): B = {
    for (p <- st.importingPackages.elements if !Evaluation.includeAsMember(r, p, el)) {
      return F
    }
    return T
  }

  /** KerMLScope.owned: the namespace's own memberships, by name and short name. */
  def owned(r: Resolver, st: Search, fr: ScopeFrame, ns: Z, qn: QName, ownedVisited: ZSet, visited: ZSet,
            redefined: ZSet, checkIfAdded: B, isInsideScope: B, isInheriting: B, includeImplicitGen: B,
            includeAll: B): B = {
    if (!ownedVisited.contains(ns)) {
      if (st.targetqn.isEmpty) {
        ownedVisited.add(ns)
      }
      Transformations.addAdditionalMembersTo(r, ns)
      for (mem <- Derived.ownedMemberships(r, ns)) {
        val skipIt = r.visited.contains(mem) ||
          (Derived.isA(r, mem, Cls.OwningMembership) && Derived.isA(r, fr.skip, Cls.Redefinition) &&
            Derived.owningRelatedElement(r, fr.skip) == Derived.ownedMemberElement(r, mem))
        if (!skipIt) {
          val vis = Derived.visibility(r, mem)
          if (includeAll || isInsideScope || vis == VisibilityKind.PUBLIC || (vis == VisibilityKind.PROTECTED && isInheriting)) {
            // proxy resolution may resolve names again: mem is left out of the scope meanwhile
            r.visited.add(mem)
            val own = Derived.isA(r, mem, Cls.OwningMembership) && fr.isFirstScope && ns == fr.ns &&
              Derived.ownedMemberElement(r, mem) == fr.element
            val memberName: Option[String] =
              if (own) Derived.str(r, Derived.ownedMemberElement(r, mem), Feat.Element_declaredName) // not the effective name
              else Derived.memberName(r, mem)
            if (checkElementName(r = r, st = st, fr = fr, elementName = memberName, qn = qn, mem = mem,
              ownedVisited = ownedVisited, visited = visited, redefined = redefined, checkIfAdded = checkIfAdded,
              includeImplicitGen = includeImplicitGen, includeAll = includeAll)) {
              return T
            }
            r.visited.add(mem) // in case checkElementName removed it
            val memberShortName: Option[String] =
              if (own) Derived.str(r, Derived.ownedMemberElement(r, mem), Feat.Element_declaredShortName)
              else Derived.memberShortName(r, mem)
            if (checkElementName(r = r, st = st, fr = fr, elementName = memberShortName, qn = qn, mem = mem,
              ownedVisited = ownedVisited, visited = visited, redefined = redefined, checkIfAdded = checkIfAdded,
              includeImplicitGen = includeImplicitGen, includeAll = includeAll)) {
              return T
            }
            r.visited.remove(mem)
          }
        }
      }
      ownedVisited.remove(ns)
    }
    return F
  }

  /** KerMLScope.checkElementName (the element's qualified name is made only when it may prefix the target). */
  def checkElementName(r: Resolver, st: Search, fr: ScopeFrame, elementName: Option[String], qn: QName, mem: Z,
                       ownedVisited: ZSet, visited: ZSet, redefined: ZSet, checkIfAdded: B, includeImplicitGen: B,
                       includeAll: B): B = {
    elementName match {
      case Some(name) =>
        // checkQualifiedName(st, qn.append(name), checkIfAdded), making the name only for a possible target
        val prefixesTarget: B = st.targetqn match {
          case Some(t) => t.startsWithAppended(qn, name)
          case _ => T
        }
        val elementqn: QName = if (prefixesTarget) qn.append(name) else qn
        if (prefixesTarget && (!checkIfAdded || !st.visitedqns.contains(elementqn))) {
          // the member element is resolved as late as possible
          val memberElement = Derived.memberElement(r, mem)
          r.visited.remove(mem)
          if (memberElement >= 0 && !redefined.contains(memberElement) &&
            visitQualifiedName(r = r, st = st, fr = fr, elementqn = elementqn, mem = mem, memberElement = memberElement,
              ownedVisited = ownedVisited, visited = visited, includeImplicitGen = includeImplicitGen,
              includeAll = includeAll)) {
            return T
          }
        }
      case _ =>
    }
    return F
  }

  /** KerMLScope.checkQualifiedName */
  @pure def checkQualifiedName(st: Search, elementqn: QName, checkIfAdded: B): B = {
    val target: B = st.targetqn match {
      case Some(t) => t.startsWith(elementqn)
      case _ => T
    }
    return target && (!checkIfAdded || !st.visitedqns.contains(elementqn))
  }

  /** KerMLScope.addQualifiedName: true if the search is done (the target is found, and only the first is wanted). */
  def addQualifiedName(r: Resolver, st: Search, fr: ScopeFrame, elementqn: QName, mem: Z, memberElement: Z): B = {
    st.visitedqns = st.visitedqns + elementqn
    val isTarget: B = st.targetqn match {
      case Some(t) => t == elementqn
      case _ => T
    }
    if (isTarget) {
      if (addName(r = r, st = st, fr = fr, qn = elementqn, mem = mem,
        elm = memberElement) && st.findFirst && st.targetqn.nonEmpty) {
        return T
      }
    }
    return F
  }

  /** KerMLScope.visitQualifiedName: the element for a name, and the names inside it (for a target that it
    * prefixes). */
  def visitQualifiedName(r: Resolver, st: Search, fr: ScopeFrame, elementqn: QName, mem: Z, memberElement: Z,
                         ownedVisited: ZSet, visited: ZSet, includeImplicitGen: B, includeAll: B): B = {
    if (!isIncludeAsMember(r, st, memberElement)) {
      return F
    }
    if (addQualifiedName(r = r, st = st, fr = fr, elementqn = elementqn, mem = mem, memberElement = memberElement)) {
      return T
    }
    val isTarget: B = st.targetqn match {
      case Some(t) => t == elementqn
      case _ => F
    }
    if (!isTarget && Derived.isA(r, memberElement, Cls.Namespace)) {
      st.isShadowing = T
      if (resolveNs(r = r, st = st, fr = fr, ns = memberElement, qn = elementqn, ownedVisited = ownedVisited,
        visited = visited, redefined = newSet, checkIfAdded = F, isInsideScope = F, isInheriting = F,
        includeImplicitGen = includeImplicitGen, includeAll = includeAll)) {
        return T
      }
    }
    return F
  }

  /** KerMLScope.gen: inherited members, through the conjugator, the owned specializations (all of them, to find a
    * redefining feature), the implied general types and a feature's last chaining feature. */
  def gen(r: Resolver, st: Search, fr: ScopeFrame, ns: Z, qn: QName, visited: ZSet, redefined: MOption[ZSet],
          isInheriting: B, includeImplicit: B): B = {
    var isFound = F
    if (Derived.isA(r, ns, Cls.Type)) {
      val conjugator = Derived.ownedConjugator(r, ns)
      if (conjugator >= 0 && !r.visited.contains(conjugator)) {
        r.visited.add(conjugator)
        val found = resolveIfUnvisited(r = r, st = st, fr = fr, ns = r.refValue(conjugator, Feat.Conjugation_originalType),
          qn = qn, checkIfAdded = F, visited = visited, redefined = newSet, isInheriting = F, isRecursive = F,
          includeImplicitGen = includeImplicit, includeAll = F)
        r.visited.remove(conjugator)
        if (found) {
          return T
        }
      }
      val newRedefined = newSet
      redefined match {
        case MSome(rd) =>
          newRedefined.s = rd.s
          val owningFeature: Z = if (Derived.isA(r, fr.skip, Cls.Redefinition)) Derived.owningRelatedElement(r, fr.skip) else -1
          for (x <- Redefinitions.featuresRedefinedBy(r, ns, owningFeature)) {
            newRedefined.add(x)
          }
        case _ =>
      }
      for (e <- Derived.ownedSpecializations(r, ns)) {
        if (!r.visited.contains(e)) {
          // e is left out while its general type is resolved
          r.visited.add(e)
          val found = resolveIfUnvisited(r = r, st = st, fr = fr, ns = r.refValue(e, Feat.Specialization_general), qn = qn,
            checkIfAdded = F, visited = visited, redefined = newRedefined, isInheriting = isInheriting,
            isRecursive = F, includeImplicitGen = includeImplicit, includeAll = F)
          r.visited.remove(e)
          if (found) {
            isFound = T
          }
        }
      }
      if (includeImplicit && !r.visited.contains(ns)) {
        r.visited.add(ns)
        val implicitTypes = Transformations.implicitGeneralTypesFor(r, ns)
        r.visited.remove(ns)
        for (typ <- implicitTypes) {
          if (resolveIfUnvisited(r = r, st = st, fr = fr, ns = typ, qn = qn, checkIfAdded = F, visited = visited,
            redefined = newRedefined, isInheriting = isInheriting, isRecursive = F, includeImplicitGen = T, includeAll = F)) {
            isFound = T
          }
        }
      }
      if (Derived.isA(r, ns, Cls.Feature)) {
        val chainingFeature = Redefinitions.lastChainingFeatureOf(r, ns)
        if (chainingFeature >= 0 && resolveIfUnvisited(r = r, st = st, fr = fr, ns = chainingFeature, qn = qn,
          checkIfAdded = F, visited = visited, redefined = newRedefined, isInheriting = isInheriting, isRecursive = F,
          includeImplicitGen = T, includeAll = F)) {
          isFound = T
        }
      }
    }
    return isFound
  }

  /** KerMLScope.imp: members through the namespace's imports. */
  def imp(r: Resolver, st: Search, fr: ScopeFrame, ns: Z, qn: QName, visited: ZSet, isInsideScope: B,
          includeImplicitGen: B, includeAll: B): B = {
    for (e <- Derived.ownedImports(r, ns)) {
      if (!r.visited.contains(e)) {
        if (includeAll || isInsideScope || Derived.visibility(r, e) == VisibilityKind.PUBLIC) {
          if (Derived.isA(r, ns, Cls.Package) && Filters.hasFilterCondition(r, ns)) {
            st.importingPackages = st.importingPackages + ns
          }
          // e is left out while its imported namespace is resolved
          r.visited.add(e)
          val found = resolveImport(r = r, st = st, fr = fr, imp = e, qn = qn, visited = visited,
            includeImplicitGen = includeImplicitGen)
          r.visited.remove(e)
          st.importingPackages = st.importingPackages - ns
          if (found) {
            return T
          }
        }
      }
    }
    return F
  }

  /** KerMLScope.resolveImport */
  def resolveImport(r: Resolver, st: Search, fr: ScopeFrame, imp: Z, qn: QName, visited: ZSet, includeImplicitGen: B): B = {
    val isRecursive = Derived.bool(r, imp, Feat.Import_isRecursive)
    val isImportAll = Derived.bool(r, imp, Feat.Import_isImportAll)
    if (Derived.isA(r, imp, Cls.NamespaceImport)) {
      return resolveIfUnvisited(r = r, st = st, fr = fr, ns = r.refValue(imp, Feat.NamespaceImport_importedNamespace), qn = qn,
        checkIfAdded = T, visited = visited, redefined = newSet, isInheriting = F, isRecursive = isRecursive,
        includeImplicitGen = includeImplicitGen, includeAll = isImportAll)
    }
    val mem = r.refValue(imp, Feat.MembershipImport_importedMembership)
    if (mem < 0) {
      return F
    }
    val elm = Derived.memberElement(r, mem)
    if (resolveForName(r = r, st = st, fr = fr, mem = mem, elm = elm, name = Derived.memberName(r, mem), qn = qn,
      visited = visited, includeImplicitGen = includeImplicitGen, includeAll = isImportAll)) {
      return T
    }
    if (resolveForName(r = r, st = st, fr = fr, mem = mem, elm = elm, name = Derived.memberShortName(r, mem), qn = qn,
      visited = visited, includeImplicitGen = includeImplicitGen, includeAll = isImportAll)) {
      return T
    }
    if (Derived.isA(r, elm, Cls.Namespace) && isRecursive) {
      return resolveIfUnvisited(r = r, st = st, fr = fr, ns = elm, qn = qn, checkIfAdded = T, visited = visited,
        redefined = newSet, isInheriting = F, isRecursive = T, includeImplicitGen = F, includeAll = isImportAll)
    }
    return F
  }

  /** KerMLScope.resolveForName */
  def resolveForName(r: Resolver, st: Search, fr: ScopeFrame, mem: Z, elm: Z, name: Option[String], qn: QName,
                     visited: ZSet, includeImplicitGen: B, includeAll: B): B = {
    name match {
      case Some(n) =>
        val elementqn = qn.append(n)
        if (checkQualifiedName(st, elementqn, T) &&
          visitQualifiedName(r = r, st = st, fr = fr, elementqn = elementqn, mem = mem, memberElement = elm,
            ownedVisited = newSet, visited = visited, includeImplicitGen = includeImplicitGen, includeAll = includeAll)) {
          return T
        }
      case _ =>
    }
    return F
  }

  /** KerMLScope.resolveIfUnvisited */
  def resolveIfUnvisited(r: Resolver, st: Search, fr: ScopeFrame, ns: Z, qn: QName, checkIfAdded: B, visited: ZSet,
                         redefined: ZSet, isInheriting: B, isRecursive: B, includeImplicitGen: B, includeAll: B): B = {
    var found = F
    if (ns >= 0 && !visited.contains(ns)) {
      visited.add(ns)
      found = resolveNs(r = r, st = st, fr = fr, ns = ns, qn = qn, ownedVisited = newSet, visited = visited,
        redefined = redefined, checkIfAdded = checkIfAdded, isInsideScope = F, isInheriting = isInheriting,
        includeImplicitGen = !isRecursive && includeImplicitGen, includeAll = includeAll)
      if (!found && isRecursive) {
        found = resolveRecursive(r = r, st = st, fr = fr, ns = ns, qn = qn, visited = visited, includeAll = includeAll)
      }
      visited.remove(ns)
    }
    return found
  }

  /** KerMLScope.resolveRecursive: the public owned namespaces, recursively. */
  def resolveRecursive(r: Resolver, st: Search, fr: ScopeFrame, ns: Z, qn: QName, visited: ZSet, includeAll: B): B = {
    for (rel <- Derived.ownedRelationships(r, ns)) {
      if (Derived.isA(r, rel, Cls.OwningMembership) && Derived.visibility(r, rel) == VisibilityKind.PUBLIC) {
        val memberElement = Derived.ownedMemberElement(r, rel)
        if (Derived.isA(r, memberElement, Cls.Namespace) &&
          resolveIfUnvisited(r = r, st = st, fr = fr, ns = memberElement, qn = qn, checkIfAdded = F, visited = visited,
            redefined = newSet, isInheriting = F, isRecursive = T, includeImplicitGen = F, includeAll = includeAll)) {
          return T
        }
      }
    }
    return F
  }

  // ---------------------------------------------------------------- KerMLGlobalScope

  /** KerMLGlobalScope.getSingleElement, for the resource of file k: $:: names in k's root namespace; otherwise the
    * first segment among the other resources' exported top-level names (the first found, in the resource set's
    * order), then the rest of the name inside it. */
  def globalSingleElement(r: Resolver, k: Z, referenceType: Z, name: QName): Z = {
    val qualifiedName = Names.getNonGlobalQualifiedName(name)
    var result: Z = -1
    if (qualifiedName.segmentCount > 0) {
      if (Names.isGlobalScopeQualification(name)) {
        val root = r.md.fileStart(k)
        result = getSingleElement(r = r, chain = ScopeChain(ISZ(rootFrame(root, referenceType)), F, -1), i = 0,
          name = qualifiedName)
      }
      if (result < 0) {
        val root = exportedSingleElement(r, k, qualifiedName.firstSegment)
        if (root >= 0) {
          if (qualifiedName.segmentCount == 1) {
            if (referenceType == Cls.Membership) {
              result = Derived.owningMembership(r, root)
            } else if (Derived.isA(r, root, referenceType)) {
              result = root
            }
          } else if (Derived.isA(r, root, Cls.Namespace)) {
            result = getSingleElement(r = r, chain = ScopeChain(ISZ(rootFrame(root, referenceType)), F, -1), i = 0,
              name = qualifiedName.skipFirst(1))
          }
        }
      }
    }
    return result
  }

  /** KerMLGlobalScope.scopeFor: a scope for a namespace on its own. */
  @strictpure def rootFrame(ns: Z, referenceType: Z): ScopeFrame =
    ScopeFrame(ns = ns, referenceType = referenceType, isInsideScope = F, isFirstScope = F, isRedefinition = F,
      element = -1, skip = -1)

  /** The first exported top-level element with a name, in the resources other than file k, in order. */
  def exportedSingleElement(r: Resolver, k: Z, name: String): Z = {
    for (j <- r.md.files.indices if j != k) {
      r.exportsOf(j).get(name) match {
        case Some(es) => return es(0)
        case _ =>
      }
    }
    return -1
  }
}
