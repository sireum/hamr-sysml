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
 * KerML/SysML front end: from org.omg.sysml.logic/.../expressions: ModelLevelExpressionEvaluator,
 * ExpressionEvaluator, ModelLevelLibraryFunctionFactory and the library functions (functions/base, bool, control,
 * data, trig); from .../util: EvaluationUtil, ExpressionUtil (checkConditionsOn, checkConditionOn,
 * getResultExpressionOf, getTargetFeatureFor, the library types), ElementUtil (getAllMetadataFeaturesOf,
 * getAnnotatedElementOf, getMetaclassOf, getMetaclassFeatureFor), FeatureUtil.getFirstTypeOf; from .../adapter:
 * ElementAdapter.getMetaclassFeature, TypeAdapter.getBaseTypes (ClassifierAdapter's and MetadataFeatureAdapter's),
 * PackageAdapter.getImportedMembership's filter; from .../delegate: the evaluate, modelLevelEvaluable and
 * checkCondition invocation delegates, Package_includeAsMember, MetadataAccessExpression_referencedElement,
 * Expression_function, Expression_isModelLevelEvaluable, Function_isModelLevelEvaluable, Element_ownedAnnotation,
 * AnnotatingElement_annotatedElement, Annotation_annotatingElement, Package_filterCondition; each (c) Model Driven
 * Solutions, Inc. (and 2026 Obeo). Changed: elements are numbers, and the evaluator's values are elements of the
 * model (literals and metaclass features created in it, held outside its files); Java's null result is None; a
 * metaclass property read by name is a stored feature or one of the derived ones ported here (others are recorded
 * in Resolver.evalErrors); integers are Java ints (32 bits, wrapping) as the pilot's.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.{FeatureKind, Ref, Value}
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, FeatureDirectionKind}

object Evaluation {

  // ---------------------------------------------------------------- library types and names

  val collectionDataType: String = "Collections::Collection"
  val orderedCollectionDataType: String = "Collections::OrderedCollection"
  val arrayDataType: String = "Collections::Array"
  val collectionElementsFeature: String = "Collections::Collection::elements"
  val arrayDimensionsFeature: String = "Collections::Array::dimensions"
  val selfReferenceFeature: String = "Base::Anything::self"

  /** ModelLevelLibraryFunctionFactory: the functions the evaluator implements, by qualified name. */
  val libraryFunctions: HashSet[String] = HashSet.empty[String] ++ ISZ[String](
    "BaseFunctions::'=='", "BaseFunctions::'!='", "BaseFunctions::'==='", "BaseFunctions::'!=='",
    "BaseFunctions::istype", "BaseFunctions::hastype", "BaseFunctions::'@'", "BaseFunctions::'@@'",
    "BaseFunctions::as", "BaseFunctions::meta", "BaseFunctions::','", "BaseFunctions::'#'",
    "DataFunctions::'..'", "DataFunctions::'+'", "DataFunctions::'-'", "DataFunctions::'*'", "DataFunctions::'/'",
    "DataFunctions::'**'", "DataFunctions::'^'", "DataFunctions::'%'", "DataFunctions::'<'",
    "DataFunctions::'<='", "DataFunctions::'>'", "DataFunctions::'>='",
    "DataFunctions::not", "DataFunctions::'|'", "DataFunctions::xor", "DataFunctions::'&'",
    "ControlFunctions::'.'", "ControlFunctions::if", "ControlFunctions::and", "ControlFunctions::or",
    "ControlFunctions::implies", "ControlFunctions::'??'", "ControlFunctions::collect", "ControlFunctions::select")

  /** The library features the evaluator gives a value (TrigFunctions::pi). */
  val piFeature: String = "TrigFunctions::pi"

  /** ModelLevelLibraryFunctionFactory.getLibraryFunction: the function's qualified name, if the evaluator implements
    * it. */
  def libraryFunctionOf(r: Resolver, function: Z): Option[String] = {
    if (function < 0) {
      return None()
    }
    Featuring.qualifiedNameOf(r, function) match {
      case Some(n) => return if (libraryFunctions.contains(n)) Some(n) else None()
      case _ => return None()
    }
  }

  /** Expression.function (FeatureUtil.getFirstTypeOf(Function)): the first of its types that is a function. */
  def functionOf(r: Resolver, e: Z): Z = {
    for (t <- Inheritance.typesOf(r, e) if Derived.isA(r, t, Cls.Function)) {
      return t
    }
    return -1
  }

  // ---------------------------------------------------------------- created values (EvaluationUtil)

  /** A new element of a literal class, held outside the model, with a value (none for an infinity). */
  def newLiteral(r: Resolver, c: Z, feature: Z, v: Option[Value]): Z = {
    val g = r.md.newElement(c, -1)
    v match {
      case Some(x) => r.md.setValue(g, feature, x)
      case _ =>
    }
    return g
  }

  def literalBoolean(r: Resolver, b: B): Z = {
    return newLiteral(r = r, c = Cls.LiteralBoolean, feature = Feat.LiteralBoolean_value, v = Some(Value.Bool(b)))
  }

  def literalString(r: Resolver, s: String): Z = {
    return newLiteral(r = r, c = Cls.LiteralString, feature = Feat.LiteralString_value, v = Some(Value.Str(s)))
  }

  def literalInteger(r: Resolver, n: Z): Z = {
    return newLiteral(r = r, c = Cls.LiteralInteger, feature = Feat.LiteralInteger_value, v = Some(Value.Int(n)))
  }

  def literalRational(r: Resolver, x: F64): Z = {
    return newLiteral(r = r, c = Cls.LiteralRational, feature = Feat.LiteralRational_value, v = Some(Value.Real(x)))
  }

  /** EvaluationUtil.booleanResult: a literal of the value (one true and one false literal per resolver: a literal's
    * identity is not observed, and checking a filter for every member would otherwise create one each time). */
  def booleanResult(r: Resolver, b: B): Option[ISZ[Z]] = {
    r.booleanLiterals.get(b) match {
      case Some(g) => return Some(ISZ(g))
      case _ =>
    }
    val g = literalBoolean(r, b)
    r.booleanLiterals = r.booleanLiterals + b ~> g
    return Some(ISZ(g))
  }

  /** Records what the evaluator could not do, once. */
  def evalError(r: Resolver, msg: String): Unit = {
    if (!ops.ISZOps(r.evalErrors).contains(msg)) {
      r.evalErrors = r.evalErrors :+ msg
    }
  }

  def integerResult(r: Resolver, n: Z): Option[ISZ[Z]] = {
    return Some(ISZ(literalInteger(r, wrap32(n))))
  }

  def realResult(r: Resolver, x: F64): Option[ISZ[Z]] = {
    return Some(ISZ(literalRational(r, x)))
  }

  /** Java int arithmetic: n wrapped to 32 bits. */
  @pure def wrap32(n: Z): Z = {
    val m: Z = z"4294967296"
    val h: Z = z"2147483648"
    var x = (n + h) % m
    if (x < 0) {
      x = x + m
    }
    return x - h
  }

  /** EvaluationUtil.singletonList: none for a missing element. */
  @strictpure def singleton(g: Z): Option[ISZ[Z]] = if (g == -1) None() else Some(ISZ(g))

  /** The kind of a value (EvaluationUtil.valueOf): 1 Boolean, 2 String, 3 Integer, 4 Double, 5 null (an
    * infinity), 0 another element (itself). */
  @pure def valueKind(r: Resolver, g: Z): Z = {
    if (g < 0) {
      return 0
    }
    val c = r.md.classOf(g)
    if (r.t.isSubclass(c, Cls.LiteralBoolean)) {
      return 1
    } else if (r.t.isSubclass(c, Cls.LiteralString)) {
      return 2
    } else if (r.t.isSubclass(c, Cls.LiteralInteger)) {
      return 3
    } else if (r.t.isSubclass(c, Cls.LiteralRational)) {
      return 4
    } else if (r.t.isSubclass(c, Cls.LiteralInfinity)) {
      return 5
    }
    return 0
  }

