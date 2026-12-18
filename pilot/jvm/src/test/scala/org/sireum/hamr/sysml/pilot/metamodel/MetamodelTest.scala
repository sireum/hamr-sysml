// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.metamodel

import org.sireum._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.test._

/** The generated metamodel tables and accessors. */
class MetamodelTest extends TestSuite {

  val t: ClassTable = Metamodel.table

  "classes: superclasses first, subclass checks, reserved names" in {
    assert(Metamodel.release == hamr.sysml.kerml.Pilot.release)
    assert(t.classes.size == 175 && t.features.size == 85 && t.enums.size == 7)
    assert(t.classes(Cls.Element).name == String("Element") && Cls.Element == Z(0))
    // a class comes after its superclasses
    for (c <- t.classes.indices; s <- t.classes(c).supers) assert(s < c)
    assert(t.isSubclass(Cls.PartUsage, Cls.Feature) && t.isSubclass(Cls.PartUsage, Cls.Element))
    assert(!t.isSubclass(Cls.Feature, Cls.PartUsage) && !t.isSubclass(Cls.PartDefinition, Cls.Feature))
    assert(t.classes(Cls.InvariantClass).name == String("Invariant"))
    assert(t.classId("FeatureTyping") == Some(Cls.FeatureTyping))
  }

  "features: kinds, owners, inherited lookup, defaults, enumerations" in {
    // features: kinds, owners, inherited lookup, defaults
    assert(t.features(Feat.Element_ownedRelationship).kind == FeatureKind.Containment)
    assert(Feat.Element_ownedRelationship < Feat.Relationship_ownedRelatedElement)
    assert(t.features(Feat.FeatureTyping_type).kind == FeatureKind.Ref)
    assert(t.features(Feat.FeatureTyping_type).typ == Cls.Type)
    assert(t.featureId(Cls.PartUsage, "isComposite") == Some(Feat.Feature_isComposite))
    assert(t.featureId(Cls.PartDefinition, "isComposite") == None[Z]())
    assert(t.features(Feat.Feature_direction).kind == FeatureKind.Enum)
    assert(t.enums(t.features(Feat.Feature_direction).typ).name == String("FeatureDirectionKind"))
    assert(t.features(Feat.Feature_isUnique).default == Some(String("true")))
    assert(t.features(Feat.Element_aliasIds).many && !t.features(Feat.Element_declaredName).many)
    // the container references are not stored features
    for (f <- t.features) assert(f.name != String("owningRelationship") && f.name != String("owningRelatedElement"))
    val vk = t.enums(t.enumId("VisibilityKind").get)
    assert(vk.literals(VisibilityKind.PUBLIC) == String("public") && vk.literals(VisibilityKind.PRIVATE) == String("private"))
  }

  "accessors read a file built with the metamodel's ids" in {
    // part def P; part p : P; as the pilot's parser makes it, read through the accessors
    val b = ElementFileBuilder.create("test.sysml")
    val ns = b.newElement(Cls.Namespace, 0, 26)
    val om = b.newElement(Cls.OwningMembership, 0, 11)
    b.attach(om, ns, Feat.Element_ownedRelationship)
    val pd = b.newElement(Cls.PartDefinition, 0, 11)
    b.attach(pd, om, Feat.Relationship_ownedRelatedElement)
    b.addValue(pd, Feat.Element_declaredName, Value.Str("P"), 9, 1)
    val fm = b.newElement(Cls.FeatureMembership, 12, 14)
    b.attach(fm, ns, Feat.Element_ownedRelationship)
    val pu = b.newElement(Cls.PartUsage, 12, 14)
    b.attach(pu, fm, Feat.Relationship_ownedRelatedElement)
    b.addValue(pu, Feat.Element_declaredName, Value.Str("p"), 17, 1)
    b.addValue(pu, Feat.Feature_direction, Value.Enum(FeatureDirectionKind.IN), 12, 2)
    val ft = b.newElement(Cls.FeatureTyping, 21, 4)
    b.attach(ft, pu, Feat.Element_ownedRelationship)
    b.addRef(ft, Feat.FeatureTyping_type, Ref.Name("P", ISZ("P")), 23, 1)
    b.addRef(ft, Feat.FeatureTyping_typedFeature, Ref.Known(pu), -1, -1)
    val f = b.freeze()

    assert(Element.ownedRelationship(f, 0) == ISZ[Z](1, 3))
    assert(Relationship.ownedRelatedElement(f, 1) == ISZ[Z](2))
    assert(Element.declaredName(f, 2) == Some(String("P")))
    assert(Element.declaredName(f, 4) == Some(String("p")))
    assert(Feature.direction(f, 4) == Some(FeatureDirectionKind.IN))
    assert(Feature.isComposite(f, 4) == None[B]()) // not written
    assert(FeatureTyping.typ(f, 5) == Some[Ref](Ref.Name("P", ISZ("P"))))
    assert(FeatureTyping.typedFeature(f, 5) == Some[Ref](Ref.Known(4)))
    assert(t.isSubclass(f.classOf(5), Cls.Specialization))
  }
}
