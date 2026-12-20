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
 * KerML/SysML front end: FeatureAdapter's featuring (implicitFeaturingTypes, addFeaturingType(s),
 * computeFeaturingType, addFeaturingTypeIfNecessary, addImplicitFeaturingTypesIfNecessary,
 * addOwnedCrossFeatureTypeFeaturing), ExpressionAdapter.addImplicitFeaturingTypesIfNecessary, the derived
 * Feature.featuringType, MultiplicityRange.bound and Element.qualifiedName, FeatureUtil (getAllFeaturingTypesOf,
 * getFirstChainingFeatureOf) (org.omg.sysml.logic), each (c) Model Driven Solutions, Inc. (and 2026 Obeo). Changed: elements are numbers; an adapter's featuring types are the
 * resolver's; created elements are added to the model, held outside its files.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.{Ref, Value}
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat}

object Featuring {

  /** FeatureAdapter.implicitFeaturingTypes (a set in the order added). */
  @pure def implicitOf(r: Resolver, f: Z): ISZ[Z] = {
    return r.featuring.get(f).getOrElse(ISZ())
  }

  /** FeatureAdapter.addFeaturingType: once each (an unresolved one too). */
  def addFeaturingType(r: Resolver, f: Z, t: Z): Unit = {
    if (t == -1) {
      return
    }
    val ts = implicitOf(r, f)
    if (!ops.ISZOps(ts).contains(t)) {
      r.featuring = r.featuring + f ~> (ts :+ t)
    }
  }

  /** FeatureAdapter.addFeaturingTypes */
  def addFeaturingTypes(r: Resolver, f: Z, ts: ISZ[Z]): Unit = {
    for (t <- ts) {
      addFeaturingType(r, f, t)
    }
  }

  /** Feature.ownedTypeFeaturing: the owned relationships that are type featurings of the feature. */
  def ownedTypeFeaturings(r: Resolver, f: Z): ISZ[Z] = {
    return for (x <- Derived.ownedRelationships(r, f)
                if Derived.isA(r, x, Cls.TypeFeaturing) && r.refValue(x, Feat.TypeFeaturing_featureOfType) == f) yield x
  }

  /** FeatureUtil.getFirstChainingFeatureOf */
  def firstChainingFeatureOf(r: Resolver, f: Z): Z = {
    val chs = Derived.ownedFeatureChainings(r, f)
    return if (chs.isEmpty) -1 else r.refValue(chs(0), Feat.FeatureChaining_chainingFeature)
  }

  /** Feature.featuringType: the owned type featurings' featuring types (an unresolved one as Resolver.Proxy), the
    * implicit ones, then the first chaining feature's; each once. */
  def featuringTypesOf(r: Resolver, f: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (tf <- ownedTypeFeaturings(r, f)) {
      val t = r.refValueOrProxy(tf, Feat.TypeFeaturing_featuringType)
      if (t != -1) {
        out = Inheritance.addAllUnique(out, ISZ(t))
      }
    }
    out = Inheritance.addAllUnique(out, implicitOf(r, f))
    val first = firstChainingFeatureOf(r, f)
    if (first >= 0) {
      out = Inheritance.addAllUnique(out, featuringTypesOf(r, first))
    }
    return out
  }

  /** FeatureUtil.getAllFeaturingTypesOf: breadth first, the featuring types, then theirs (of those that are
    * features); a feature value's value expression by the feature with the value. */
  def allFeaturingTypesOf(r: Resolver, f0: Z): ISZ[Z] = {
    var all = ISZ[Z]()
    var features = ISZ(f0)
    while (features.nonEmpty) {
      var next = ISZ[Z]()
      for (f1 <- features) {
        val m = Derived.owningMembership(r, f1)
        val f: Z = if (Derived.isA(r, m, Cls.FeatureValue)) Derived.owningRelatedElement(r, m) else f1
        for (t <- featuringTypesOf(r, f) if !ops.ISZOps(all).contains(t)) {
          all = all :+ t
          if (t >= 0 && Derived.isA(r, t, Cls.Feature)) {
            next = next :+ t
          }
        }
      }
      features = next
    }
    return all
  }