  @pure def boolOf(r: Resolver, g: Z): B = {
    return Derived.bool(r, g, Feat.LiteralBoolean_value)
  }

  @pure def stringOf(r: Resolver, g: Z): String = {
    r.md.value(g, Feat.LiteralString_value) match {
      case Some(v: Value.Str) => return v.value
      case _ => return ""
    }
  }

  @pure def intOf(r: Resolver, g: Z): Z = {
    r.md.value(g, Feat.LiteralInteger_value) match {
      case Some(v: Value.Int) => return v.value
      case _ => return 0
    }
  }

  @pure def realOf(r: Resolver, g: Z): F64 = {
    r.md.value(g, Feat.LiteralRational_value) match {
      case Some(v: Value.Real) => return v.value
      case _ => return 0.0d
    }
  }

  /** EvaluationUtil.equal: by value for literals (Java equals: a Boolean, String, Integer or Double equals only one
    * of its own kind), an infinity equals an infinity, another element only itself. */
  def equal(r: Resolver, x: Z, y: Z): B = {
    val k = valueKind(r, x)
    if (k != valueKind(r, y)) {
      return F
    }
    if (k == 1) {
      return boolOf(r, x) == boolOf(r, y)
    } else if (k == 2) {
      return stringOf(r, x) == stringOf(r, y)
    } else if (k == 3) {
      return intOf(r, x) == intOf(r, y)
    } else if (k == 4) {
      return EvalMath.f64Equals(realOf(r, x), realOf(r, y))
    } else if (k == 5) {
      return T
    }
    return x == y
  }

  def equalLists(r: Resolver, xs: ISZ[Z], ys: ISZ[Z]): B = {
    if (xs.size != ys.size) {
      return F
    }
    for (i <- xs.indices if !equal(r, xs(i), ys(i))) {
      return F
    }
    return T
  }

  /** EvaluationUtil.getTargetFeatureFor: a feature itself; else a new feature, typed by the target if it is a type. */
  def targetFeatureFor(r: Resolver, target: Z): Z = {
    if (target >= 0 && Derived.isA(r, target, Cls.Feature)) {
      return target
    }
    val f = r.md.newElement(Cls.Feature, -1)
    if (target >= 0 && Derived.isA(r, target, Cls.Type)) {
      val typing = r.md.newElement(Cls.FeatureTyping, -1)
      r.md.setRefs(typing, Feat.FeatureTyping_type, ISZ(Ref.Known(target)))
      r.md.insertChild(parent = f, feature = Feat.Element_ownedRelationship, position = 0, child = typing)
    }
    return f
  }

  /** EvaluationUtil.getTypeFeatureFor: the first feature of the type that redefines the feature (all redefined
    * features, each its own). */
  def typeFeatureFor(r: Resolver, feature: Z, typ: Z): Z = {
    if (typ < 0) {
      return -1
    }
    for (f <- Inheritance.featureOf(r, typ) if Redefinitions.allRedefinedFeaturesOf(r, f).contains(feature)) {
      return f
    }
    return -1
  }

  /** ExpressionUtil.getResultExpressionOf: the feature of the first (owned or inherited) result expression
    * membership. */
  def resultExpressionOf(r: Resolver, t: Z): Z = {
    return Connectors.featureByMembership(r, t, Cls.ResultExpressionMembership)
  }

  /** EvaluationUtil.getResultExpressionFor: the result expression, else the result parameter's value expression. */
  def resultExpressionFor(r: Resolver, t: Z): Z = {
    if (t < 0) {
      return -1
    }
    val e = resultExpressionOf(r, t)
    if (e >= 0) {
      return e
    }
    val result = Inheritance.resultParameterOf(r, t)
    return if (result < 0) -1 else Expressions.valueExpressionFor(r, result)
  }

  /** ExpressionUtil.getTargetFeatureFor: the member element of the second owned membership. */
  def targetFeatureOfExpression(r: Resolver, e: Z): Z = {
    val ms = Derived.ownedMemberships(r, e)
    return if (ms.size < 2) -1 else Derived.memberElement(r, ms(1))
  }

  /** EvaluationUtil.getTypeArgument: the first type of the second owned feature. */
  def typeArgument(r: Resolver, invocation: Z): Z = {
    val fs = Inheritance.ownedFeatures(r, invocation)
    if (fs.size >= 2) {
      val ts = Inheritance.typesOf(r, fs(1))
      if (ts.nonEmpty) {
        return ts(0)
      }
    }
    return -1
  }

  /** EvaluationUtil.getPrimitiveType: the ScalarValues type of a literal's class (Positive for an infinity). */
  def primitiveType(r: Resolver, c: Z): Z = {
    val name: String =
      if (r.t.isSubclass(c, Cls.LiteralBoolean)) "ScalarValues::Boolean"
      else if (r.t.isSubclass(c, Cls.LiteralString)) "ScalarValues::String"
      else if (r.t.isSubclass(c, Cls.LiteralInteger)) "ScalarValues::Integer"
      else if (r.t.isSubclass(c, Cls.LiteralRational)) "ScalarValues::Rational"
      else if (r.t.isSubclass(c, Cls.LiteralInfinity)) "ScalarValues::Positive"
      else ""
    return if (name == "") -1 else r.exportedElement(Names.toQualifiedName(name).segments)
  }

  /** EvaluationUtil.getType: a literal's primitive type, a feature's types, else none. */
  def typesOfValue(r: Resolver, g: Z): ISZ[Z] = {
    if (g < 0) {
      return ISZ()
    } else if (Derived.isA(r, g, Cls.LiteralExpression)) {
      return ISZ(primitiveType(r, r.md.classOf(g)))
    } else if (Derived.isA(r, g, Cls.Feature)) {
      return Inheritance.typesOf(r, g)
    }
    return ISZ()
  }

  /** EvaluationUtil.isType */
  def isType(r: Resolver, g: Z, typ: Z): B = {
    return ops.ISZOps(typesOfValue(r, g)).exists((t: Z) =>
      Transform.specializes(r = r, sub = t, sup = typ, visited = Scopes.newSet))
  }

  /** EvaluationUtil.hasType */
  def hasType(r: Resolver, g: Z, typ: Z): B = {
    return ops.ISZOps(typesOfValue(r, g)).contains(typ)
  }

  /** EvaluationUtil.createInvocationOf: a new invocation (held outside the model) with a result parameter, a
    * membership of the type, a specialization of it, and the arguments that are features bound to the type's
    * parameters (instantiateArguments: a new feature with a feature value of the argument, if an expression, else of
    * a new feature reference to it; an expression already in the model is bound in Resolver.boundValues, not moved
    * out of the model as the pilot does). */
  def createInvocationOf(r: Resolver, typ: Z, arguments: ISZ[Z]): Z = {
    val invocation = r.md.newElement(Cls.InvocationExpression, -1)
    // TypeUtil.addResultParameterTo
    val result = r.md.newElement(Cls.Feature, -1)
    r.md.setValue(result, Feat.Feature_direction, Value.Enum(FeatureDirectionKind.OUT))
    val rpm = r.md.newElement(Cls.ReturnParameterMembership, -1)
    r.md.insertChild(parent = rpm, feature = Feat.Relationship_ownedRelatedElement, position = 0, child = result)
    appendRelationship(r, invocation, rpm)
    // NamespaceUtil.addMemberTo
    val m = r.md.newElement(Cls.Membership, -1)
    r.md.setRefs(m, Feat.Membership_memberElement, ISZ(Ref.Known(typ)))
    appendRelationship(r, invocation, m)
    val s = r.md.newElement(Cls.Specialization, -1)
    r.md.setRefs(s, Feat.Specialization_general, ISZ(Ref.Known(typ)))
    r.md.setRefs(s, Feat.Specialization_specific, ISZ(Ref.Known(invocation)))
    appendRelationship(r, invocation, s)
    // instantiateArguments
    val parameters = Inheritance.directedFeatureOf(r, typ)
    for (i <- arguments.indices if i < parameters.size) {
      val argument = arguments(i)
      if (argument >= 0 && Derived.isA(r, argument, Cls.Feature)) {
        val actual = r.md.newElement(Cls.Feature, -1)
        r.md.setValue(actual, Feat.Feature_direction, Value.Enum(FeatureDirectionKind.IN))
        val fm = r.md.newElement(Cls.FeatureMembership, -1)
        r.md.insertChild(parent = fm, feature = Feat.Relationship_ownedRelatedElement, position = 0, child = actual)
        appendRelationship(r, invocation, fm)
        val valueExpr: Z = if (Derived.isA(r, argument, Cls.Expression)) argument else featureReferenceTo(r, argument)
        val fv = r.md.newElement(Cls.FeatureValue, -1)
        if (r.md.containerOf(valueExpr) < 0) {
          r.md.insertChild(parent = fv, feature = Feat.Relationship_ownedRelatedElement, position = 0,
            child = valueExpr)
        } else {
          // the pilot moves an expression already in the model into the feature value (FeatureValue.setValue: an
          // EMF containment), taking it out of the model; the port leaves it there and binds it
          r.boundValues = r.boundValues + fv ~> valueExpr
        }
        appendRelationship(r, actual, fv)
        val red = r.md.newElement(Cls.Redefinition, -1)
        r.md.setRefs(red, Feat.Redefinition_redefinedFeature, ISZ(Ref.Known(parameters(i))))
        r.md.setRefs(red, Feat.Redefinition_redefiningFeature, ISZ(Ref.Known(actual)))
        appendRelationship(r, actual, red)
      }
    }
    return invocation
  }

