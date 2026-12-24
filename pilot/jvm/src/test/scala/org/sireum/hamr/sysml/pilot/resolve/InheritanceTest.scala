// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat}
import org.sireum.test._

/** The general types kept by Inheritance.generalTypesOf (r.generalTypes): what it returns from them is what it
  * computes. */
class InheritanceTest extends TestSuite {

  /** A file with classes T and G (and H) and a subclassification owned by T whose subclassifier is the name T and
    * whose superclassifier is G: (model, T, the subclassification, G, H). */
  def classes(): (Model, Z, Z, Z, Z) = {
    val b = ElementFileBuilder.create("file:///classes.kerml")
    val root = b.newElement(Cls.Namespace, 0, 1)
    def cls(name: Predef.String): Z = {
      val m = b.newElement(Cls.OwningMembership, 0, 1)
      b.attach(m, root, Feat.Element_ownedRelationship)
      val c = b.newElement(Cls.Class, 0, 1)
      b.attach(c, m, Feat.Relationship_ownedRelatedElement)
      b.addValue(c, Feat.Element_declaredName, Value.Str(String(name)), 0, 1)
      c
    }
    val typ = cls("T")
    val sp = b.newElement(Cls.Subclassification, 0, 1)
    b.attach(sp, typ, Feat.Element_ownedRelationship)
    val gen = cls("G")
    val other = cls("H")
    b.addRef(sp, Feat.Subclassification_subclassifier, Ref.Name("T", ISZ("T")), 0, 1)
    b.addRef(sp, Feat.Subclassification_superclassifier, Ref.Known(gen), -1, -1)
    (Model.create(ISZ(b.freeze()), ISZ(F)), typ, sp, gen, other)
  }

  "general types are not kept while a specialization's specific has failed, and follow it once it resolves" in {
    val (md, typ, sp, gen, _) = classes()
    val r = Resolver.create(md, None(), F)
    r.fail(md.refNumbers(sp, Feat.Subclassification_subclassifier)(0))
    // twice: the first call computes the implied general types, after which T is settled
    assert(Inheritance.generalTypesOf(r, typ, F, -1).isEmpty)
    assert(Inheritance.generalTypesOf(r, typ, F, -1).isEmpty)
    assert(r.generalTypes.get(typ).isEmpty)
    // a change to the file: the failed reference is tried again, and resolves, with no change to T's stamp
    md.setValue(gen, Feat.Element_declaredShortName, Value.Str("g"))
    assert(Inheritance.generalTypesOf(r, typ, F, -1) == ISZ(gen))
    assert(Inheritance.supertypesOf(r, typ, F) == ISZ(gen))
  }

  "general types are not kept when a specific failed while they were computed, even if the file then changed" in {
    // T owns two subclassifications: the first's specific (the name T) has failed, the second's general is tr::G;
    // looking G up in transition tr computes the transition's source, a change to the file, after which the first
    // specific could resolve if read again
    val b = ElementFileBuilder.create("file:///transition.kerml")
    val root = b.newElement(Cls.Namespace, 0, 1)
    def named(c: Z, name: Predef.String, owner: Z, membership: Z): Z = {
      val m = b.newElement(membership, 0, 1)
      b.attach(m, owner, Feat.Element_ownedRelationship)
      val g = b.newElement(c, 0, 1)
      b.attach(g, m, Feat.Relationship_ownedRelatedElement)
      b.addValue(g, Feat.Element_declaredName, Value.Str(String(name)), 0, 1)
      g
    }
    val typ = named(Cls.Class, "T", root, Cls.OwningMembership)
    val sp1 = b.newElement(Cls.Subclassification, 0, 1)
    b.attach(sp1, typ, Feat.Element_ownedRelationship)
    val sp2 = b.newElement(Cls.Subclassification, 0, 1)
    b.attach(sp2, typ, Feat.Element_ownedRelationship)
    val other = named(Cls.Class, "H", root, Cls.OwningMembership)
    val tr = named(Cls.TransitionUsage, "tr", root, Cls.OwningMembership)
    named(Cls.Feature, "p", tr, Cls.ParameterMembership)
    val gen = named(Cls.Class, "G", tr, Cls.OwningMembership)
    b.addRef(sp1, Feat.Subclassification_subclassifier, Ref.Name("T", ISZ("T")), 0, 1)
    b.addRef(sp1, Feat.Subclassification_superclassifier, Ref.Known(other), -1, -1)
    b.addRef(sp2, Feat.Subclassification_subclassifier, Ref.Known(typ), -1, -1)
    b.addRef(sp2, Feat.Subclassification_superclassifier, Ref.Name("tr::G", ISZ("tr", "G")), 0, 1)
    val md = Model.create(ISZ(b.freeze()), ISZ(F))
    val r = Resolver.create(md, None(), F)
    Implied.typeComputeImplicitGeneralTypes(r, typ)
    val n = md.refNumbers(sp1, Feat.Subclassification_subclassifier)(0)
    r.fail(n)
    val changes = md.changes(0)
    assert(Inheritance.generalTypesOf(r, typ, F, -1) == ISZ(gen))
    assert(md.changes(0) != changes) // the transition's source was computed
    assert(r.links(n) == Resolver.Failed) // the failed specific was not read again
    assert(r.generalTypes.get(typ).isEmpty)
    // read again (the file changed since it failed), the first specific resolves
    assert(Inheritance.generalTypesOf(r, typ, F, -1) == ISZ(other, gen))
  }

  "general types are kept once settled, and computed again when the type's stamp changes" in {
    val (md, typ, sp, gen, other) = classes()
    val r = Resolver.create(md, None(), F)
    assert(Inheritance.generalTypesOf(r, typ, F, -1) == ISZ(gen))
    assert(Inheritance.generalTypesOf(r, typ, F, -1) == ISZ(gen))
    assert(r.generalTypes.get(typ) == Some((md.stampOf(typ), ISZ(gen))))
    // excluding the implied ones, or with skip, nothing is read from or kept in them
    assert(Inheritance.generalTypesOf(r, typ, T, -1) == ISZ(gen))
    // the subclassification's superclassifier set: a change to T's stamp (its container)
    md.setRefs(sp, Feat.Subclassification_superclassifier, ISZ(Ref.Known(other)))
    assert(Inheritance.generalTypesOf(r, typ, F, -1) == ISZ(other))
    assert(Inheritance.generalTypesOf(r, typ, F, -1) == Inheritance.supertypesOf(r, typ, F))
  }
}
