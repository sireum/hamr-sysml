// #Sireum
/*****************************************************************************
 * SysML 2 Pilot Implementation
 * Copyright (c) 2019-2026 Model Driven Solutions, Inc.
 * Copyright (c) 2023 Mgnite Inc.
 * Copyright (c) 2024, 2026 Budapest University of Technology and Economics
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
 * KerML/SysML front end:
 * - KerMLLinker.postProcessAll and doGetPostProcessor (org.omg.kerml.xtext/.../scoping/KerMLLinker.java,
 *   (c) 2020-2021, 2024, 2026 Model Driven Solutions, Inc., 2024 Budapest University of Technology and
 *   Economics, 2026 Obeo), and SysMLLinker.doGetPostProcessor;
 * - KerMLParserPostProcessorFactory and SysMLParserPostProcessorFactory ((c) 2026 Obeo, 2026 Model Driven
 *   Solutions, Inc.), and the postProcess methods of the post-processors in org.omg.kerml.xtext/.../
 *   postprocessing and org.omg.sysml.xtext/.../postprocessing, of: Annotation, Comment, Conjugation,
 *   Dependency, Differencing, Disjoining, Element, EndFeatureMembership, FeatureChainExpression,
 *   FeatureInverting, Feature, FeatureReferenceExpression, FeatureTyping, Import, InstantiationExpression,
 *   Intersecting, LiteralString, Membership, NamespaceImport, ParameterMembership, Redefinition,
 *   ReferenceSubsetting, Specialization, Subclassification, Subsetting, TextualRepresentation, TypeFeaturing,
 *   Unioning, AttributeUsage, ConnectionUsage, Definition, ItemUsage, OccurrenceUsage, PortConjugation,
 *   PortUsage and Usage (each (c) 2026 Obeo and/or 2026 Model Driven Solutions, Inc.). The post-processors
 *   of AnnotatingElement, Classifier, Expression, FeatureMembership, InvocationExpression, LiteralExpression,
 *   Namespace, OwningMembership, Relationship, Step, Type, ActionUsage, CalculationUsage, CaseUsage and
 *   PartUsage have only a constructor and getTarget: only which post-processor each extends is used;
 * - from org.omg.sysml.logic/src/main/java/org/omg/sysml/util: ElementUtil.unescapeString and
 *   processCommentBody ((c) 2019, 2020, 2022, 2024, 2025 Model Driven Solutions, Inc., 2023 Mgnite Inc.,
 *   2026 Obeo), TypeUtil.addResultParameterTo, addOwnedFeatureTo and addMultiplicityTo ((c) 2021-2022,
 *   2024-2026 Model Driven Solutions, Inc., 2026 Obeo, 2026 Budapest University of Technology and
 *   Economics), UsageUtil.getExpectedFeaturingTypeOf ((c) 2021-2026 Model Driven Solutions, Inc.),
 *   ExpressionUtil.prepareSourceTargetFeature ((c) 2021-2023, 2025-2026 Model Driven Solutions, Inc., 2026
 *   Obeo), NamespaceUtil.getOwnedMembersOf ((c) 2021-2025 Model Driven Solutions, Inc.);
 * - the derived properties these read, from org.omg.sysml.logic/.../delegate (owningRelatedElement,
 *   owningMembership, owningFeatureMembership, owningType, owner, ownedMemberFeature and its redefinitions,
 *   ownedMemberElement, importOwningNamespace, conjugatedPortDefinition, parameterDirection), each
 *   (c) Model Driven Solutions, Inc.
 * Changed: they read and change HAMR's element files (ElementFileEditor) instead of EMF objects; the
 * post-processors' class hierarchy is a table.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.build

import org.sireum._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.pilot.metamodel._

/** What the pilot's linker does to a file's elements after parsing, before anything is resolved: it runs a
  * post-processor on every element, in containment pre-order (KerMLLinker.postProcessAll). A post-processor
  * fills in the ends of relationships that the source leaves implicit (a feature typing's typedFeature is the
  * feature that owns it), unescapes names and strings, sets flags (isEnd, isComposite, isVariable,
  * direction), and adds elements: result parameters, multiplicities, and the target feature of a feature
  * chain's source. The elements it adds are not post-processed here. The pilot's iterator visits some of them
  * (those added below an element it has not reached yet), but their post-processors change nothing: no names, a
  * result parameter's direction is already out, and a feature membership or multiplicity has nothing to do. */
object PostProcessors {

  val t: ClassTable = Metamodel.table