  /** A new feature reference expression (with a result parameter) to the feature. */
  def featureReferenceTo(r: Resolver, f: Z): Z = {
    val e = r.md.newElement(Cls.FeatureReferenceExpression, -1)
    val result = r.md.newElement(Cls.Feature, -1)
    r.md.setValue(result, Feat.Feature_direction, Value.Enum(FeatureDirectionKind.OUT))
    val rpm = r.md.newElement(Cls.ReturnParameterMembership, -1)
    r.md.insertChild(parent = rpm, feature = Feat.Relationship_ownedRelatedElement, position = 0, child = result)
    appendRelationship(r, e, rpm)
    val m = r.md.newElement(Cls.Membership, -1)
    r.md.setRefs(m, Feat.Membership_memberElement, ISZ(Ref.Known(f)))
    appendRelationship(r, e, m)
    return e
  }

  def appendRelationship(r: Resolver, g: Z, rel: Z): Unit = {
    r.md.insertChild(parent = g, feature = Feat.Element_ownedRelationship,
      position = r.md.childrenOf(g, Feat.Element_ownedRelationship).size, child = rel)
  }

  // ---------------------------------------------------------------- metadata (ElementUtil)

  /** Element.ownedAnnotation: the owned annotations that annotate the element. */
  def ownedAnnotations(r: Resolver, g: Z): ISZ[Z] = {
    return for (x <- Derived.ownedRelationships(r, g)
                if Derived.isA(r, x, Cls.Annotation) && r.refValue(x, Feat.Annotation_annotatedElement) == g) yield x
  }

  /** Annotation.annotatingElement: the owned annotating element, else the owning one. */
  def annotatingElementOf(r: Resolver, a: Z): Z = {
    for (e <- Derived.ownedRelatedElements(r, a) if Derived.isA(r, e, Cls.AnnotatingElement)) {
      return e
    }
    val o = Derived.owningRelatedElement(r, a)
    return if (o >= 0 && Derived.isA(r, o, Cls.AnnotatingElement)) o else -1
  }

  /** AnnotatingElement.annotatedElement (ElementUtil.getAnnotatedElementOf): the annotated elements of its
    * annotations (the owning one, then the owned ones that annotate another element); with none, its owning
    * namespace. */
  def annotatedElementsOf(r: Resolver, ae: Z): ISZ[Z] = {
    var annotations = ISZ[Z]()
    val owning = Derived.owningRelationship(r, ae)
    if (owning >= 0 && Derived.isA(r, owning, Cls.Annotation)) {
      annotations = annotations :+ owning
    }
    for (x <- Derived.ownedRelationships(r, ae)
         if Derived.isA(r, x, Cls.Annotation) && r.refValue(x, Feat.Annotation_annotatedElement) != ae) {
      annotations = annotations :+ x
    }
    if (annotations.isEmpty) {
      val ns = Derived.owningNamespace(r, ae)
      return if (ns >= 0) ISZ(ns) else ISZ()
    }
    var out = ISZ[Z]()
    for (a <- annotations) {
      val e = r.refValue(a, Feat.Annotation_annotatedElement)
      if (e >= 0) {
        out = out :+ e
      }
    }
    return out
  }

  /** ElementUtil.getAllMetadataFeaturesOf: the metadata features annotating it through its owned annotations, then,
    * of a namespace, its owned members that are metadata features annotating it. */
  def allMetadataFeaturesOf(r: Resolver, g: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (a <- ownedAnnotations(r, g)) {
      val e = annotatingElementOf(r, a)
      if (e >= 0 && Derived.isA(r, e, Cls.MetadataFeature)) {
        out = out :+ e
      }
    }
    if (Derived.isA(r, g, Cls.Namespace)) {
      for (m <- Inheritance.ownedMembers(r, g)
           if Derived.isA(r, m, Cls.MetadataFeature) && ops.ISZOps(annotatedElementsOf(r, m)).contains(g)) {
        out = out :+ m
      }
    }
    return out
  }

  /** ElementUtil.getMetaclassOf: the library metaclass named as the element's class, in KerML's or SysML's
    * packages. */
  def metaclassOf(r: Resolver, g: Z): Z = {
    val n = r.t.classes(r.md.classOf(g)).name
    return Implied.libraryType(r, ISZ(st"KerML::Root::$n".render, st"KerML::Core::$n".render,
      st"KerML::Kernel::$n".render, st"SysML::Systems::$n".render))
  }

  /** ElementAdapter.getMetaclassFeature (ElementUtil.getMetaclassFeatureFor): once per element, a new metadata
    * feature (held outside the model) typed by the element's metaclass and annotating the element; none without a
    * metaclass. */
  def metaclassFeatureFor(r: Resolver, g: Z): Z = {
    if (g < 0) {
      return -1
    }
    r.metaclassFeatures.get(g) match {
      case Some(mf) => return mf
      case _ =>
    }
    val metaclass = metaclassOf(r, g)
    if (metaclass < 0) {
      return -1
    }
    val mf = r.md.newElement(Cls.MetadataFeature, -1)
    val typing = r.md.newElement(Cls.FeatureTyping, -1)
    r.md.setRefs(typing, Feat.FeatureTyping_type, ISZ(Ref.Known(metaclass)))
    r.md.setRefs(typing, Feat.FeatureTyping_typedFeature, ISZ(Ref.Known(mf)))
    val annotation = r.md.newElement(Cls.Annotation, -1)
    r.md.setRefs(annotation, Feat.Annotation_annotatedElement, ISZ(Ref.Known(g)))
    appendRelationship(r, mf, typing)
    appendRelationship(r, mf, annotation)
    r.metaclassFeatures = r.metaclassFeatures + g ~> mf
    return mf
  }

  /** EvaluationUtil.getMetaclassReferenceOf: for a metadata feature that is the metaclass feature of one of its
    * annotated elements, that element; else -1. */
  def metaclassReferenceOf(r: Resolver, g: Z): Z = {
    if (g < 0 || !Derived.isA(r, g, Cls.MetadataFeature)) {
      return -1
    }
    for (e <- annotatedElementsOf(r, g) if metaclassFeatureFor(r, e) == g) {
      return e
    }
    return -1
  }

  /** EvaluationUtil.getAnnotatedElementFeature: the library feature for the metadata's class's "annotatedElement"
    * kind. */
  def annotatedElementFeatureOf(r: Resolver, mf: Z): Z = {
    Adapters.defaultSupertypeFor(r.md.classOf(mf), "annotatedElement") match {
      case Some(n) => return Implied.libraryType(r, ISZ(n))
      case _ => return -1
    }
  }

