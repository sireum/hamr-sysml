// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.build

import org.sireum._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.pilot.metamodel._
import org.sireum.test._

/** The post-processors' pieces against what the pilot's code gives (each expected value was printed by the
  * pilot's jar, release 2026-10): ElementUtil's string functions, and which post-processor the factories give
  * each class. The post-processors themselves are checked against the pilot by PilotCompareTest. */
class PostProcessorsTest extends TestSuite {

  val t: ClassTable = Metamodel.table

  "unescapeString as the pilot's ElementUtil" in {
    for ((s, r) <- Seq(
      "'a\\'b'" -> "a'b",
      "\"x\\ty\\n\\\\z\"" -> "x\ty\n\\z",
      "abc" -> "abc",
      "'\\q'" -> " ",
      "'" -> "",
      "" -> "",
      "'it''s'" -> "it''s",
      "'\\b\\f\\r\\\"'" -> "\b\f\r\"")) {
      assert(PostProcessors.unescapeString(String(s)) == String(r), s)
    }
  }

  "processCommentBody as the pilot's ElementUtil" in {
    for ((s, r) <- Seq(
      "/* abc */" -> "abc ",
      "/*\n * line1\n * line2\n */" -> "line1\nline2\n",
      "/*\r\n * a\r\n *b\r\n */" -> "a\nb\n",
      "/**/" -> "",
      "/* a\n\n */" -> "a\n\n",
      "/*\n*\n**x\n *  y\n*/" -> "\n*x\n y",
      "  /* x */" -> "x ",
      "/* a */ /* b */" -> "a */ /* b ",
      "/* a\rb */" -> "a\rb ",
      "/*\n */" -> "",
      "/* only\n */" -> "only\n",
      "no comment" -> "no comment",
      "/* x\n\t y */" -> "x\ny ",
      "/* * a\n * b */" -> "a\nb ")) {
      assert(PostProcessors.processCommentBody(String(s)) == String(r), s)
    }
  }