  /** The post-processors, each as the class it is for, with the class of the one it extends (-1 for
    * ElementParserPostProcessor). The factories have a case for each but OwningMembership's: the first 39 are
    * KerMLParserPostProcessorFactory's, the rest those SysMLParserPostProcessorFactory adds. */
  val postProcessors: ISZ[(Z, Z)] = ISZ(
    (Cls.Element, -1),
    (Cls.AnnotatingElement, Cls.Element),
    (Cls.Annotation, Cls.Relationship),
    (Cls.Classifier, Cls.Type),
    (Cls.Comment, Cls.AnnotatingElement),
    (Cls.Conjugation, Cls.Relationship),
    (Cls.Dependency, Cls.Relationship),
    (Cls.Differencing, Cls.Relationship),
    (Cls.Disjoining, Cls.Relationship),
    (Cls.EndFeatureMembership, Cls.FeatureMembership),
    (Cls.Expression, Cls.Step),
    (Cls.Feature, Cls.Type),
    (Cls.FeatureChainExpression, Cls.InvocationExpression),
    (Cls.FeatureMembership, Cls.OwningMembership),
    (Cls.FeatureInverting, Cls.Relationship),
    (Cls.FeatureReferenceExpression, Cls.Expression),
    (Cls.FeatureTyping, Cls.Specialization),
    (Cls.InstantiationExpression, Cls.Expression),
    (Cls.Import, Cls.Relationship),
    (Cls.Intersecting, Cls.Relationship),
    (Cls.InvocationExpression, Cls.InstantiationExpression),
    (Cls.LiteralExpression, Cls.Expression),
    (Cls.LiteralString, Cls.LiteralExpression),
    (Cls.Membership, Cls.Relationship),
    (Cls.Namespace, Cls.Element),
    (Cls.NamespaceImport, Cls.Import),
    (Cls.OwningMembership, Cls.Membership),
    (Cls.ParameterMembership, Cls.FeatureMembership),
    (Cls.Redefinition, Cls.Subsetting),
    (Cls.ReferenceSubsetting, Cls.Subsetting),
    (Cls.Relationship, Cls.Element),
    (Cls.Specialization, Cls.Relationship),
    (Cls.Step, Cls.Feature),
    (Cls.Subclassification, Cls.Specialization),
    (Cls.Subsetting, Cls.Specialization),
    (Cls.TextualRepresentation, Cls.AnnotatingElement),
    (Cls.Type, Cls.Namespace),
    (Cls.TypeFeaturing, Cls.Relationship),
    (Cls.Unioning, Cls.Relationship),
    // SysML
    (Cls.ActionUsage, Cls.OccurrenceUsage),
    (Cls.CalculationUsage, Cls.ActionUsage),
    (Cls.CaseUsage, Cls.CalculationUsage),
    (Cls.ConnectionUsage, Cls.PartUsage),
    (Cls.Definition, Cls.Classifier),
    (Cls.ItemUsage, Cls.OccurrenceUsage),
    (Cls.OccurrenceUsage, Cls.Usage),
    (Cls.PartUsage, Cls.ItemUsage),
    (Cls.PortConjugation, Cls.Conjugation),
    (Cls.PortUsage, Cls.OccurrenceUsage),
    (Cls.Usage, Cls.Feature),
    (Cls.AttributeUsage, Cls.Usage))

  val kermlCount: Z = 39

  /** For each class, its post-processor: the first of the EMF switch's cases for the class that the factory
    * has (KerML's factory, or SysML's, which extends it). */
  @pure def caseOf(c: Z, isSysML: B): Z = {
    val n: Z = if (isSysML) postProcessors.size else kermlCount
    for (x <- Metamodel.switchOrder(c) if x != Cls.OwningMembership; k <- 0 until n if postProcessors(k)._1 == x) {
      return x
    }
    halt(s"no post-processor for ${t.classes(c).name}")
  }

  /** A case's post-processor and those it extends, ElementParserPostProcessor first (the order in which its
    * postProcess runs them, each calling super.postProcess() first). */
  @pure def chainOf(x: Z): ISZ[Z] = {
    var r = ISZ[Z]()
    var c = x
    while (c >= 0) {
      r = c +: r
      var parent: Z = -2
      for (k <- postProcessors.indices if postProcessors(k)._1 == c) {
        parent = postProcessors(k)._2
      }
      if (parent == -2) {
        halt(s"no post-processor for ${t.classes(c).name}")
      }
      c = parent
    }
    return r
  }