  /** MetadataAccessExpression.referencedElement: the member element of the first owned membership that is not a
    * feature membership. */
  def referencedElementOf(r: Resolver, e: Z): Z = {
    for (m <- Derived.ownedMemberships(r, e) if !Derived.isA(r, m, Cls.FeatureMembership)) {
      return Derived.memberElement(r, m)
    }
    return -1
  }

  // ---------------------------------------------------------------- reading a metaclass property by name

  /** EvaluationUtil.results of element.eGet(the element's class's property named name): each value as an element
    * (elementFor: literals for attribute values, enumeration literals as library features, elements as their
    * metaclass features); None if the class has no such property. Stored properties, and the derived name,
    * shortName and qualifiedName; another is recorded in evalErrors (and gives None). */
  def propertyValues(r: Resolver, g: Z, name: String): Option[ISZ[Z]] = {
    val c = r.md.classOf(g)
    if (name == "name" || name == "shortName" || name == "qualifiedName") {
      val v: Option[String] =
        if (name == "name") Naming.effectiveName(r, g)
        else if (name == "shortName") Naming.effectiveShortName(r, g)
        else Featuring.qualifiedNameOf(r, g)
      return Some(for (s <- v.toIS) yield literalString(r, s))
    }
    r.t.featureId(c, name) match {
      case Some(f0) =>
        val f = r.t.storedFeature(c, f0)
        if (f < 0) {
          evalError(r, st"property $name of ${r.t.classes(c).name} is derived and not ported".render)
          return None()
        }
        val info = r.t.features(f)
        if (info.kind == FeatureKind.Ref) {
          var out = ISZ[Z]()
          for (x <- r.refValues(g, f) if x >= 0) {
            val mf = metaclassFeatureFor(r, x)
            if (mf >= 0) {
              out = out :+ mf
            }
          }
          return Some(out)
        } else if (info.kind == FeatureKind.Containment) {
          var out = ISZ[Z]()
          for (x <- r.md.childrenOf(g, f)) {
            val mf = metaclassFeatureFor(r, x)
            if (mf >= 0) {
              out = out :+ mf
            }
          }
          return Some(out)
        }
        var out = ISZ[Z]()
        val values: ISZ[Value] = if (info.many) r.md.valuesOf(g, f) else r.md.value(g, f).toIS
        // an unset single attribute gives its default (EMF's eGet)
        val vs: ISZ[Value] = if (values.isEmpty && info.kind == FeatureKind.Bool) ISZ(Value.Bool(Derived.bool(r, g, f)))
          else if (values.isEmpty && !info.many) defaultValue(r, info.kind, info.typ, info.default)
          else values
        for (v <- vs) {
          val x = valueElement(r, info.typ, v)
          if (x >= 0) {
            out = out :+ x
          }
        }
        return Some(out)
      case _ =>
        val cn = r.t.classes(c).name
        evalError(r, st"$cn has no stored property $name (a derived one is not ported)".render)
        return None()
    }
  }

  /** An attribute's default (ClassTable's, from the metamodel) as a value; none without one. */
  def defaultValue(r: Resolver, kind: FeatureKind.Type, typ: Z, default: Option[String]): ISZ[Value] = {
    val d: String = default match {
      case Some(x) => x
      case _ => return ISZ()
    }
    kind match {
      case FeatureKind.Str => return ISZ(Value.Str(d))
      case FeatureKind.Int =>
        Z(d) match {
          case Some(n) => return ISZ(Value.Int(n))
          case _ => return ISZ()
        }
      case FeatureKind.Enum =>
        val i = ops.ISZOps(r.t.enums(typ).literals).indexOf(d)
        return if (i < r.t.enums(typ).literals.size) ISZ(Value.Enum(i)) else ISZ()
      case _ => return ISZ()
    }
  }

  /** EvaluationUtil.elementFor of an attribute value: a literal, or an enumeration literal's library feature
    * (enumUsage: <Enum>::<literal> in KerML's or SysML's packages). */
  def valueElement(r: Resolver, enumType: Z, v: Value): Z = {
    v match {
      case v: Value.Bool => return literalBoolean(r, v.value)
      case v: Value.Str => return literalString(r, v.value)
      case v: Value.Int => return literalInteger(r, v.value)
      case v: Value.Real => return literalRational(r, v.value)
      case v: Value.Enum =>
        val info = r.t.enums(enumType)
        val n = st"${info.name}::${info.literals(v.literal)}".render
        val f = Implied.libraryType(r, ISZ(st"KerML::Root::$n".render, st"KerML::Core::$n".render,
          st"KerML::Kernel::$n".render, st"SysML::Systems::$n".render))
        return if (f >= 0 && Derived.isA(r, f, Cls.Feature)) f else -1
    }
  }

  // ---------------------------------------------------------------- the evaluator (ModelLevelExpressionEvaluator)

  /** ModelLevelExpressionEvaluator.evaluate, by the expression's class. */
  def evaluate(r: Resolver, e: Z, target: Z): Option[ISZ[Z]] = {
    if (Derived.isA(r, e, Cls.NullExpression)) {
      return Some(ISZ())
    } else if (Derived.isA(r, e, Cls.LiteralExpression)) {
      return Some(ISZ(e))
    } else if (Derived.isA(r, e, Cls.FeatureReferenceExpression)) {
      return evaluateFeatureReference(r, e, target)
    } else if (Derived.isA(r, e, Cls.MetadataAccessExpression)) {
      return evaluateMetadataAccess(r, e)
    } else if (Derived.isA(r, e, Cls.InvocationExpression)) {
      return evaluateInvocation(r, e, target)
    } else if (Derived.isA(r, e, Cls.ConstructorExpression)) {
      return singleton(Inheritance.resultParameterOf(r, e))
    }
    return evaluateExpression(r = r, expression = e, target = target, arguments = ISZ())
  }

  /** evaluateFeatureReference: the referent evaluated in the target (if a type). An unresolved referent (the
    * pilot's proxy) gives None. */
  def evaluateFeatureReference(r: Resolver, e: Z, target: Z): Option[ISZ[Z]] = {
    val referent = Connectors.referentOf(r, e)
    if (referent < 0) {
      return None()
    }
    val typ: Z = if (target >= 0 && Derived.isA(r, target, Cls.Type)) target else -1
    return Some(evaluateFeature(r, referent, typ))
  }

  /** evaluateMetadataAccess: the referenced element's metadata features, then its metaclass feature. */
  def evaluateMetadataAccess(r: Resolver, e: Z): Option[ISZ[Z]] = {
    val referenced = referencedElementOf(r, e)
    if (referenced < 0) {
      return Some(ISZ())
    }
    val mf = metaclassFeatureFor(r, referenced)
    val all = allMetadataFeaturesOf(r, referenced)
    return Some(if (mf >= 0) all :+ mf else all)
  }

  /** evaluateInvocation: by the library function implementing the invocation's function; the invocation itself if
    * none. */
  def evaluateInvocation(r: Resolver, e: Z, target: Z): Option[ISZ[Z]] = {
    libraryFunctionOf(r, functionOf(r, e)) match {
      case Some(n) => return invoke(r = r, name = n, invocation = e, target = target)
      case _ => return Some(ISZ(e))
    }
  }

  /** evaluateExpression: a new invocation of the expression with the arguments, by the library function
    * implementing its function; else its result expression evaluated in the chain of the target feature and the
    * invocation (the result expression itself if that gives None); the expression itself without one. */
  def evaluateExpression(r: Resolver, expression: Z, target: Z, arguments: ISZ[Z]): Option[ISZ[Z]] = {
    val invocation = createInvocationOf(r, expression, arguments)
    libraryFunctionOf(r, functionOf(r, expression)) match {
      case Some(n) => return invoke(r = r, name = n, invocation = invocation, target = target)
      case _ =>
    }
    val resultExpression = resultExpressionFor(r, expression)
    if (resultExpression < 0) {
      return Some(ISZ(expression))
    }
    val targetFeature = targetFeatureFor(r, target)
    val results = evaluate(r, resultExpression, Usages.chainFeatures(r, ISZ(targetFeature, invocation)))
    return if (results.isEmpty) Some(ISZ(resultExpression)) else results
  }

