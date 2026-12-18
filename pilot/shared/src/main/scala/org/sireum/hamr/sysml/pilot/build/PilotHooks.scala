// #Sireum
/*****************************************************************************
 * SysML 2 Pilot Implementation
 * Copyright (c) 2021-2022, 2024-2026 Model Driven Solutions, Inc.
 * Copyright (c) 2026 Obeo
 * Copyright (c) 2026 Budapest University of Technology and Economics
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
 * KerML/SysML front end: the write hooks of OperandEList (org/omg/sysml/util/OperandEList.java, (c) 2022,
 * 2026 Model Driven Solutions, Inc.), with TypeUtil.addOwnedParameterTo and addBoundFeatureTo
 * (org/omg/sysml/util/TypeUtil.java) and FeatureUtil.addFeatureValueTo (org/omg/sysml/util/FeatureUtil.java,
 * (c) 2021-2025 Model Driven Solutions, Inc., 2026 Budapest University of Technology and Economics, 2026
 * Obeo), and of Usage_isReference_SettingDelegate (org/omg/sysml/delegate/setting/
 * Usage_isReference_SettingDelegate.java, (c) 2022 Model Driven Solutions, Inc.), and of
 * RequirementUsageImpl.setDeclaredShortName and RequirementDefinitionImpl.setDeclaredShortName
 * (org/omg/sysml/lang/sysml/impl, EMF-generated, with no notices of their own). Changed: they write into
 * HAMR's element files (ElementFileBuilder) instead of EMF objects.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.build

import org.sireum._
import org.sireum.hamr.sysml.kerml.build.Hooks
import org.sireum.hamr.sysml.kerml.model.{ElementFileBuilder, Value}
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, FeatureDirectionKind, Metamodel, VisibilityKind}

/** The assignments that the pilot implements in code: of features it does not store (operand and
  * isReference), and of a requirement's declaredShortName, which is its reqId. */
@record class PilotHooks() extends Hooks {

  def addElement(b: ElementFileBuilder, owner: Z, feature: String, value: Z): B = {
    if (feature == "operand") {
      PilotHooks.addOwnedParameterTo(b, owner, value)
      return T
    }
    return F
  }

  def setValue(b: ElementFileBuilder, owner: Z, feature: String, v: Value, offset: Z, length: Z): B = {
    if (feature == "declaredShortName") {
      // RequirementUsageImpl and RequirementDefinitionImpl.setDeclaredShortName: setReqId
      val c = b.classOf(owner)
      if (Metamodel.table.isSubclass(c, Cls.RequirementUsage)) {
        b.addValue(e = owner, feature = Feat.RequirementUsage_reqId, v = v, off = offset, len = length)
        return T
      }
      if (Metamodel.table.isSubclass(c, Cls.RequirementDefinition)) {
        b.addValue(e = owner, feature = Feat.RequirementDefinition_reqId, v = v, off = offset, len = length)
        return T
      }
      return F
    }
    if (feature == "isReference") {
      // Usage_isReference_SettingDelegate.set: isComposite is the negation of isReference
      v match {
        case v: Value.Bool =>
          b.addValue(e = owner, feature = Feat.Feature_isComposite, v = Value.Bool(!v.value), off = offset, len = length)
          return T
        case _ =>
      }
    }
    return F
  }
}

object PilotHooks {

  /** OperandEList.addUnique: TypeUtil.addOwnedParameterTo(expression, value), then the membership's
    * visibility private. addOwnedParameterTo: a ParameterMembership whose owned member parameter is a new
    * Feature, with direction in, bound to value by a FeatureValue (addBoundFeatureTo, and
    * FeatureUtil.addFeatureValueTo), added to the expression's ownedRelationship. */
  def addOwnedParameterTo(b: ElementFileBuilder, expression: Z, value: Z): Unit = {
    val feature = b.newElement(Cls.Feature, -1, -1)
    // FeatureUtil.addFeatureValueTo: FeatureValue.setValue makes value its owned related element
    val featureValue = b.newElement(Cls.FeatureValue, -1, -1)
    b.attach(value, featureValue, Feat.Relationship_ownedRelatedElement)
    b.attach(featureValue, feature, Feat.Element_ownedRelationship)
    // FeatureMembership.setOwnedMemberFeature makes the feature its owned related element
    val membership = b.newElement(Cls.ParameterMembership, -1, -1)
    b.attach(feature, membership, Feat.Relationship_ownedRelatedElement)
    b.attach(membership, expression, Feat.Element_ownedRelationship)
    b.addValue(e = feature, feature = Feat.Feature_direction, v = Value.Enum(FeatureDirectionKind.IN), off = -1, len = -1)
    b.addValue(e = membership, feature = Feat.Membership_visibility, v = Value.Enum(VisibilityKind.PRIVATE), off = -1, len = -1)
  }
}