  /** For each class, its post-processor's chain: SysML's factory, and KerML's. */
  val sysmlChains: ISZ[ISZ[Z]] = for (c <- t.classes.indices) yield
    if (t.classes(c).isAbstract) ISZ[Z]() else chainOf(caseOf(c, T))
  val kermlChains: ISZ[ISZ[Z]] = for (c <- t.classes.indices) yield
    if (t.classes(c).isAbstract) ISZ[Z]() else chainOf(caseOf(c, F))

  /** KerMLLinker.postProcessAll: the post-processor of each element of a file, in containment pre-order. */
  def postProcessAll(file: ElementFile, isSysML: B): ElementFile = {
    val pp = PostProcessing(ed = ElementFileEditor.create(file))
    val chains: ISZ[ISZ[Z]] = if (isSysML) sysmlChains else kermlChains
    for (e <- 0 until file.size) {
      val chain = chains(file.classOf(e))
      val leaf = chain(chain.size - 1)
      for (step <- chain) {
        pp.postProcess(e, step, leaf)
      }
    }
    return pp.ed.toFile()
  }

  /** UsageParserPostProcessor.NON_COMPOSITE_USAGE_TYPES */
  val nonCompositeUsageTypes: ISZ[Z] = ISZ(Cls.AttributeUsage, Cls.BindingConnectorAsUsage,
    Cls.EventOccurrenceUsage, Cls.ExhibitStateUsage, Cls.IncludeUseCaseUsage, Cls.PerformActionUsage,
    Cls.ReferenceUsage, Cls.SuccessionAsUsage)

  // ---------------------------------------------------------------- strings

  /** ElementUtil.unescapeString: a name or string in quotes (' or "), without them and with its escapes
    * replaced (\b \t \n \f \r \" \' \\, and a space for any other); other text as it is. (Character
    * work is costly in Slang: one pass counts, one fills an array of that size, with while loops.) */
  @pure def unescapeString(literal: String): String = {
    val cs = conversions.String.toCis(literal)
    val n = cs.size
    if (n == 0 || (cs(0) != '"' && cs(0) != '\'')) {
      return literal
    }
    var size: Z = 0
    var i: Z = 1
    while (i < n - 1) {
      i = if (cs(i) == '\\') i + 2 else i + 1
      size = size + 1
    }
    val r = MSZ.create(size, ' ')
    var k: Z = 0
    i = 1
    while (i < n - 1) {
      val c = cs(i)
      if (c == '\\') {
        val d = cs(i + 1)
        r(k) = if (d == 'b') '\b' else if (d == 't') '\t' else if (d == 'n') '\n' else if (d == 'f') '\f'
          else if (d == 'r') '\r' else if (d == '"') '"' else if (d == '\'') '\'' else if (d == '\\') '\\' else ' '
        i = i + 2
      } else {
        r(k) = c
        i = i + 1
      }
      k = k + 1
    }
    return conversions.String.fromCms(r)
  }

  /** Java's \s: space, \t, \n, \u000B, \f, \r */
  @strictpure def isSpace(c: C): B = c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r'

  /** ElementUtil.processCommentBody: a comment's text without its first /&#42;, the spaces after it, and a
    * closing &#42;/; with more than one line, each line without its leading spaces and a leading &#42; (and one
    * space after it), joined by \n. Lines end at \n or \r\n, and empty lines at the end are dropped (Java's
    * String.split). The text is read through at(j), which skips the removed /&#42;. */
  @pure def processCommentBody(body: String): String = {
    val cs = conversions.String.toCis(body)
    val n0 = cs.size
    // replaceFirst("/\\*", "")
    var cut: Z = -1
    var i: Z = 0
    while (cut < 0 && i + 1 < n0) {
      if (cs(i) == '/' && cs(i + 1) == '*') {
        cut = i
      }
      i = i + 1
    }
    val removed = cut
    val n: Z = if (removed < 0) n0 else n0 - 2
    @strictpure def at(j: Z): C = if (removed < 0 || j < removed) cs(j) else cs(j + 2)
    // replaceFirst("^\\s*", ""), then the closing */
    var start: Z = 0
    while (start < n && isSpace(at(start))) {
      start = start + 1
    }
    var end = n
    if (end - start >= 2 && at(end - 2) == '*' && at(end - 1) == '/') {
      end = end - 2
    }
    // split("\\r?\\n"), without the empty lines at the end: (from, to) of each line
    val froms = Buffer.create[Z]()
    val tos = Buffer.create[Z]()
    var from = start
    i = start
    while (i < end) {
      if (at(i) == '\n') {
        froms.append(from)
        tos.append(if (i > from && at(i - 1) == '\r') i - 1 else i)
        from = i + 1
      }
      i = i + 1
    }
    froms.append(from)
    tos.append(end)
    var lines = froms.size
    while (lines > 1 && froms.data(lines - 1) == tos.data(lines - 1)) {
      lines = lines - 1
    }
    // each line's kept part: all of it if there is one line; else without leading spaces and a leading * or "* "
    val keepFrom = MSZ.create(lines, 0)
    var size: Z = 0
    var j: Z = 0
    while (j < lines) {
      var a = froms.data(j)
      val b = tos.data(j)
      if (lines > 1) {
        while (a < b && isSpace(at(a))) {
          a = a + 1
        }
        if (a < b && at(a) == '*') {
          a = if (a + 1 < b && at(a + 1) == ' ') a + 2 else a + 1
        }
      }
      keepFrom(j) = a
      size = size + (b - a) + (if (j > 0) 1 else 0)
      j = j + 1
    }
    val r = MSZ.create(size, ' ')
    var k: Z = 0
    j = 0
    while (j < lines) {
      if (j > 0) {
        r(k) = '\n'
        k = k + 1
      }
      var x = keepFrom(j)
      val b = tos.data(j)
      while (x < b) {
        r(k) = at(x)
        k = k + 1
        x = x + 1
      }
      j = j + 1
    }
    return conversions.String.fromCms(r)
  }
}