  /** evaluateFeature: a library feature's value; for "self", the target feature of the type; a chained feature by
    * its chain; else, from the most specific context (the type's chaining features from the last, or the type),
    * a metadata feature's annotated elements (Metaobject::annotatedElement), a metaclass feature's property of that
    * name, or the value of the context's feature that redefines it; else its own value; else the feature itself.
    * An unresolved feature (-1) gives none. */
  def evaluateFeature(r: Resolver, feature: Z, typ: Z): ISZ[Z] = {
    if (feature < 0) {
      // an unresolved feature (the pilot evaluates its proxy, which is no type and has no value): nothing a
      // condition or a base type can use
      return ISZ()
    }
    Featuring.qualifiedNameOf(r, feature) match {
      case Some(n) if n == piFeature => return ISZ(literalRational(r, EvalMath.pi))
      case _ =>
    }
    val self = Implied.libraryType(r, ISZ(selfReferenceFeature))
    if (typ >= 0 && Transform.specializes(r = r, sub = feature, sup = self, visited = Scopes.newSet)) {
      return ISZ(targetFeatureFor(r, typ))
    }
    val chaining = Usages.chainingFeaturesOf(r, feature)
    if (chaining.nonEmpty) {
      return evaluateFeatureChain(r, chaining, typ)
    }
    val types: ISZ[Z] =
      if (typ >= 0 && Derived.isA(r, typ, Cls.Feature) && Derived.ownedFeatureChainings(r, typ).nonEmpty)
        Usages.chainingFeaturesOf(r, typ)
      else ISZ(typ)
    var i = types.size - 1
    while (i >= 0) {
      val t = types(i)
      if (t >= 0 && Derived.isA(r, t, Cls.MetadataFeature) &&
        Transform.specializes(r = r, sub = feature, sup = annotatedElementFeatureOf(r, t), visited = Scopes.newSet)) {
        var out = ISZ[Z]()
        for (e <- annotatedElementsOf(r, t)) {
          val mf = metaclassFeatureFor(r, e)
          if (mf >= 0) {
            out = out :+ mf
          }
        }
        return out
      } else if (metaclassReferenceOf(r, t) >= 0) {
        if (!Derived.isA(r, feature, Cls.Expression)) {
          val annotated = annotatedElementsOf(r, t)
          val name: String = Derived.str(r, feature, Feat.Element_declaredName) match {
            case Some(n) => n
            case _ => ""
          }
          if (annotated.nonEmpty && name != "") {
            propertyValues(r, annotated(0), name) match {
              case Some(vs) => return vs
              case _ =>
            }
          }
        }
      } else {
        val typeFeature = typeFeatureFor(r, feature, t)
        if (typeFeature >= 0) {
          val valueExpression = Expressions.valueExpressionFor(r, typeFeature)
          if (valueExpression >= 0) {
            evaluate(r, valueExpression, typ) match {
              case Some(results) => return results
              case _ =>
            }
          }
          return ISZ(typeFeature)
        }
      }
      i = i - 1
    }
    val valueExpression = Expressions.valueExpressionFor(r, feature)
    if (valueExpression >= 0) {
      evaluate(r, valueExpression, typ) match {
        case Some(results) => return results
        case _ =>
      }
    }
    return ISZ(feature)
  }

  /** evaluateFeatureChain: the first chaining feature evaluated, then the rest on each value (a type as the new
    * context: a feature chained after the type's target feature). */
  def evaluateFeatureChain(r: Resolver, chainingFeatures: ISZ[Z], typ: Z): ISZ[Z] = {
    val values = evaluateFeature(r, chainingFeatures(0), typ)
    if (chainingFeatures.size == 1) {
      return values
    }
    val sub = ops.ISZOps(chainingFeatures).slice(1, chainingFeatures.size)
    var result = ISZ[Z]()
    for (value <- values) {
      if (!Derived.isA(r, value, Cls.Type)) {
        result = result :+ Usages.chainFeatures(r, ISZ(value, Usages.chainFeatures(r, sub)))
      } else {
        val target: Z = if (Derived.isA(r, value, Cls.Feature))
          Usages.chainFeatures(r, ISZ(targetFeatureFor(r, typ), value)) else value
        result = result ++ evaluateFeatureChain(r, sub, target)
      }
    }
    return result
  }

  // ---------------------------------------------------------------- arguments (ExpressionEvaluator's utility methods)

  def evaluateArgument(r: Resolver, invocation: Z, i: Z, target: Z): Option[ISZ[Z]] = {
    val arguments = Expressions.argumentOf(r, invocation)
    return if (i >= arguments.size) Some(ISZ()) else evaluate(r, arguments(i), target)
  }

  def argumentValue(r: Resolver, invocation: Z, i: Z, target: Z): Z = {
    evaluateArgument(r = r, invocation = invocation, i = i, target = target) match {
      case Some(vs) if vs.size == 1 => return vs(0)
      case _ => return -1
    }
  }

  def expressionValue(r: Resolver, invocation: Z, i: Z, target: Z): Option[ISZ[Z]] = {
    val v = argumentValue(r = r, invocation = invocation, i = i, target = target)
    return if (v >= 0 && Derived.isA(r, v, Cls.Expression)) evaluate(r, v, target) else None()
  }

  def booleanExpressionValue(r: Resolver, invocation: Z, i: Z, target: Z): Option[B] = {
    expressionValue(r = r, invocation = invocation, i = i, target = target) match {
      case Some(vs) if vs.size == 1 && valueKind(r, vs(0)) == 1 => return Some(boolOf(r, vs(0)))
      case _ => return None()
    }
  }

  def booleanValue(r: Resolver, invocation: Z, i: Z, target: Z): Option[B] = {
    val v = argumentValue(r = r, invocation = invocation, i = i, target = target)
    return if (valueKind(r, v) == 1 && v >= 0) Some(boolOf(r, v)) else None()
  }

  @strictpure def isTrue(b: Option[B]): B = b == Some(T)

  // ---------------------------------------------------------------- the library functions