  /** Element.qualifiedName: the escaped (effective) name, after its owning namespace's qualified name; none if the
    * element is not the first member of that name, or a namespace on the way has none. */
  def qualifiedNameOf(r: Resolver, g: Z): Option[String] = {
    val ns = Derived.owningNamespace(r, g)
    if (ns < 0) {
      return None()
    }
    val name: String = Naming.effectiveName(r, g) match {
      case Some(n) => n
      case _ => return None()
    }
    for (m <- Inheritance.ownedMembers(r, ns) if Naming.effectiveName(r, m) == Some(name)) {
      if (m != g) {
        return None()
      }
      if (Inheritance.ownerOf(r, ns) < 0) {
        return Some(Names.escapeName(name, F))
      }
      qualifiedNameOf(r, ns) match {
        case Some(q) => return Some(st"$q::${Names.escapeName(name, F)}".render)
        case _ => return None()
      }
    }
    return None()
  }

  /** FeatureAdapter.computeFeaturingType: featured by its owning type; a variable feature, by the library's
    * Occurrence::snapshots for Occurrence itself, else by a new feature "<qualified name without the root, with _>
    * _snapshots" redefining snapshots and featured by the owning type. */
  def computeFeaturingType(r: Resolver, f: Z): Z = {
    val owningType = Derived.owningType(r, f)
    if (owningType < 0) {
      return -1
    }
    if (!isVariable(r, f)) {
      addFeaturingType(r, f, owningType)
      return owningType
    }
    val occurrence = Implied.libraryType(r, ISZ("Occurrences::Occurrence"))
    val snapshots = Implied.libraryType(r, ISZ("Occurrences::Occurrence::snapshots"))
    var featuringType: Z = snapshots
    if (owningType != occurrence) {
      val q: String = qualifiedNameOf(r, owningType) match {
        case Some(n) =>
          val i = ops.StringOps(n).stringIndexOf("::")
          val rest: String = if (i >= 0) ops.StringOps(n).substring(i + 2, n.size) else n
          ops.StringOps(rest).replaceAllLiterally("::", "_")
        case _ => ""
      }
      featuringType = r.md.newElement(Cls.Feature, -1)
      r.md.setValue(featuringType, Feat.Element_declaredName, Value.Str(st"${q}_snapshots".render))
      val redefinition = r.md.newElement(Cls.Redefinition, -1)
      r.md.setRefs(redefinition, Feat.Redefinition_redefinedFeature, if (snapshots >= 0) ISZ(Ref.Known(snapshots)) else ISZ())
      r.md.setRefs(redefinition, Feat.Redefinition_redefiningFeature, ISZ(Ref.Known(featuringType)))
      r.md.insertChild(parent = featuringType, feature = Feat.Element_ownedRelationship, position = 0, child = redefinition)
      val typeFeaturing = r.md.newElement(Cls.TypeFeaturing, -1)
      r.md.setRefs(typeFeaturing, Feat.TypeFeaturing_featuringType, ISZ(Ref.Known(owningType)))
      r.md.setRefs(typeFeaturing, Feat.TypeFeaturing_featureOfType, ISZ(Ref.Known(featuringType)))
      r.md.insertChild(parent = featuringType, feature = Feat.Element_ownedRelationship, position = 1,
        child = typeFeaturing)
    }
    addFeaturingType(r, f, featuringType)
    return featuringType
  }

  /** Feature.isVariable: of a usage, derived (Usage.mayTimeVary: never a succession or binding connector as usage);
    * else stored. */
  def isVariable(r: Resolver, f: Z): B = {
    if (Derived.isA(r, f, Cls.Usage)) {
      return !(Derived.isA(r, f, Cls.SuccessionAsUsage) || Derived.isA(r, f, Cls.BindingConnectorAsUsage)) &&
        mayTimeVary(r, f)
    }
    return Derived.bool(r, f, Feat.Feature_isVariable)
  }

  /** UsageAdapter.mayTimeVary (cached until the usage's caches are cleared): owned by a type that specializes
    * Occurrence, and not a portion, a self link, a happens link, or a composite action. */
  def mayTimeVary(r: Resolver, u: Z): B = {
    r.mayTimeVaryCache.get(u) match {
      case Some(b) => return b
      case _ =>
    }
    val owningType = Derived.owningType(r, u)
    val b: B = owningType >= 0 && specializesLibrary(r, owningType, "Occurrences::Occurrence") &&
      !(Derived.bool(r, u, Feat.Feature_isPortion) || specializesLibrary(r, u, "Links::SelfLink") ||
        specializesLibrary(r, u, "Occurrences::HappensLink") ||
        (Derived.bool(r, u, Feat.Feature_isComposite) && specializesLibrary(r, u, "Actions::Action")))
    r.mayTimeVaryCache = r.mayTimeVaryCache + u ~> b
    return b
  }