/** The post-processors of one file's elements, reading and changing them through its editor (the pilot's
  * post-processors each hold their element; here e is passed). */
@record class PostProcessing(val ed: ElementFileEditor) {

  @pure def isA(e: Z, c: Z): B = {
    return e >= 0 && PostProcessors.t.isSubclass(ed.classOf(e), c)
  }

  /** Where e's class stores feature f (-1: nowhere, a derived feature redefines it). */
  @pure def stored(e: Z, f: Z): Z = {
    return PostProcessors.t.storedFeature(ed.classOf(e), f)
  }

  /** Relationship.ownedRelatedElement */
  @pure def ownedRelatedElements(e: Z): ISZ[Z] = {
    return ed.childrenOf(e, Feat.Relationship_ownedRelatedElement)
  }

  /** Element.ownedRelationship */
  @pure def ownedRelationships(e: Z): ISZ[Z] = {
    return ed.childrenOf(e, Feat.Element_ownedRelationship)
  }

  /** Relationship_owningRelatedElement_SettingDelegate: the element whose ownedRelationship e is, or -1. */
  @pure def owningRelatedElement(e: Z): Z = {
    return if (ed.containmentOf(e) == Feat.Element_ownedRelationship) ed.containerOf(e) else -1
  }

  /** Element.owningRelationship: the relationship whose ownedRelatedElement e is, or -1. */
  @pure def owningRelationship(e: Z): Z = {
    return if (ed.containmentOf(e) == Feat.Relationship_ownedRelatedElement) ed.containerOf(e) else -1
  }

  /** Element_owner_SettingDelegate */
  @pure def owner(e: Z): Z = {
    val r = owningRelationship(e)
    return if (r < 0) -1 else owningRelatedElement(r)
  }

  /** FeatureMembership_owningType_SettingDelegate (membershipOwningNamespace, if a Type) */
  @pure def membershipOwningType(membership: Z): Z = {
    val o = owningRelatedElement(membership)
    return if (isA(o, Cls.Type)) o else -1
  }

  /** Feature_owningType_SettingDelegate, through Element_owningMembership and
    * Feature_owningFeatureMembership */
  @pure def owningType(feature: Z): Z = {
    val m = owningRelationship(feature)
    return if (isA(m, Cls.FeatureMembership)) membershipOwningType(m) else -1
  }

  /** The class that a membership's owned member feature must have (FeatureMembership_ownedMemberFeature and
    * the delegates of the features that redefine it, such as ParameterMembership's ownedMemberParameter). */
  @pure def memberFeatureClass(membership: Z): Z = {
    val c = ed.classOf(membership)
    if (PostProcessors.t.isSubclass(c, Cls.ActorMembership) || PostProcessors.t.isSubclass(c, Cls.StakeholderMembership)) {
      return Cls.PartUsage
    } else if (PostProcessors.t.isSubclass(c, Cls.SubjectMembership)) {
      return Cls.Usage
    } else if (PostProcessors.t.isSubclass(c, Cls.ObjectiveMembership)) {
      return Cls.RequirementUsage
    } else if (PostProcessors.t.isSubclass(c, Cls.RequirementConstraintMembership)) {
      return Cls.ConstraintUsage
    } else if (PostProcessors.t.isSubclass(c, Cls.ResultExpressionMembership)) {
      return Cls.Expression
    } else if (PostProcessors.t.isSubclass(c, Cls.StateSubactionMembership)) {
      return Cls.ActionUsage
    } else if (PostProcessors.t.isSubclass(c, Cls.TransitionFeatureMembership)) {
      return Cls.Step
    } else if (PostProcessors.t.isSubclass(c, Cls.ViewRenderingMembership)) {
      return Cls.RenderingUsage
    } else {
      return Cls.Feature
    }
  }