  /** LibraryFunction.invoke, by the function's qualified name. */
  def invoke(r: Resolver, name: String, invocation: Z, target: Z): Option[ISZ[Z]] = {
    val unevaluated: Option[ISZ[Z]] = Some(ISZ(invocation))
    if (name == "BaseFunctions::'=='" || name == "BaseFunctions::'!='" || name == "BaseFunctions::'==='" ||
      name == "BaseFunctions::'!=='") {
      var x = evaluateArgument(r = r, invocation = invocation, i = 0, target = target)
      var y = evaluateArgument(r = r, invocation = invocation, i = 1, target = target)
      if (isCollection(r, x) && isCollection(r, y)) {
        x = Some(elementsOf(r, x.get(0)))
        y = Some(elementsOf(r, y.get(0)))
      }
      if (x.isEmpty || y.isEmpty) {
        return unevaluated
      }
      val eq = equalLists(r, x.get, y.get)
      return booleanResult(r, if (name == "BaseFunctions::'=='" || name == "BaseFunctions::'==='") eq else !eq)
    } else if (name == "BaseFunctions::istype" || name == "BaseFunctions::hastype" || name == "BaseFunctions::'@'" ||
      name == "BaseFunctions::'@@'" || name == "BaseFunctions::as" || name == "BaseFunctions::meta") {
      val typ = typeArgument(r, invocation)
      if (typ >= 0) {
        evaluateArgument(r = r, invocation = invocation, i = 0, target = target) match {
          case Some(values) =>
            if (name == "BaseFunctions::as" || name == "BaseFunctions::meta") {
              return Some(for (v <- values if isType(r, v, typ)) yield v)
            } else if (name == "BaseFunctions::'@'" || name == "BaseFunctions::'@@'") {
              return booleanResult(r, ops.ISZOps(values).exists((v: Z) => isType(r, v, typ)))
            } else if (name == "BaseFunctions::istype") {
              return booleanResult(r, ops.ISZOps(values).forall((v: Z) => isType(r, v, typ)))
            } else {
              return booleanResult(r, ops.ISZOps(values).forall((v: Z) => hasType(r, v, typ)))
            }
          case _ =>
        }
      }
      return unevaluated
    } else if (name == "BaseFunctions::','") {
      evaluateArgument(r = r, invocation = invocation, i = 0, target = target) match {
        case Some(xs) =>
          evaluateArgument(r = r, invocation = invocation, i = 1, target = target) match {
            case Some(ys) => return Some(xs ++ ys)
            case _ =>
          }
        case _ =>
      }
      return unevaluated
    } else if (name == "BaseFunctions::'#'") {
      return index(r, invocation, target)
    } else if (name == "DataFunctions::not" || name == "DataFunctions::'|'" || name == "DataFunctions::xor" ||
      name == "DataFunctions::'&'") {
      // BooleanFunction: only not has a unary form, the others only a binary one
      val x = booleanValue(r = r, invocation = invocation, i = 0, target = target)
      val y = booleanValue(r = r, invocation = invocation, i = 1, target = target)
      val unary = Expressions.argumentOf(r, invocation).size == 1
      if (name == "DataFunctions::not") {
        return if (unary) booleanResult(r, !isTrue(x)) else unevaluated
      } else if (unary) {
        return unevaluated
      } else if (name == "DataFunctions::'|'") {
        return booleanResult(r, isTrue(x) | isTrue(y))
      } else if (name == "DataFunctions::xor") {
        return booleanResult(r, isTrue(x) |^ isTrue(y))
      } else {
        return booleanResult(r, isTrue(x) & isTrue(y))
      }
    } else if (name == "DataFunctions::'..'") {
      val x = argumentValue(r = r, invocation = invocation, i = 0, target = target)
      val y = argumentValue(r = r, invocation = invocation, i = 1, target = target)
      if (valueKind(r, x) == 3 && valueKind(r, y) == 3 && x >= 0 && y >= 0) {
        var out = ISZ[Z]()
        var i = intOf(r, x)
        while (i <= intOf(r, y)) {
          out = out :+ literalInteger(r, i)
          i = i + 1
        }
        return Some(out)
      }
      return unevaluated
    } else if (ops.StringOps(name).startsWith("DataFunctions::")) {
      return arithmetic(r = r, name = name, invocation = invocation, target = target)
    } else if (name == "ControlFunctions::'.'") {
      return dot(r, invocation, target)
    } else if (name == "ControlFunctions::if") {
      booleanValue(r = r, invocation = invocation, i = 0, target = target) match {
        case Some(test) =>
          return expressionValue(r = r, invocation = invocation, i = if (test) 1 else 2, target = target)
        case _ => return unevaluated
      }
    } else if (name == "ControlFunctions::and" || name == "ControlFunctions::or" ||
      name == "ControlFunctions::implies") {
      // ConditionalLogicalFunction
      val first = booleanValue(r = r, invocation = invocation, i = 0, target = target)
      val stop: B = if (name == "ControlFunctions::or") isTrue(first) else !isTrue(first)
      if (stop) {
        return booleanResult(r, name != "ControlFunctions::and")
      }
      booleanExpressionValue(r = r, invocation = invocation, i = 1, target = target) match {
        case Some(second) => return booleanResult(r, second)
        case _ => return unevaluated
      }
    } else if (name == "ControlFunctions::'??'") {
      evaluateArgument(r = r, invocation = invocation, i = 0, target = target) match {
        case Some(xs) =>
          return if (xs.isEmpty) expressionValue(r = r, invocation = invocation, i = 1, target = target) else Some(xs)
        case _ => return unevaluated
      }
    } else if (name == "ControlFunctions::collect" || name == "ControlFunctions::select") {
      return collectSelected(r = r, invocation = invocation, target = target,
        isSelect = name == "ControlFunctions::select")
    }
    return unevaluated
  }

  /** EqualsFunction.isCollection: one value, a type specializing Collections::Collection. */
  def isCollection(r: Resolver, values: Option[ISZ[Z]]): B = {
    values match {
      case Some(vs) if vs.size == 1 && vs(0) >= 0 && Derived.isA(r, vs(0), Cls.Type) =>
        return Transform.specializes(r = r, sub = vs(0), sup = Implied.libraryType(r, ISZ(collectionDataType)),
          visited = Scopes.newSet)
      case _ => return F
    }
  }

  /** EvaluationUtil.getElementsOf: the collection's Collection::elements evaluated in it. */
  def elementsOf(r: Resolver, collection: Z): ISZ[Z] = {
    return evaluateFeatureChain(r, ISZ(collection, Implied.libraryType(r, ISZ(collectionElementsFeature))), collection)
  }

  /** IndexFunction */
  def index(r: Resolver, invocation: Z, target: Z): Option[ISZ[Z]] = {
    val unevaluated: Option[ISZ[Z]] = Some(ISZ(invocation))
    val seqOpt = evaluateArgument(r = r, invocation = invocation, i = 0, target = target)
    val indexesOpt = evaluateArgument(r = r, invocation = invocation, i = 1, target = target)
    if (seqOpt.isEmpty || indexesOpt.isEmpty) {
      return unevaluated
    }
    val seq = seqOpt.get
    val indexes = indexesOpt.get
    if (isOfType(r, seq, arrayDataType)) {
      val array = seq(0)
      val dimensions = evaluateFeatureChain(r, ISZ(array, Implied.libraryType(r, ISZ(arrayDimensionsFeature))), array)
      val n = dimensions.size
      if (indexes.size != n) {
        return unevaluated
      }
      var flat: Z = 1
      for (i <- 0 until n) {
        if (!(valueKind(r, dimensions(i)) == 3 && valueKind(r, indexes(i)) == 3)) {
          return unevaluated
        }
        val dim = intOf(r, dimensions(i))
        val idx = intOf(r, indexes(i))
        if (idx > dim) {
          return unevaluated
        }
        flat = wrap32(dim * (flat - 1) + idx)
      }
      return indexCollection(r = r, invocation = invocation, collection = array, idx = flat)
    } else if (indexes.size == 1 && valueKind(r, indexes(0)) == 3) {
      val idx = intOf(r, indexes(0))
      if (isOfType(r, seq, orderedCollectionDataType)) {
        return indexCollection(r = r, invocation = invocation, collection = seq(0), idx = idx)
      }
      return Some(indexSequence(seq, idx))
    }
    return unevaluated
  }

  /** IndexFunction.isArray and isOrderedCollection: one value, a type specializing the library type. */
  def isOfType(r: Resolver, seq: ISZ[Z], name: String): B = {
    return seq.size == 1 && seq(0) >= 0 && Derived.isA(r, seq(0), Cls.Type) &&
      Transform.specializes(r = r, sub = seq(0), sup = Implied.libraryType(r, ISZ(name)), visited = Scopes.newSet)
  }

  def indexCollection(r: Resolver, invocation: Z, collection: Z, idx: Z): Option[ISZ[Z]] = {
    return Some(indexSequence(elementsOf(r, collection), idx))
  }

  @pure def indexSequence(seq: ISZ[Z], idx: Z): ISZ[Z] = {
    return if (idx < 1 || idx > seq.size) ISZ() else ISZ(seq(idx - 1))
  }