  /** TypeUtil.specializes of a library element by name (false if there is none). */
  def specializesLibrary(r: Resolver, t: Z, name: String): B = {
    val e = r.exportedElement(Names.toQualifiedName(name).segments)
    return e >= 0 && Transform.specializes(r = r, sub = t, sup = e, visited = Scopes.newSet)
  }

  /** FeatureAdapter.addFeaturingTypeIfNecessary: a feature with no owning type and no owned type featuring is
    * featured by the given type. */
  def addFeaturingTypeIfNecessary(r: Resolver, f: Z, t: Z): Unit = {
    if (t >= 0 && Derived.owningType(r, f) < 0 && ownedTypeFeaturings(r, f).isEmpty) {
      addFeaturingType(r, f, t)
    }
  }

  /** addImplicitFeaturingTypesIfNecessary, by the adapter's override: ExpressionAdapter's (a bound of a multiplicity
    * range: of an owned cross feature, the featuring types of the end owning it, else as a feature's from the
    * multiplicity's owner; a feature value's expression, as a feature's; else nothing); FeatureAdapter's (a feature
    * owned by a feature, with no implicit featuring types, after its owner is transformed, the owner's featuring
    * types). */
  def addImplicitFeaturingTypesIfNecessary(r: Resolver, f: Z): Unit = {
    if (!Adapters.adapterIs(r, f, Cls.Expression)) {
      featureAddImplicitFeaturingTypes(r, f, Derived.owningNamespace(r, f))
      return
    }
    val owner = Derived.owningNamespace(r, f)
    if (Derived.isA(r, owner, Cls.MultiplicityRange) && isBoundOf(r, owner, f)) {
      val ownerFeature = Derived.owningNamespace(r, owner)
      if (Derived.isA(r, ownerFeature, Cls.Feature)) {
        if (Features.isOwnedCrossFeature(r, ownerFeature) && implicitOf(r, f).isEmpty) {
          addFeaturingTypes(r, f, featuringTypesOf(r, Derived.owningNamespace(r, ownerFeature)))
        } else {
          featureAddImplicitFeaturingTypes(r, f, ownerFeature)
        }
      }
    } else if (Derived.isA(r, Derived.owningMembership(r, f), Cls.FeatureValue)) {
      featureAddImplicitFeaturingTypes(r, f, owner)
    }
  }

  /** FeatureAdapter.addImplicitFeaturingTypesIfNecessary, with the owner (the owning namespace, or for a multiplicity
    * bound, as ExpressionAdapter reassigns it, the multiplicity's owner). */
  def featureAddImplicitFeaturingTypes(r: Resolver, f: Z, owner: Z): Unit = {
    if (Derived.isA(r, owner, Cls.Feature) && implicitOf(r, f).isEmpty) {
      Transform.transform(r, owner)
      addFeaturingTypes(r, f, featuringTypesOf(r, owner))
    }
  }

  /** MultiplicityRange.bound contains e: the upper bound (the second owned member expression, or the only one), and
    * with two, the lower bound (the first). */
  def isBoundOf(r: Resolver, range: Z, e: Z): B = {
    var exprs = ISZ[Z]()
    for (m <- Inheritance.ownedMembers(r, range) if Derived.isA(r, m, Cls.Expression)) {
      exprs = exprs :+ m
    }
    return (exprs.nonEmpty && exprs(0) == e) || (exprs.size >= 2 && exprs(1) == e)
  }