  /** FeatureMembership.ownedMemberFeature (ParameterMembership.ownedMemberParameter): the first owned related
    * element, if it is of the membership's member class; -1 otherwise. */
  @pure def ownedMemberFeature(membership: Z): Z = {
    val rs = ownedRelatedElements(membership)
    return if (rs.nonEmpty && isA(rs(0), memberFeatureClass(membership))) rs(0) else -1
  }

  /** A boolean feature's value: the one set or written, else the default (Initialization), else false. */
  @pure def bool(e: Z, f: Z): B = {
    val sf = stored(e, f)
    if (sf < 0) {
      return F
    }
    ed.value(e, sf) match {
      case Some(v: Value.Bool) => return v.value
      case Some(v) => halt(s"${ed.file.uri}: ${PostProcessors.t.features(sf).name} of element $e is not a boolean: $v")
      case _ =>
    }
    Initialization.default(ed.classOf(e), sf) match {
      case Some(v: Value.Bool) => return v.value
      case _ => return F
    }
  }

  def setBool(e: Z, f: Z, v: B): Unit = {
    val sf = stored(e, f)
    if (sf >= 0) {
      ed.setValue(e, sf, Value.Bool(v))
    }
  }

  /** An enumeration feature's literal, or -1 for null (none of the features read here has a default). */
  @pure def enumLiteral(e: Z, f: Z): Z = {
    val sf = stored(e, f)
    if (sf < 0) {
      return -1
    }
    ed.value(e, sf) match {
      case Some(v: Value.Enum) => return v.literal
      case Some(v) => halt(s"${ed.file.uri}: ${PostProcessors.t.features(sf).name} of element $e is not an enumeration value: $v")
      case _ => return -1
    }
  }

  def setEnum(e: Z, f: Z, literal: Z): Unit = {
    val sf = stored(e, f)
    if (sf >= 0) {
      ed.setValue(e, sf, Value.Enum(literal))
    }
  }

  /** target.setX(ElementUtil.unescapeString(target.getX())) for a string feature X. */
  def unescapeFeature(e: Z, f: Z): Unit = {
    val sf = stored(e, f)
    if (sf >= 0) {
      ed.str(e, sf) match {
        case Some(s) =>
          val u = PostProcessors.unescapeString(s)
          if (u != s) {
            ed.setValue(e, sf, Value.Str(u))
          }
        case _ =>
      }
    }
  }

  /** target.setX(ElementUtil.processCommentBody(target.getX())) for a string feature X. */
  def processBody(e: Z, f: Z): Unit = {
    val sf = stored(e, f)
    if (sf >= 0) {
      ed.str(e, sf) match {
        case Some(s) =>
          val u = PostProcessors.processCommentBody(s)
          if (u != s) {
            ed.setValue(e, sf, Value.Str(u))
          }
        case _ =>
      }
    }
  }

  /** obj.eGet(f, false) == null for a reference f: e's class stores f, and e has no reference for it. */
  @pure def isUnset(e: Z, f: Z): B = {
    val sf = stored(e, f)
    return sf >= 0 && !ed.hasRef(e, sf)
  }

  /** obj.setF(target) for a reference f (nothing if target is null, or nothing stores f in e's class). */
  def setRef(e: Z, f: Z, target: Z): Unit = {
    val sf = stored(e, f)
    if (sf >= 0 && target >= 0) {
      ed.addRef(e, sf, Ref.Known(target))
    }
  }

  /** If f is unset: the last owned related element. */
  def setLastIfUnset(e: Z, f: Z): Unit = {
    if (isUnset(e, f)) {
      val rs = ownedRelatedElements(e)
      if (rs.nonEmpty) {
        setRef(e, f, rs(rs.size - 1))
      }
    }
  }

  /** If f is unset: the owning related element if it is an ownerClass, else the first owned related element. */
  def setOwnerOrFirstIfUnset(e: Z, f: Z, ownerClass: Z): Unit = {
    if (isUnset(e, f)) {
      val o = owningRelatedElement(e)
      if (isA(o, ownerClass)) {
        setRef(e, f, o)
      } else {
        val rs = ownedRelatedElements(e)
        if (rs.nonEmpty) {
          setRef(e, f, rs(0))
        }
      }
    }
  }