  /** ArithmeticFunction (and the comparisons): on two integers (Java ints), two numbers (as doubles), or two strings;
    * unary + and - on one number. An operation the function does not define for its operands (unary * on a number,
    * - on strings) gives None, as the pilot's undefined operations return null; one argument that is not a number
    * gives none; other operands the invocation itself. */
  def arithmetic(r: Resolver, name: String, invocation: Z, target: Z): Option[ISZ[Z]] = {
    val unevaluated: Option[ISZ[Z]] = Some(ISZ(invocation))
    val x = argumentValue(r = r, invocation = invocation, i = 0, target = target)
    val y = argumentValue(r = r, invocation = invocation, i = 1, target = target)
    val kx: Z = if (x < 0) -1 else valueKind(r, x)
    val ky: Z = if (y < 0) -1 else valueKind(r, y)
    if (Expressions.argumentOf(r, invocation).size == 1) {
      if (kx == 3) {
        return if (name == "DataFunctions::'-'") integerResult(r, -intOf(r, x))
          else if (name == "DataFunctions::'+'") integerResult(r, intOf(r, x))
          else None()
      } else if (kx == 4) {
        return if (name == "DataFunctions::'-'") realResult(r, -realOf(r, x))
          else if (name == "DataFunctions::'+'") realResult(r, realOf(r, x))
          else None()
      }
      return Some(ISZ())
    }
    if (kx == 3 && ky == 3) {
      val a = intOf(r, x)
      val b = intOf(r, y)
      if (name == "DataFunctions::'+'") {
        return integerResult(r, a + b)
      } else if (name == "DataFunctions::'-'") {
        return integerResult(r, a - b)
      } else if (name == "DataFunctions::'*'") {
        return integerResult(r, a * b)
      } else if (name == "DataFunctions::'%'") {
        return if (b == 0) Some(ISZ()) else integerResult(r, a % b)
      } else if (name == "DataFunctions::'/'" || name == "DataFunctions::'**'" || name == "DataFunctions::'^'") {
        return realOp(r = r, name = name, a = EvalMath.toF64(a), b = EvalMath.toF64(b), invocation = invocation)
      } else if (name == "DataFunctions::'<'") {
        return booleanResult(r, a < b)
      } else if (name == "DataFunctions::'<='") {
        return booleanResult(r, a <= b)
      } else if (name == "DataFunctions::'>'") {
        return booleanResult(r, a > b)
      } else if (name == "DataFunctions::'>='") {
        return booleanResult(r, a >= b)
      }
      return unevaluated
    } else if ((kx == 3 || kx == 4) && (ky == 3 || ky == 4)) {
      val a: F64 = if (kx == 3) EvalMath.toF64(intOf(r, x)) else realOf(r, x)
      val b: F64 = if (ky == 3) EvalMath.toF64(intOf(r, y)) else realOf(r, y)
      return realOp(r = r, name = name, a = a, b = b, invocation = invocation)
    } else if (kx == 2 && ky == 2) {
      val a = stringOf(r, x)
      val b = stringOf(r, y)
      if (name == "DataFunctions::'+'") {
        return Some(ISZ(literalString(r, st"$a$b".render)))
      } else if (name == "DataFunctions::'<'") {
        return booleanResult(r, EvalMath.compare(a, b) < 0)
      } else if (name == "DataFunctions::'<='") {
        return booleanResult(r, EvalMath.compare(a, b) <= 0)
      } else if (name == "DataFunctions::'>'") {
        return booleanResult(r, EvalMath.compare(a, b) > 0)
      } else if (name == "DataFunctions::'>='") {
        return booleanResult(r, EvalMath.compare(a, b) >= 0)
      }
      return None()
    }
    return unevaluated
  }

  /** binaryRealOp of the arithmetic functions. */
  def realOp(r: Resolver, name: String, a: F64, b: F64, invocation: Z): Option[ISZ[Z]] = {
    if (name == "DataFunctions::'+'") {
      return realResult(r, a + b)
    } else if (name == "DataFunctions::'-'") {
      return realResult(r, a - b)
    } else if (name == "DataFunctions::'*'") {
      return realResult(r, a * b)
    } else if (name == "DataFunctions::'/'") {
      return if (b ~~ 0.0d) Some(ISZ()) else realResult(r, a / b)
    } else if (name == "DataFunctions::'%'") {
      return if (b ~~ 0.0d) Some(ISZ()) else realResult(r, a % b)
    } else if (name == "DataFunctions::'**'" || name == "DataFunctions::'^'") {
      return realResult(r, EvalMath.pow(a, b))
    } else if (name == "DataFunctions::'<'") {
      return booleanResult(r, a < b)
    } else if (name == "DataFunctions::'<='") {
      return booleanResult(r, a <= b)
    } else if (name == "DataFunctions::'>'") {
      return booleanResult(r, a > b)
    } else if (name == "DataFunctions::'>='") {
      return booleanResult(r, a >= b)
    }
    return Some(ISZ(invocation))
  }

  /** DotFunction: each feature value of the first argument chained with the target feature (or its chaining
    * features), evaluated in the target (if a type). */
  def dot(r: Resolver, invocation: Z, target: Z): Option[ISZ[Z]] = {
    evaluateArgument(r = r, invocation = invocation, i = 0, target = target) match {
      case Some(list) =>
        val targetFeature = targetFeatureOfExpression(r, invocation)
        if (targetFeature >= 0 && Derived.isA(r, targetFeature, Cls.Feature)) {
          val typ: Z = if (target >= 0 && Derived.isA(r, target, Cls.Type)) target else -1
          val targetChaining = Usages.chainingFeaturesOf(r, targetFeature)
          var result = ISZ[Z]()
          for (element <- list if element >= 0 && Derived.isA(r, element, Cls.Feature)) {
            val chaining: ISZ[Z] = if (targetChaining.isEmpty) ISZ(element, targetFeature)
              else ISZ(element) ++ targetChaining
            result = result ++ evaluateFeatureChain(r, chaining, typ)
          }
          return Some(result)
        }
      case _ =>
    }
    return Some(ISZ(invocation))
  }

  /** ControlFunction.collectSelected: the second argument's value (an expression) evaluated on each value of the
    * first; collect keeps the results, select the values whose result is true. */
  def collectSelected(r: Resolver, invocation: Z, target: Z, isSelect: B): Option[ISZ[Z]] = {
    val listOpt = evaluateArgument(r = r, invocation = invocation, i = 0, target = target)
    val expr = argumentValue(r = r, invocation = invocation, i = 1, target = target)
    if (listOpt.isEmpty || expr < 0 || !Derived.isA(r, expr, Cls.Expression)) {
      return Some(ISZ(invocation))
    }
    var result = ISZ[Z]()
    for (value <- listOpt.get) {
      evaluateExpression(r = r, expression = expr, target = target, arguments = ISZ(value)) match {
        case Some(exprValue) =>
          if (!isSelect) {
            result = result ++ exprValue
          } else if (exprValue.size == 1 && valueKind(r, exprValue(0)) == 1 && boolOf(r, exprValue(0))) {
            result = result :+ value
          }
        case _ =>
      }
    }
    return Some(result)
  }

  // ---------------------------------------------------------------- Expression's operations (the delegates)

  /** Expression.evaluate(target), by the class's delegate: a null expression none; a literal itself; a feature
    * reference, a metadata access and a model-level evaluable invocation as the evaluator does (an invocation that
    * is not: None); a constraint or calculation usage none; another expression its result expression's. */
  def evaluateOperation(r: Resolver, e: Z, target: Z): Option[ISZ[Z]] = {
    val c = Naming.implementingClass(r, e, ISZ(Cls.NullExpression, Cls.LiteralExpression,
      Cls.FeatureReferenceExpression,
      Cls.MetadataAccessExpression, Cls.InvocationExpression, Cls.ConstraintUsage, Cls.CalculationUsage,
        Cls.Expression))
    if (c == Cls.NullExpression || c == Cls.ConstraintUsage || c == Cls.CalculationUsage) {
      return Some(ISZ())
    } else if (c == Cls.LiteralExpression) {
      return Some(ISZ(e))
    } else if (c == Cls.FeatureReferenceExpression) {
      return evaluateFeatureReference(r, e, target)
    } else if (c == Cls.MetadataAccessExpression) {
      return evaluateMetadataAccess(r, e)
    } else if (c == Cls.InvocationExpression) {
      return if (modelLevelEvaluable(r, e, Scopes.newSet)) evaluateInvocation(r, e, target) else None()
    }
    val resultExpression = resultExpressionOf(r, e)
    return if (resultExpression < 0) None() else evaluateOperation(r, resultExpression, target)
  }