  /** Each concrete class, with the post-processor KerMLParserPostProcessorFactory gives it and the one
    * SysMLParserPostProcessorFactory gives it (their classes' names without ParserPostProcessor). */
  val dispatch: Predef.String =
    """|AcceptActionUsage Step ActionUsage
      |ActionDefinition Classifier Definition
      |ActionUsage Step ActionUsage
      |ActorMembership ParameterMembership ParameterMembership
      |AllocationDefinition Relationship Relationship
      |AllocationUsage Feature ConnectionUsage
      |AnalysisCaseDefinition Classifier Definition
      |AnalysisCaseUsage Expression CaseUsage
      |AnnotatingElement AnnotatingElement AnnotatingElement
      |Annotation Annotation Annotation
      |AssertConstraintUsage Expression OccurrenceUsage
      |AssignmentActionUsage Step ActionUsage
      |Association Classifier Classifier
      |AssociationStructure Relationship Relationship
      |AttributeDefinition Classifier Definition
      |AttributeUsage Feature AttributeUsage
      |Behavior Classifier Classifier
      |BindingConnector Feature Feature
      |BindingConnectorAsUsage Feature Usage
      |BooleanExpression Expression Expression
      |CalculationDefinition Classifier Definition
      |CalculationUsage Expression CalculationUsage
      |CaseDefinition Classifier Definition
      |CaseUsage Expression CaseUsage
      |Class Classifier Classifier
      |Classifier Classifier Classifier
      |CollectExpression InvocationExpression InvocationExpression
      |Comment Comment Comment
      |ConcernDefinition Classifier Definition
      |ConcernUsage Expression OccurrenceUsage
      |ConjugatedPortDefinition Classifier Definition
      |ConjugatedPortTyping FeatureTyping FeatureTyping
      |Conjugation Conjugation Conjugation
      |ConnectionDefinition Relationship Relationship
      |ConnectionUsage Feature ConnectionUsage
      |Connector Feature Feature
      |ConstraintDefinition Classifier Definition
      |ConstraintUsage Expression OccurrenceUsage
      |ConstructorExpression InstantiationExpression InstantiationExpression
      |CrossSubsetting Subsetting Subsetting
      |DataType Classifier Classifier
      |DecisionNode Step ActionUsage
      |Definition Classifier Definition
      |Dependency Dependency Dependency
      |Differencing Differencing Differencing
      |Disjoining Disjoining Disjoining
      |Documentation Comment Comment
      |ElementFilterMembership Membership Membership
      |EndFeatureMembership EndFeatureMembership EndFeatureMembership
      |EnumerationDefinition Classifier Definition
      |EnumerationUsage Feature AttributeUsage
      |EventOccurrenceUsage Feature OccurrenceUsage
      |ExhibitStateUsage Step ActionUsage
      |Expression Expression Expression
      |Feature Feature Feature
      |FeatureChainExpression FeatureChainExpression FeatureChainExpression
      |FeatureChaining Relationship Relationship
      |FeatureInverting FeatureInverting FeatureInverting
      |FeatureMembership FeatureMembership FeatureMembership
      |FeatureReferenceExpression FeatureReferenceExpression FeatureReferenceExpression
      |FeatureTyping FeatureTyping FeatureTyping
      |FeatureValue Membership Membership
      |Flow Step Step
      |FlowDefinition Relationship Definition
      |FlowEnd Feature Feature
      |FlowUsage Step ActionUsage
      |ForLoopActionUsage Step ActionUsage
      |ForkNode Step ActionUsage
      |FramedConcernMembership FeatureMembership FeatureMembership
      |Function Classifier Classifier
      |IfActionUsage Step ActionUsage
      |IncludeUseCaseUsage Expression CaseUsage
      |IndexExpression InvocationExpression InvocationExpression
      |Interaction Relationship Relationship
      |InterfaceDefinition Relationship Relationship
      |InterfaceUsage Feature ConnectionUsage
      |Intersecting Intersecting Intersecting
      |Invariant Expression Expression
      |InvocationExpression InvocationExpression InvocationExpression
      |ItemDefinition Classifier Definition
      |ItemUsage Feature ItemUsage
      |JoinNode Step ActionUsage
      |LibraryPackage Namespace Namespace
      |LiteralBoolean LiteralExpression LiteralExpression
      |LiteralExpression LiteralExpression LiteralExpression
      |LiteralInfinity LiteralExpression LiteralExpression
      |LiteralInteger LiteralExpression LiteralExpression
      |LiteralRational LiteralExpression LiteralExpression
      |LiteralString LiteralString LiteralString
      |Membership Membership Membership
      |MembershipExpose Import Import
      |MembershipImport Import Import
      |MergeNode Step ActionUsage
      |Metaclass Classifier Classifier
      |MetadataAccessExpression Expression Expression
      |MetadataDefinition Classifier Definition
      |MetadataFeature Feature Feature
      |MetadataUsage AnnotatingElement ItemUsage
      |Multiplicity Feature Feature
      |MultiplicityRange Feature Feature
      |Namespace Namespace Namespace
      |NamespaceExpose NamespaceImport NamespaceImport
      |NamespaceImport NamespaceImport NamespaceImport
      |NullExpression Expression Expression
      |ObjectiveMembership FeatureMembership FeatureMembership
      |OccurrenceDefinition Classifier Definition
      |OccurrenceUsage Feature OccurrenceUsage
      |OperatorExpression InvocationExpression InvocationExpression
      |OwningMembership Membership Membership
      |Package Namespace Namespace
      |ParameterMembership ParameterMembership ParameterMembership
      |PartDefinition Classifier Definition
      |PartUsage Feature PartUsage
      |PayloadFeature Feature Feature
      |PerformActionUsage Step ActionUsage
      |PortConjugation Conjugation PortConjugation
      |PortDefinition Classifier Definition
      |PortUsage Feature PortUsage
      |Predicate Classifier Classifier
      |Redefinition Redefinition Redefinition
      |ReferenceSubsetting ReferenceSubsetting ReferenceSubsetting
      |ReferenceUsage Feature Usage
      |RenderingDefinition Classifier Definition
      |RenderingUsage Feature PartUsage
      |RequirementConstraintMembership FeatureMembership FeatureMembership
      |RequirementDefinition Classifier Definition
      |RequirementUsage Expression OccurrenceUsage
      |RequirementVerificationMembership FeatureMembership FeatureMembership
      |ResultExpressionMembership FeatureMembership FeatureMembership
      |ReturnParameterMembership ParameterMembership ParameterMembership
      |SatisfyRequirementUsage Expression OccurrenceUsage
      |SelectExpression InvocationExpression InvocationExpression
      |SendActionUsage Step ActionUsage
      |Specialization Specialization Specialization
      |StakeholderMembership ParameterMembership ParameterMembership
      |StateDefinition Classifier Definition
      |StateSubactionMembership FeatureMembership FeatureMembership
      |StateUsage Step ActionUsage
      |Step Step Step
      |Structure Classifier Classifier
      |Subclassification Subclassification Subclassification
      |SubjectMembership ParameterMembership ParameterMembership
      |Subsetting Subsetting Subsetting
      |Succession Feature Feature
      |SuccessionAsUsage Feature Usage
      |SuccessionFlow Step Step
      |SuccessionFlowUsage Step ActionUsage
      |TerminateActionUsage Step ActionUsage
      |TextualRepresentation TextualRepresentation TextualRepresentation
      |TransitionFeatureMembership FeatureMembership FeatureMembership
      |TransitionUsage Step ActionUsage
      |TriggerInvocationExpression InvocationExpression InvocationExpression
      |Type Type Type
      |TypeFeaturing TypeFeaturing TypeFeaturing
      |Unioning Unioning Unioning
      |Usage Feature Usage
      |UseCaseDefinition Classifier Definition
      |UseCaseUsage Expression CaseUsage
      |VariantMembership Membership Membership
      |VerificationCaseDefinition Classifier Definition
      |VerificationCaseUsage Expression CaseUsage
      |ViewDefinition Classifier Definition
      |ViewRenderingMembership FeatureMembership FeatureMembership
      |ViewUsage Feature PartUsage
      |ViewpointDefinition Classifier Definition
      |ViewpointUsage Expression OccurrenceUsage
      |WhileLoopActionUsage Step ActionUsage""".stripMargin

  "each class gets the pilot's post-processor, from KerML's factory and from SysML's" in {
    val rows = dispatch.split('\n').toSeq.map(_.split(' '))
    assert(rows.size == t.classes.elements.count(!_.isAbstract))
    for (Array(c, kerml, sysml) <- rows) {
      val id = t.classId(String(c)).get
      assert(t.classes(PostProcessors.caseOf(id, F)).name.value == kerml, c)
      assert(t.classes(PostProcessors.caseOf(id, T)).name.value == sysml, c)
      assert(PostProcessors.chainOf(PostProcessors.caseOf(id, T))(0) == Cls.Element)
    }
  }
}