  /** If f is unset: the owning related element if it is an ownerClass. */
  def setOwnerIfUnset(e: Z, f: Z, ownerClass: Z): Unit = {
    if (isUnset(e, f)) {
      val o = owningRelatedElement(e)
      if (isA(o, ownerClass)) {
        setRef(e, f, o)
      }
    }
  }

  // ---------------------------------------------------------------- the post-processors

  /** The postProcess of case step's post-processor, without its super.postProcess(), for element e, whose
    * post-processor is case leaf's (for the methods that subclasses override). */
  def postProcess(e: Z, step: Z, leaf: Z): Unit = {
    if (step == Cls.Element) {
      unescapeFeature(e, Feat.Element_declaredName)
      unescapeFeature(e, Feat.Element_declaredShortName)
    } else if (step == Cls.Annotation) {
      if (isUnset(e, Feat.Annotation_annotatedElement)) {
        val o = owningRelatedElement(e)
        if (o >= 0 && !isA(o, Cls.AnnotatingElement)) {
          setRef(e, Feat.Annotation_annotatedElement, o)
        }
      }
    } else if (step == Cls.Comment) {
      unescapeFeature(e, Feat.Comment_locale)
      processBody(e, Feat.Comment_body)
    } else if (step == Cls.TextualRepresentation) {
      unescapeFeature(e, Feat.TextualRepresentation_language)
      processBody(e, Feat.TextualRepresentation_body)
    } else if (step == Cls.Conjugation) {
      setOwnerOrFirstIfUnset(e, Feat.Conjugation_conjugatedType, Cls.Type)
      setLastIfUnset(e, Feat.Conjugation_originalType)
    } else if (step == Cls.PortConjugation) {
      if (isUnset(e, Feat.PortConjugation_originalPortDefinition)) {
        // PortConjugation_conjugatedPortDefinition_SettingDelegate: the owning type, if a conjugated port
        // definition (Conjugation_owningType_SettingDelegate)
        val d = owningRelatedElement(e)
        if (isA(d, Cls.ConjugatedPortDefinition)) {
          val o = owner(d)
          if (isA(o, Cls.PortDefinition)) {
            setRef(e, Feat.PortConjugation_originalPortDefinition, o)
          }
        }
      }
    } else if (step == Cls.Dependency) {
      // ((EObjectResolvingEList) getSupplier()).addUnique, for each owned related element
      for (r <- ownedRelatedElements(e)) {
        setRef(e, Feat.Dependency_supplier, r)
      }
    } else if (step == Cls.Differencing) {
      setLastIfUnset(e, Feat.Differencing_differencingType)
    } else if (step == Cls.Disjoining) {
      setLastIfUnset(e, Feat.Disjoining_disjoiningType)
      setOwnerOrFirstIfUnset(e, Feat.Disjoining_typeDisjoined, Cls.Type)
    } else if (step == Cls.EndFeatureMembership) {
      val f = ownedMemberFeature(e)
      if (f >= 0) {
        setBool(f, Feat.Feature_isEnd, T)
      }
    } else if (step == Cls.FeatureChainExpression) {
      prepareSourceTargetFeature(e)
    } else if (step == Cls.FeatureInverting) {
      setOwnerOrFirstIfUnset(e, Feat.FeatureInverting_featureInverted, Cls.Feature)
      setLastIfUnset(e, Feat.FeatureInverting_invertingFeature)
    } else if (step == Cls.Feature) {
      // setIsVariableIfConstant, which UsageParserPostProcessor overrides to do nothing
      if (!PostProcessors.t.isSubclass(leaf, Cls.Usage) && bool(e, Feat.Feature_isConstant)) {
        setBool(e, Feat.Feature_isVariable, T)
      }
    } else if (step == Cls.FeatureReferenceExpression || step == Cls.InstantiationExpression) {
      addResultParameterTo(e)
    } else if (step == Cls.Specialization) {
      setLastIfUnset(e, Feat.Specialization_general)
      setOwnerOrFirstIfUnset(e, Feat.Specialization_specific, Cls.Type)
    } else if (step == Cls.FeatureTyping) {
      if (isUnset(e, Feat.FeatureTyping_type)) {
        val rs = ownedRelatedElements(e)
        if (rs.nonEmpty) {
          setRef(e, Feat.FeatureTyping_type, rs(0))
        }
      }
      setOwnerIfUnset(e, Feat.FeatureTyping_typedFeature, Cls.Feature)
    } else if (step == Cls.Subclassification) {
      setOwnerIfUnset(e, Feat.Subclassification_subclassifier, Cls.Classifier)
    } else if (step == Cls.Subsetting) {
      setLastIfUnset(e, Feat.Subsetting_subsettedFeature)
      setOwnerOrFirstIfUnset(e, Feat.Subsetting_subsettingFeature, Cls.Feature)
    } else if (step == Cls.Redefinition) {
      setOwnerOrFirstIfUnset(e, Feat.Redefinition_redefiningFeature, Cls.Feature)
      setLastIfUnset(e, Feat.Redefinition_redefinedFeature)
    } else if (step == Cls.ReferenceSubsetting) {
      setLastIfUnset(e, Feat.ReferenceSubsetting_referencedFeature)
    } else if (step == Cls.TypeFeaturing) {
      setOwnerIfUnset(e, Feat.TypeFeaturing_featureOfType, Cls.Feature)
    } else if (step == Cls.Unioning) {
      setLastIfUnset(e, Feat.Unioning_unioningType)
    } else if (step == Cls.Intersecting) {
      setLastIfUnset(e, Feat.Intersecting_intersectingType)
    } else if (step == Cls.Import) {
      // importOwningNamespace (Import_importOwningNamespace_SettingDelegate), if owned by a NamespaceImport
      val ns = owningRelatedElement(e)
      if (isA(ns, Cls.Namespace) && isA(owningRelationship(ns), Cls.NamespaceImport)) {
        setEnum(e, Feat.Import_visibility, VisibilityKind.PUBLIC)
      }
    } else if (step == Cls.NamespaceImport) {
      if (isUnset(e, Feat.NamespaceImport_importedNamespace)) {
        val rs = ownedRelatedElements(e)
        if (rs.nonEmpty && isA(rs(0), Cls.Namespace)) {
          setRef(e, Feat.NamespaceImport_importedNamespace, rs(0))
        } else {
          val ns = owningRelatedElement(e)
          if (isA(ns, Cls.Namespace)) {
            setRef(e, Feat.NamespaceImport_importedNamespace, ns)
          }
        }
      }
    } else if (step == Cls.LiteralString) {
      unescapeFeature(e, Feat.LiteralString_value)
    } else if (step == Cls.Membership) {
      if (!isA(e, Cls.OwningMembership)) {
        unescapeFeature(e, Feat.Membership_memberName)
        unescapeFeature(e, Feat.Membership_memberShortName)
      }
    } else if (step == Cls.ParameterMembership) {
      val p = ownedMemberFeature(e)
      if (p >= 0) {
        // parameterDirection(): out for a ReturnParameterMembership, else in
        val d: Z = if (isA(e, Cls.ReturnParameterMembership)) FeatureDirectionKind.OUT else FeatureDirectionKind.IN
        setEnum(p, Feat.Feature_direction, d)
      }
    } else if (step == Cls.Definition) {
      if (bool(e, Feat.Definition_isVariation)) {
        setBool(e, Feat.Type_isAbstract, T)
      }
    } else if (step == Cls.Usage) {
      usage(e, leaf)
    } else if (step == Cls.OccurrenceUsage) {
      if (enumLiteral(e, Feat.OccurrenceUsage_portionKind) >= 0) {
        setBool(e, Feat.Feature_isPortion, T)
      }
    } else if (step == Cls.PortUsage) {
      val ft = expectedFeaturingTypeOf(e)
      if (!(isA(ft, Cls.PortDefinition) || isA(ft, Cls.PortUsage))) {
        setBool(e, Feat.Feature_isComposite, F)
      }
    }
    // the others have no postProcess of their own
  }