  /** Expression.modelLevelEvaluable(visited), by the class's delegate. */
  def modelLevelEvaluable(r: Resolver, e: Z, visited: ZSet): B = {
    val c = Naming.implementingClass(r, e, ISZ(Cls.CalculationUsage, Cls.ConstraintUsage, Cls.ConstructorExpression,
      Cls.FeatureReferenceExpression, Cls.InvocationExpression, Cls.LiteralExpression, Cls.MetadataAccessExpression,
      Cls.NullExpression, Cls.Expression))
    if (c == Cls.CalculationUsage || c == Cls.ConstraintUsage) {
      return F
    } else if (c == Cls.LiteralExpression || c == Cls.MetadataAccessExpression || c == Cls.NullExpression) {
      return T
    } else if (c == Cls.ConstructorExpression) {
      return ops.ISZOps(Expressions.argumentOf(r, e)).forall((a: Z) => modelLevelEvaluable(r, a, visited))
    } else if (c == Cls.InvocationExpression) {
      val function = functionOf(r, e)
      return function >= 0 && libraryFunctionOf(r, function).nonEmpty &&
        ops.ISZOps(Expressions.argumentOf(r, e)).forall((a: Z) => modelLevelEvaluable(r, a, visited))
    } else if (c == Cls.FeatureReferenceExpression) {
      val referent = Connectors.referentOf(r, e)
      if (referent == -1 || (referent >= 0 && Transform.specializes(r = r, sub = referent,
        sup = Implied.libraryType(r, ISZ(selfReferenceFeature)), visited = Scopes.newSet))) {
        return T
      }
      if (referent < 0) {
        // an unresolved referent (the pilot's proxy): not owned, no featuring types, no value
        return T
      }
      if (visited.contains(referent)) {
        return F
      }
      visited.add(referent)
      var result = F
      if (Derived.isA(r, referent, Cls.Expression) && modelLevelEvaluable(r, referent, visited)) {
        result = T
      } else {
        val owningType = Derived.owningType(r, referent)
        if (Derived.isA(r, owningType, Cls.Metaclass) || Derived.isA(r, owningType, Cls.MetadataFeature)) {
          result = T
        } else if (Featuring.featuringTypesOf(r, referent).nonEmpty) {
          result = F
        } else {
          val valueExpression = Expressions.valueExpressionFor(r, referent)
          result = valueExpression < 0 || modelLevelEvaluable(r, valueExpression, visited)
        }
      }
      visited.remove(referent)
      return result
    }
    // Expression's: every parameter in (or the result), with no owned features and no value; then the result
    // expression
    val result = Inheritance.resultParameterOf(r, e)
    for (p <- Inheritance.directedFeatureOf(r, e)) {
      if (!((Expressions.directionOf(r, e, p) == FeatureDirectionKind.IN || p == result) &&
        Inheritance.ownedFeatures(r, p).isEmpty && Expressions.valuationFor(r, p) < 0)) {
        return F
      }
    }
    val resultExpression = resultExpressionOf(r, e)
    return resultExpression < 0 || modelLevelEvaluable(r, resultExpression, visited)
  }

  /** ExpressionUtil.checkConditionOn (Expression.checkCondition): the condition evaluates to true. */
  def checkConditionOn(r: Resolver, element: Z, condition: Z): B = {
    if (condition < 0) {
      return T
    }
    evaluateOperation(r, condition, element) match {
      case Some(vs) => return vs.size == 1 && valueKind(r, vs(0)) == 1 && boolOf(r, vs(0))
      case _ => return F
    }
  }

  /** ExpressionUtil.checkConditionsOn: every condition holds for one of the element's metadata features (its
    * metadata, then its metaclass feature), or with none, for no target. (No condition: true, without creating the
    * metaclass feature, which nothing would see.) */
  def checkConditionsOn(r: Resolver, element: Z, conditions: ISZ[Z]): B = {
    if (element < 0) {
      return F
    }
    if (conditions.isEmpty) {
      return T
    }
    val mf = metaclassFeatureFor(r, element)
    val all = allMetadataFeaturesOf(r, element)
    val metadataFeatures: ISZ[Z] = if (mf >= 0) all :+ mf else all
    for (cond <- conditions) {
      val holds: B = if (metadataFeatures.isEmpty) checkConditionOn(r, -1, cond)
        else ops.ISZOps(metadataFeatures).exists((m: Z) => checkConditionOn(r, m, cond))
      if (!holds) {
        return F
      }
    }
    return T
  }

  /** Package.filterCondition: the owned members of its element filter memberships that are expressions. */
  def filterConditionsOf(r: Resolver, pkg: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    for (m <- Derived.ownedMemberships(r, pkg) if Derived.isA(r, m, Cls.ElementFilterMembership)) {
      val e = Derived.ownedMemberElement(r, m)
      if (e >= 0 && Derived.isA(r, e, Cls.Expression)) {
        out = out :+ e
      }
    }
    return out
  }

  /** Package.includeAsMember (Package_includeAsMember) */
  def includeAsMember(r: Resolver, pkg: Z, element: Z): B = {
    return checkConditionsOn(r, element, filterConditionsOf(r, pkg))
  }

  // ---------------------------------------------------------------- base types (TypeAdapter.getBaseTypes)

  /** getBaseTypes, by the adapter's override: MetadataFeatureAdapter's, none; TypeAdapter's (while not computing
    * them already: after each metadata feature's types are resolved, the values of its features that specialize
    * the library's baseType feature, evaluated with the metadata feature as target, each first result's metaclass
    * reference if a type); FeatureAdapter's, those that are features; ClassifierAdapter's, those (a feature by its
    * types) that are classifiers. */
  def baseTypes(r: Resolver, g: Z): ISZ[Z] = {
    val a = Adapters.overriding(r, g, ISZ(Cls.Classifier, Cls.MetadataFeature, Cls.Feature))
    if (a == Cls.MetadataFeature) {
      return ISZ()
    }
    val types = typeBaseTypes(r, g)
    if (a == Cls.Feature) {
      return for (t <- types if Derived.isA(r, t, Cls.Feature)) yield t
    }
    if (a != Cls.Classifier) {
      return types
    }
    var out = ISZ[Z]()
    for (t <- types) {
      val ts: ISZ[Z] = if (Derived.isA(r, t, Cls.Feature)) Inheritance.typesOf(r, t) else ISZ(t)
      for (x <- ts if x >= 0 && Derived.isA(r, x, Cls.Classifier)) {
        out = out :+ x
      }
    }
    return out
  }

  def typeBaseTypes(r: Resolver, g: Z): ISZ[Z] = {
    var out = ISZ[Z]()
    if (r.baseTypesBlocked.contains(g)) {
      return out
    }
    val visited = Scopes.newSet
    for (mf <- allMetadataFeaturesOf(r, g)) {
      // the metaclass resolved first (FeatureUtil.getTypesOf)
      Inheritance.collectTypes(r, mf, visited)
      r.baseTypesBlocked = r.baseTypesBlocked + g
      val baseTypeFeature: Z = Adapters.defaultSupertypeFor(r.md.classOf(mf), "baseType") match {
        case Some(n) => Implied.libraryType(r, ISZ(n))
        case _ => -1
      }
      for (f <- Inheritance.featureOf(r, mf)
           if Transform.specializes(r = r, sub = f, sup = baseTypeFeature, visited = Scopes.newSet)) {
        val expr = Expressions.valueExpressionFor(r, f)
        if (expr >= 0) {
          evaluateOperation(r, expr, mf) match {
            case Some(results) if results.nonEmpty =>
              val ref = metaclassReferenceOf(r, results(0))
              if (ref >= 0 && Derived.isA(r, ref, Cls.Type)) {
                out = out :+ ref
              }
            case _ =>
          }
        }
      }
      r.baseTypesBlocked = r.baseTypesBlocked - g
    }
    return out
  }
}
