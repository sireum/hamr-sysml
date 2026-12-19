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

  "redefinitions: a redefined feature is stored where the class stores it, or nowhere" in {
    assert(t.storedFeature(Cls.Specialization, Feat.Specialization_general) == Feat.Specialization_general)
    assert(t.storedFeature(Cls.FeatureTyping, Feat.Specialization_general) == Feat.FeatureTyping_type)
    // a chain: general, then FeatureTyping's type, then ConjugatedPortTyping's conjugatedPortDefinition
    assert(t.storedFeature(Cls.ConjugatedPortTyping, Feat.Specialization_general) == Feat.ConjugatedPortTyping_conjugatedPortDefinition)
    assert(t.storedFeature(Cls.ConjugatedPortTyping, Feat.FeatureTyping_type) == Feat.ConjugatedPortTyping_conjugatedPortDefinition)
    assert(t.storedFeature(Cls.CrossSubsetting, Feat.Subsetting_subsettedFeature) == Feat.CrossSubsetting_crossedFeature)
    assert(t.storedFeature(Cls.RequirementUsage, Feat.Element_declaredShortName) == Feat.RequirementUsage_reqId)
    // redefined by derived features: crossingFeature, Usage's mayTimeVary, OwningMembership's ownedMemberName
    assert(t.storedFeature(Cls.CrossSubsetting, Feat.Subsetting_subsettingFeature) == Z(-1))
    assert(t.storedFeature(Cls.PartUsage, Feat.Feature_isVariable) == Z(-1))
    assert(t.storedFeature(Cls.Feature, Feat.Feature_isVariable) == Feat.Feature_isVariable)
    assert(t.featureId(Cls.OwningMembership, "memberName") == None[Z]())
    assert(t.featureId(Cls.Membership, "memberName") == Some(Feat.Membership_memberName))
    // not a feature of the class
    assert(t.storedFeature(Cls.PartDefinition, Feat.Feature_isComposite) == Z(-1))
    // names follow them
    assert(t.featureId(Cls.FeatureTyping, "general") == Some(Feat.FeatureTyping_type))
    assert(t.featureId(Cls.RequirementDefinition, "declaredShortName") == Some(Feat.RequirementDefinition_reqId))
    // the EMF switch tries the class, then its superclasses, in the generated order
    assert(Metamodel.switchOrder(Cls.ConnectionUsage)(0) == Cls.ConnectionUsage)
    val order = Metamodel.switchOrder(Cls.ConnectionUsage).elements
    assert(order.indexOf(Cls.Feature) < order.indexOf(Cls.Usage))
  }

  "generated adapter and implied generalization tables, as the pilot's sources have them" in {
    // EMF's classifier ids: the classes in the ecore's order (Element is the 50th, id 49)
    assert(Metamodel.classifierId.size == t.classes.size && Metamodel.classifierId(Cls.Element) == Z(49))
    // ElementAdapterFactory: FeatureAdapter for Feature; the adapter classes' hierarchy
    assert(Metamodel.adapterCases.size == 118 && Metamodel.adapterCases.elements.contains(Cls.Feature))
    val parents = Metamodel.adapterParents.elements.toMap
    assert(parents(Cls.PartUsage) == Cls.ItemUsage && parents(Cls.Feature) == Cls.Type && parents(Cls.Element) == Z(-1))
    // ImplicitGeneralizationMap: AssociationImpl base Links::Link
    assert(Metamodel.implicitGeneralizations.size == 232)
    assert(Metamodel.implicitGeneralizations.elements.contains((Cls.Association, String("base"), String("Links::Link"))))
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
    // a redefined feature, read through the class that redefines it
    assert(Specialization.general(f, 5) == Some[Ref](Ref.Name("P", ISZ("P"))))
    assert(Specialization.specific(f, 5) == Some[Ref](Ref.Known(4)))
    assert(t.isSubclass(f.classOf(5), Cls.Specialization))
  }
}