  /** FeatureAdapter.addOwnedCrossFeatureTypeFeaturing: an owned cross feature with no owned type featuring and no
    * implicit featuring types is featured, with two ends, by the other end's types; with more, by a new cartesian
    * product feature (featured by the first other end's types, typed by the next ones', each further end nesting
    * the previous product as its featuring type) that subsets the featuring types of the cross features of the ends
    * its owning end redefines. */
  def addOwnedCrossFeatureTypeFeaturing(r: Resolver, f: Z): Unit = {
    if (!Features.isOwnedCrossFeature(r, f) || ownedTypeFeaturings(r, f).nonEmpty || implicitOf(r, f).nonEmpty) {
      return
    }
    val owningFeature = Inheritance.ownerOf(r, f)
    val ownerOwningType = Derived.owningType(r, owningFeature)
    if (ownerOwningType < 0) {
      return
    }
    val ends = Inheritance.endFeatureOf(r, ownerOwningType)
    val n = ends.size
    if (n == 2) {
      val otherEnd: Z = if (ends(0) == owningFeature) ends(1) else ends(0)
      addFeaturingTypes(r, f, Inheritance.typesOf(r, otherEnd))
    } else if (n > 2) {
      var product = r.md.newElement(Cls.Feature, -1)
      for (otherEnd <- ends if otherEnd != owningFeature) {
        val types0 = Inheritance.typesOf(r, otherEnd)
        val types: ISZ[Z] = if (types0.isEmpty) ISZ(Implied.libraryType(r, ISZ("Base::Anything"))) else types0
        if (ownedTypeFeaturings(r, product).isEmpty) {
          for (t <- types) {
            addTypeFeaturing(r, product, t)
          }
        } else {
          if (ownedTypingsOf(r, product).nonEmpty) {
            val previous = product
            product = r.md.newElement(Cls.Feature, -1)
            val tf = addTypeFeaturing(r, product, previous)
            r.md.insertChild(parent = tf, feature = Feat.Relationship_ownedRelatedElement, position = 0, child = previous)
          }
          for (t <- types) {
            val ft = r.md.newElement(Cls.FeatureTyping, -1)
            r.md.setRefs(ft, Feat.FeatureTyping_typedFeature, ISZ(Ref.Known(product)))
            r.md.setRefs(ft, Feat.FeatureTyping_type, if (t >= 0) ISZ(Ref.Known(t)) else ISZ())
            r.md.insertChild(parent = product, feature = Feat.Element_ownedRelationship,
              position = r.md.childrenOf(product, Feat.Element_ownedRelationship).size, child = ft)
          }
        }
      }
      addFeaturingType(r, f, product)
      for (rf <- Redefinitions.redefinedFeaturesWithComputed(r, owningFeature)
           if rf >= 0 && Derived.bool(r, rf, Feat.Feature_isEnd)) {
        val cf = Features.adapterCrossFeatureOf(r, rf)
        if (cf >= 0) {
          addOwnedCrossFeatureTypeFeaturing(r, cf)
          for (ft <- featuringTypesOf(r, cf) if ft >= 0 && Derived.isA(r, ft, Cls.Feature)) {
            val s = r.md.newElement(Cls.Subsetting, -1)
            r.md.setRefs(s, Feat.Subsetting_subsettingFeature, ISZ(Ref.Known(product)))
            r.md.setRefs(s, Feat.Subsetting_subsettedFeature, ISZ(Ref.Known(ft)))
            r.md.insertChild(parent = product, feature = Feat.Element_ownedRelationship,
              position = r.md.childrenOf(product, Feat.Element_ownedRelationship).size, child = s)
          }
        }
      }
    }
  }

  /** The owned feature typings of a created feature (FeatureTyping children). */
  def ownedTypingsOf(r: Resolver, f: Z): ISZ[Z] = {
    return for (x <- r.md.childrenOf(f, Feat.Element_ownedRelationship) if Derived.isA(r, x, Cls.FeatureTyping)) yield x
  }

  /** FeatureUtil.addTypeFeaturingTo, with its featuring type: a new type featuring, last among the feature's owned
    * relationships. */
  def addTypeFeaturing(r: Resolver, f: Z, t: Z): Z = {
    val tf = r.md.newElement(Cls.TypeFeaturing, -1)
    r.md.setRefs(tf, Feat.TypeFeaturing_featureOfType, ISZ(Ref.Known(f)))
    r.md.setRefs(tf, Feat.TypeFeaturing_featuringType, if (t >= 0) ISZ(Ref.Known(t)) else ISZ())
    r.md.insertChild(parent = f, feature = Feat.Element_ownedRelationship,
      position = r.md.childrenOf(f, Feat.Element_ownedRelationship).size, child = tf)
    return tf
  }
}