  /** UsageParserPostProcessor.postProcess, without super.postProcess() */
  def usage(e: Z, leaf: Z): Unit = {
    // setIsCompositeIfUnset: unless the source wrote isComposite or isReference (which sets isComposite)
    if (!ed.isWritten(e, Feat.Feature_isComposite)) {
      val c = ed.classOf(e)
      setBool(e, Feat.Feature_isComposite, !ops.ISZOps(PostProcessors.nonCompositeUsageTypes).exists((x: Z) => PostProcessors.t.isSubclass(c, x)))
    }
    if (bool(e, Feat.Usage_isVariation)) {
      setBool(e, Feat.Type_isAbstract, T)
    }
    val ft = expectedFeaturingTypeOf(e)
    if (enumLiteral(e, Feat.Feature_direction) >= 0 || bool(e, Feat.Feature_isEnd) || ft < 0 ||
      isA(ft, Cls.AttributeDefinition) || isA(ft, Cls.AttributeUsage)) {
      setBool(e, Feat.Feature_isComposite, F)
    }
    // isAddMultiplicity(): isAddDefaultMultiplicity() in AttributeUsage, ItemUsage (and so PartUsage) and
    // PortUsage, but isEnd() again in ConnectionUsage; isEnd() otherwise
    val addDefault = leaf == Cls.AttributeUsage || leaf == Cls.ItemUsage || leaf == Cls.PartUsage || leaf == Cls.PortUsage
    val add: B = if (addDefault) isAddDefaultMultiplicity(e) else bool(e, Feat.Feature_isEnd)
    if (add) {
      addMultiplicityTo(e)
    }
  }

