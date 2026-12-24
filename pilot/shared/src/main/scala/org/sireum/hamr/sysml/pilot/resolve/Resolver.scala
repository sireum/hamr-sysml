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
 * KerML/SysML front end: KerMLResourceValidator.resolveProxies (org.omg.kerml.xtext/.../validation), with how
 * Xtext's LazyLinkingResource and LinkingService resolve a proxy and EcoreUtil2.resolveLazyCrossReferences visits
 * the references (Eclipse Xtext, Eclipse Public License 2.0). Changed: link states in arrays instead of proxies and
 * unresolvable URI fragments; a cyclic resolution of a reference (past Xtext's limit of nested resolutions) is
 * not unwound by an exception (see link).
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.{ClassTable, DenseIdMap, DenseIdSet, ElementFile, HashMapBuilder, IdMap, IdSet, Model,
  Prepared, Ref}
import org.sireum.hamr.sysml.pilot.metamodel.{Feat, Metamodel}

object Resolver {

  /** A reference not resolved yet (a proxy). */
  val Unresolved: Z = -1
  /** A reference that could not be resolved (an unresolvable URI fragment), until the failures of its file are
    * cleared. */
  val Failed: Z = -2
  /** A reference being resolved. */
  val Resolving: Z = -3

  /** Nested resolutions past which Xtext checks for cyclic linking (LazyLinkingResource's
    * cyclicLinkingDectectionCounterLimit). */
  val cyclicLinkingLimit: Z = 100

  /** An unresolved proxy, where a list of elements (such as the features a feature redefines) keeps it: it is no
    * element, and has no name. */
  val Proxy: Z = -4

  /** A resolver for md, with the library index (None: disabled), and whether the pilot's index provider has its index
    * already (it is one per process, and loads it when a namespace of the library is first searched; after that it
    * gives it for every file, the library's or not). */
  @pure def create(md: Model, index: Option[LibraryIndex], indexLoaded: B): Resolver = {
    return createWith(md = md, lib = None(), index = index, indexLoaded = indexLoaded)
  }

  /** A resolver for md, as create, whose files begin with those lib was prepared from (md was created after lib's
    * tables): their exported names are lib's, unless a declared name of one of their elements was set or cleared
    * by then (libNamesValid). */
  @pure def createWith(md: Model, lib: Option[PreparedLibrary], index: Option[LibraryIndex], indexLoaded: B): Resolver = {
    lib match {
      case Some(l) if l.tables.files.size != md.lib.files.size || l.tables.elements != md.lib.elements =>
        halt("the model was not created after the prepared library's tables")
      case _ =>
    }
    // the maps by element number have room for the loaded elements, those by reference number for the references
    // (whose owners and features the model has: md.refOwnerOf, md.refFeatureOf)
    val n = md.size
    val refs = md.refCount
    return Resolver(md = md, lib = lib, index = index, inLibrary = for (f <- md.files) yield LibraryIndex.appliesTo(f.uri),
      links = MSZ.create(refs, Unresolved), failedAt = MSZ.create(refs, 0), visited = DenseIdSet.create(n),
      scratch = IdSet.create(n),
      cycled = IdSet.create(refs), exports = MSZ.create(md.files.size, None()),
      effectiveNames = IdMap.create(n), effectiveShortNames = IdMap.create(n), indexLoaded = indexLoaded,
      implied = DenseIdMap.create(n), generalTypes = DenseIdMap.create(n), qnIndex = None(), qnFrom = 0,
      exportedNames = HashMapBuilder.create(0), nonPrivateCache = IdMap.create(n), inheritedCache = IdMap.create(n),
      redefinedByTypeCache = IdMap.create(n), featureMembershipCache = IdMap.create(n), cycles = 0,
      transformed = IdSet.create(n), linkDepth = 0, resolving = IdSet.create(refs), typesCache = IdMap.create(n),
      allRedefinedCache = IdMap.create(n), featuring = IdMap.create(n), mayTimeVaryCache = IdMap.create(n),
      bindings = IdMap.create(n), computingTransitionLinks = IdSet.create(n), metaclassFeatures = IdMap.create(n),
      baseTypesBlocked = IdSet.create(n), evalErrors = ISZ(), boundValues = IdMap.create(n),
      booleanLiterals = HashMap.empty)
  }
}

/** Resolution of a set of loaded files (with whether each is in the library, which decides whether the library
  * index applies to it: inLibrary): each written reference's link state (links, by reference number:
  * Unresolved, Failed, Resolving, or the element it resolved to) and, for a failed one, the count of its file's
  * changes when it failed (failedAt: md.changes), the scope provider's set of visited elements
  * (KerMLScopeProvider.visited: memberships, imports, specializations and the like skipped while they are being
  * resolved), each file's exported top-level names (exports) and the first element with each qualified name
  * (qnIndex, of the files from qnFrom on: those of a prepared library, lib, come first and are read from it while
  * libNamesValid; exportedNames, what names as written found there), and the features' effective names computed
  * from their naming features (FeatureAdapter's cache); the nesting of resolutions and, past Xtext's limit, the
  * references being resolved (LazyLinkingResource's cyclic linking detection), with the cyclic resolutions met; the
  * adapters' caches and implied general types (and features' types and all redefined features), the types' general
  * types (generalTypes: Inheritance.generalTypesOf's, with the type's stamp in md when they were computed), the
  * features' implicit
  * featuring types, the types' implicit binding connectors (bindings: member ones, then feature ones), the
  * transitions computing their link connectors, the elements' metaclass features (ElementAdapter.metaclassFeature),
  * the types computing their base types (TypeAdapter.isGetBaseTypes, inverted), what the evaluator could not do
  * (evalErrors: a property read by name that is not ported, each once), the evaluator's feature values bound to an
  * expression already in the model (boundValues: the pilot moves the expression into the feature value), its true and
  * false literals (booleanLiterals: one each), and the elements transformed. What is kept by element or reference
  * number is in an IdMap or IdSet (arrays indexed by the number), so that it is updated in place (visited and implied,
  * read most, in a DenseIdSet and a DenseIdMap: one array, no chunks); scratch is a set
  * that a computation may use while it calls nothing else, and must leave empty (Inheritance.addAllUnique and
  * removeRedefinedFeatures). */
@record class Resolver(val md: Model,
                       val lib: Option[PreparedLibrary],
                       val index: Option[LibraryIndex],
                       val inLibrary: ISZ[B],
                       val links: MSZ[Z],
                       val failedAt: MSZ[Z],
                       val visited: DenseIdSet,
                       val scratch: IdSet,
                       val cycled: IdSet,
                       val exports: MSZ[Option[HashMap[String, ISZ[Z]]]],
                       val effectiveNames: IdMap[String],
                       val effectiveShortNames: IdMap[String],
                       var indexLoaded: B,
                       val implied: DenseIdMap[ImpliedState],
                       val generalTypes: DenseIdMap[(Z, ISZ[Z])],
                       var qnIndex: Option[HashMap[ISZ[String], Z]],
                       var qnFrom: Z,
                       val exportedNames: HashMapBuilder[String, Z],
                       val nonPrivateCache: IdMap[ISZ[Z]],
                       val inheritedCache: IdMap[ISZ[Z]],
                       val redefinedByTypeCache: IdMap[ISZ[Z]],
                       val featureMembershipCache: IdMap[ISZ[Z]],
                       var cycles: Z,
                       val transformed: IdSet,
                       var linkDepth: Z,
                       val resolving: IdSet,
                       val typesCache: IdMap[ISZ[Z]],
                       val allRedefinedCache: IdMap[ISZ[Z]],
                       val featuring: IdMap[ISZ[Z]],
                       val mayTimeVaryCache: IdMap[B],
                       val bindings: IdMap[(ISZ[Z], ISZ[Z])],
                       val computingTransitionLinks: IdSet,
                       val metaclassFeatures: IdMap[Z],
                       val baseTypesBlocked: IdSet,
                       var evalErrors: ISZ[String],
                       val boundValues: IdMap[Z],
                       var booleanLiterals: HashMap[B, Z]) {

  @pure def t: ClassTable = {
    return Metamodel.table
  }

  /** LibraryNamespaces.canContainMember for namespace ns, with the index the pilot's provider gives for its file
    * (PrecalculatedLibraryIndexProvider.getIndexFor): the library index for a file in a sysml.library folder (which
    * loads it), the index once loaded for any other file, else none (the empty index). */
  def canContainMember(ns: Z, prefix: QName, memberQn: Option[QName]): B = {
    if (memberQn.isEmpty || index.isEmpty) {
      return T
    }
    val k = md.fileOf(ns)
    if (k < 0) {
      return T // no resource
    }
    if (inLibrary(k)) {
      indexLoaded = T
    } else if (!indexLoaded) {
      return T // the empty index lists no namespace
    }
    return LibraryIndex.canContainMember(idx0 = index, md = md, ns = ns, prefix = prefix, memberQnOpt = memberQn)
  }

  /** The elements g's reference feature refers to, each resolved when read (-1 for one that does not resolve). */
  def refValues(g: Z, feature: Z): ISZ[Z] = {
    val sf = t.storedFeature(md.classOf(g), feature)
    if (sf < 0) {
      return ISZ()
    }
    val rs = md.refsOf(g, sf)
    if (rs.isEmpty) {
      return ISZ()
    }
    val ns = md.refNumbers(g, sf)
    var out = ISZ[Z]()
    for (i <- rs.indices) {
      rs(i) match {
        case r: Ref.Known => out = out :+ r.target
        case _ => out = out :+ (if (i < ns.size) link(ns(i)) else -1)
      }
    }
    return out
  }

  /** The first element g's reference feature refers to, resolved: -1 if it has none, Resolver.Proxy if it does not
    * resolve (EMF then gives the proxy, not null). */
  def refValueOrProxy(g: Z, feature: Z): Z = {
    val v = refValue(g, feature)
    if (v >= 0) {
      return v
    }
    val sf = t.storedFeature(md.classOf(g), feature)
    return if (sf >= 0 && md.refsOf(g, sf).nonEmpty) Resolver.Proxy else -1
  }

  /** The first element g's reference feature refers to, resolved; -1 if none. A loaded element's references, unless
    * they were set, are read in its file in place (no list is made). */
  def refValue(g: Z, feature: Z): Z = {
    val sf = t.storedFeature(md.classOf(g), feature)
    if (sf < 0) {
      return -1
    }
    if (g < md.loaded && !md.isRefEdited(g, sf)) {
      // the file's first reference, read in place
      val k = md.fileOf(g)
      val f = md.files(k)
      val j = f.refIndex(g - md.fileStart(k), sf)
      if (j < 0) {
        return -1
      }
      f.refs(j) match {
        case r: Ref.Known => return md.fileStart(k) + r.target
        case _ => return link(md.refStart(k) + j)
      }
    }
    val rs = md.refsOf(g, sf)
    if (rs.isEmpty) {
      return -1
    }
    rs(0) match {
      case r: Ref.Known => return r.target
      case _ =>
        val ns = md.refNumbers(g, sf)
        return if (ns.isEmpty) -1 else link(ns(0))
    }
  }

  /** The target of reference n, resolving it if it is not yet (LazyLinkingResource.getEObject): -1 if it does not
    * resolve. A failed reference is not tried again until its file's failures are cleared: by the file's
    * validation (resolveFile), or by any change to the file's contents since it failed (md.changes: the pilot keeps
    * a resource's unresolvable proxies in its cache, which a change evicts). A reference read again
    * while it is being resolved is resolved again, inside the first resolution: Xtext checks for cyclic linking only
    * past 100 nested resolutions, and below that the scope provider's visited elements end the recursion. Past
    * them, a reference met again is a cyclic resolution: Xtext then throws, unwinding every search back to that
    * reference's own resolution, which fails; here the inner read gets nothing, and the outer resolution fails
    * whatever it finds (the searches in between finish, which the pilot's do not; the pilot meets no cyclic
    * resolution on the standard library, its examples or HAMR's models, and cycles counts the port's). When the
    * inner resolution links the reference and the outer one then finds nothing, the link stays (EMF's list holds
    * it), but the outer read gets nothing. */
  def link(n: Z): Z = {
    val s = links(n)
    if (s >= 0) {
      return s
    }
    if (s == Resolver.Failed && failedAt(n) == md.changes(md.refFileOf(n))) {
      return -1
    }
    val spelling: String = md.ref(n) match {
      case r: Ref.Name => r.spelling
      case r: Ref.Known =>
        // set in phase 1: never a proxy
        links(n) = r.target
        return r.target
    }
    linkDepth = linkDepth + 1
    val tracked = linkDepth > Resolver.cyclicLinkingLimit
    if (tracked) {
      if (resolving.contains(n)) {
        linkDepth = linkDepth - 1
        cycled.add(n)
        cycles = cycles + 1
        return -1
      }
      resolving.add(n)
    }
    links(n) = Resolver.Resolving
    val target = Scopes.linkedObject(r = this, context = md.refOwnerOf(n), feature = md.refFeatureOf(n), spelling = spelling)
    if (tracked) {
      resolving.remove(n)
    }
    linkDepth = linkDepth - 1
    if (cycled.contains(n)) {
      cycled.remove(n)
      fail(n)
      return -1
    }
    // the linked object must be of the reference's type
    if (target < 0 || !t.isSubclass(md.classOf(target), t.features(md.refFeatureOf(n)).typ)) {
      if (links(n) < 0) {
        fail(n)
      }
      return -1
    }
    links(n) = target
    return target
  }

  /** Records reference n as failed, at its file's current count of changes. */
  def fail(n: Z): Unit = {
    links(n) = Resolver.Failed
    failedAt(n) = md.changes(md.refFileOf(n))
  }

  /** KerMLResourceValidator.resolveProxies for file k: its failed references cleared (clearUnresolvableURIFragments),
    * then every reference of its elements resolved, elements in containment pre-order, each element's references
    * feature by feature in the metamodel's order (EcoreUtil2.resolveLazyCrossReferences); before them, the file is
    * transformed (ElementUtil.transformAll). */
  def resolveFile(k: Z): Unit = {
    // transformAll(resource): the file's root and what it owns
    if (md.fileStart(k) < md.fileStart(k + 1)) {
      Transform.transformAll(this, md.fileStart(k))
    }
    val start = md.refStart(k)
    val end = md.refStart(k + 1)
    for (n <- start until end if links(n) == Resolver.Failed) {
      links(n) = Resolver.Unresolved
    }
    for (g <- md.fileStart(k) until md.fileStart(k + 1)) {
      val c = md.classOf(g)
      for (f <- t.classFeatures(c)) {
        val sf = t.storedFeature(c, f)
        if (sf == f) {
          for (n <- md.refNumbers(g, sf)) {
            link(n)
          }
        }
      }
    }
  }

  /** The first exported element with a qualified name (its segments), in the resource set's order, each file's in
    * containment pre-order (what KerMLLibraryProvider finds among the exported objects); -1 if none. */
  def exportedElement(segments: ISZ[String]): Z = {
    if (qnIndex.isEmpty) {
      // the names of the files after the prepared library's, if its own are still valid (they come first)
      qnFrom = if (libNamesValid) md.lib.files.size else 0
      val m = HashMapBuilder.create[ISZ[String], Z](md.loaded - md.fileStart(qnFrom))
      for (k <- qnFrom until md.files.size) {
        val f = md.files(k)
        val start = md.fileStart(k)
        // nearest(i): the qualified name of i or of its nearest named container
        val nearest = MSZ.create[Option[ISZ[String]]](f.size, None())
        for (i <- 0 until f.size) {
          val c = f.containerOf(i)
          val above: Option[ISZ[String]] = if (c >= 0) nearest(c) else None()
          Derived.str(this, start + i, org.sireum.hamr.sysml.pilot.metamodel.Feat.Element_declaredName) match {
            case Some(name) =>
              val q: ISZ[String] = above match {
                case Some(a) => a :+ name
                case _ => ISZ(name)
              }
              nearest(i) = Some(q)
              if (m.get(q).isEmpty) {
                m.put(q, start + i)
              }
            case _ => nearest(i) = above
          }
        }
      }
      qnIndex = Some(m.build)
    }
    if (qnFrom > 0) {
      lib.get.qnIndex.get(segments) match {
        case Some(g) => return g
        case _ =>
      }
    }
    return qnIndex.get.get(segments).getOrElse(-1)
  }

  /** exportedElement of a qualified name as written (Names.toQualifiedName), each name parsed and looked up once
    * (exportedNames: the index does not change once made). */
  def exportedByName(name: String): Z = {
    exportedNames.get(name) match {
      case Some(e) => return e
      case _ =>
    }
    val e = exportedElement(Names.toQualifiedName(name).segments)
    exportedNames.put(name, e)
    return e
  }

  /** Whether the names exported by the prepared library's files (lib) are those computed when it was prepared: no
    * declared name of one of their elements was set or cleared since. */
  @pure def libNamesValid: B = {
    if (lib.isEmpty) {
      return F
    }
    val edited = md.libValueEdited
    for (i <- 0 until edited.size) {
      val g = edited.data(i)
      val sf = t.storedFeature(md.classOf(g), org.sireum.hamr.sysml.pilot.metamodel.Feat.Element_declaredName)
      if (sf >= 0 && md.isValueEdited(g, sf)) {
        return F
      }
    }
    return T
  }

  /** The exported elements of file k with a one-segment qualified name, by name, in containment pre-order (what
    * Xtext's resource description exports, with KerMLQualifiedNameProvider's names, through the global scope's
    * filter: elements with a declared name and no named container). */
  def exportsOf(k: Z): HashMap[String, ISZ[Z]] = {
    exports(k) match {
      case Some(m) => return m
      case _ =>
    }
    if (k < md.lib.files.size && libNamesValid) {
      val pm = lib.get.exports(k)
      exports(k) = Some(pm)
      return pm
    }
    val f = md.files(k)
    val start = md.fileStart(k)
    // namedAbove(i): whether element i has a named container (directly or not)
    val namedAbove = MSZ.create(f.size, F)
    val m = HashMapBuilder.create[String, ISZ[Z]](0)
    for (i <- 0 until f.size) {
      val c = f.containerOf(i)
      if (c >= 0) {
        namedAbove(i) = namedAbove(c) || Derived.str(this, start + c, org.sireum.hamr.sysml.pilot.metamodel.Feat.Element_declaredName).nonEmpty
      }
      if (!namedAbove(i)) {
        Derived.str(this, start + i, org.sireum.hamr.sysml.pilot.metamodel.Feat.Element_declaredName) match {
          case Some(name) =>
            val old: ISZ[Z] = m.get(name) match {
              case Some(x) => x
              case _ => ISZ()
            }
            m.put(name, old :+ (start + i))
          case _ =>
        }
      }
    }
    val r = m.build
    exports(k) = Some(r)
    return r
  }
}

object PreparedLibrary {

  /** The features whose first values the tables keep in columns (Prepared.columns): those read most. */
  val columnFeatures: ISZ[Z] = ISZ(Feat.Element_declaredName, Feat.Element_declaredShortName,
    Feat.Membership_visibility, Feat.Import_visibility, Feat.Feature_direction, Feat.Feature_isEnd)

  /** The library's files (in the order every set loads them first), prepared: their tables (with columns for
    * columnFeatures), and the names they export, read from the files as loaded. */
  def create(files: ISZ[ElementFile], isSysML: ISZ[B]): PreparedLibrary = {
    val tables = Prepared.create(files = files, isSysML = isSysML, firstFile = 0, columnFeatures = columnFeatures)
    val r = Resolver.create(Model.createAfter(tables, ISZ(), ISZ()), None(), F)
    r.exportedElement(ISZ())
    val exports: ISZ[HashMap[String, ISZ[Z]]] = for (k <- files.indices) yield r.exportsOf(k)
    return PreparedLibrary(tables = tables, qnIndex = r.qnIndex.get, exports = exports)
  }
}

/** The library's files prepared once, for the resolution of every set of files that begins with them
  * (Resolver.createWith; its model created after tables, Model.createAfter): their tables (Prepared), the first
  * element with each qualified name (Resolver.exportedElement's index) and, by file, the elements exported with a
  * one-segment name (Resolver.exportsOf), as the files were loaded. */
@datatype class PreparedLibrary(val tables: Prepared,
                                val qnIndex: HashMap[ISZ[String], Z],
                                val exports: ISZ[HashMap[String, ISZ[Z]]])