  /** UsageParserPostProcessor.isAddDefaultMultiplicity: an end, or a feature of a type that redefines nothing
    * (in a relationship of its own that is not implied). */
  @pure def isAddDefaultMultiplicity(e: Z): B = {
    if (bool(e, Feat.Feature_isEnd)) {
      return T
    }
    if (owningType(e) < 0) {
      return F
    }
    for (r <- ownedRelationships(e) if !bool(r, Feat.Relationship_isImplied) && isA(r, Cls.Redefinition)) {
      return F
    }
    return T
  }

  /** UsageUtil.getExpectedFeaturingTypeOf */
  @pure def expectedFeaturingTypeOf(usage: Z): Z = {
    val c = ed.containerOf(usage)
    if (isA(c, Cls.FeatureMembership)) {
      return membershipOwningType(c)
    }
    if (c >= 0) {
      val u = ed.containerOf(c)
      if (isA(u, Cls.Usage) && bool(u, Feat.Usage_isVariation)) {
        return expectedFeaturingTypeOf(u)
      }
    }
    return -1
  }

  /** TypeUtil.addResultParameterTo: unless the type has a ReturnParameterMembership, a new Feature, with
    * direction out, as the owned member parameter of a new ReturnParameterMembership of the type. */
  def addResultParameterTo(typ: Z): Unit = {
    for (r <- ownedRelationships(typ) if isA(r, Cls.ReturnParameterMembership)) {
      return
    }
    val p = ed.newElement(Cls.Feature)
    val m = ed.newElement(Cls.ReturnParameterMembership)
    ed.attach(p, m, Feat.Relationship_ownedRelatedElement)
    ed.attach(m, typ, Feat.Element_ownedRelationship)
    ed.setValue(p, Feat.Feature_direction, Value.Enum(FeatureDirectionKind.OUT))
  }

  /** TypeUtil.addMultiplicityTo: unless an owned member of the type (NamespaceUtil.getOwnedMembersOf) is a
    * Multiplicity, a new Multiplicity in a new OwningMembership of the type. */
  def addMultiplicityTo(typ: Z): Unit = {
    for (r <- ownedRelationships(typ) if isA(r, Cls.OwningMembership)) {
      val rs = ownedRelatedElements(r)
      if (rs.nonEmpty && isA(rs(0), Cls.Multiplicity)) {
        return
      }
    }
    val mult = ed.newElement(Cls.Multiplicity)
    val m = ed.newElement(Cls.OwningMembership)
    ed.attach(mult, m, Feat.Relationship_ownedRelatedElement)
    ed.attach(m, typ, Feat.Element_ownedRelationship)
  }

  /** ExpressionUtil.prepareSourceTargetFeature: the expression's first feature membership whose feature has
    * direction in is the source; unless the source owns a feature already, a new Feature named "" (which
    * suppresses its effective name) in a new FeatureMembership of the source (TypeUtil.addOwnedFeatureTo). */
  def prepareSourceTargetFeature(expression: Z): Unit = {
    for (r <- ownedRelationships(expression) if isA(r, Cls.FeatureMembership)) {
      val source = ownedMemberFeature(r)
      if (source >= 0 && enumLiteral(source, Feat.Feature_direction) == FeatureDirectionKind.IN) {
        for (n <- ownedRelationships(source) if isA(n, Cls.FeatureMembership) && ownedMemberFeature(n) >= 0) {
          return
        }
        val target = ed.newElement(Cls.Feature)
        ed.setValue(target, Feat.Element_declaredName, Value.Str(""))
        val m = ed.newElement(Cls.FeatureMembership)
        ed.attach(target, m, Feat.Relationship_ownedRelatedElement)
        ed.attach(m, source, Feat.Element_ownedRelationship)
        return
      }
    }
  }
}
