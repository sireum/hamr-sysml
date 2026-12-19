// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.build

import org.sireum._
import org.sireum.hamr.sysml.kerml.Parser
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.pilot.metamodel._
import org.sireum.test._

/** The element builder on the standard library and on small examples. (PilotCompareTest compares every
  * library element with the pilot's, given the pilot's dump.) */
class BuilderTest extends TestSuite {

  lazy val library: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources") / "sysml.library"

  def build(src: Predef.String, isSysML: Boolean = true): ElementFile = {
    val r = message.Reporter.create
    val f = Builder.build("test", String(src), Parser.parse(None(), String(src), B(isSysML), r).get, B(isSysML), r)
    assert(!r.hasIssue, r.messages.elements.map(_.text.value).mkString("; "))
    f
  }

  def all(f: ElementFile, cls: Z): Seq[Z] = (0 until f.size.toInt).map(Z(_)).filter(e => f.classOf(e) == cls)

  "every library file builds without errors" in {
    val files = Os.Path.walk(library, F, F, p => p.ext == String("sysml") || p.ext == String("kerml"))
    assert(files.size == 94)
    var n: Z = 0
    for (file <- files.elements) {
      val r = message.Reporter.create
      val tree = Parser.parse(Some(file.toUri), file.read, file.ext == String("sysml"), r).get
      n = n + Builder.build(file.toUri, file.read, tree, file.ext == String("sysml"), r).size
      assert(!r.hasIssue, s"$file: ${r.messages.elements.map(_.text.value).mkString("; ")}")
    }
    assert(n == Z(93338)) // as many as the pilot's parser makes
  }

  "speed on the standard library (with KERML_BUILD_BENCH set)" in {
    if (System.getenv("KERML_BUILD_BENCH") != null) {
      val t0 = System.nanoTime()
      val langs = (Builder.kerml, Builder.sysml)
      println(f"languages (grammars read, automata built and determinized): ${(System.nanoTime() - t0) / 1e6}%.0f ms")
      val files = Os.Path.walk(library, F, F, p => p.ext == String("sysml") || p.ext == String("kerml")).elements.toVector
      val inputs = files.map(f => (f.toUri, f.read, f.ext == String("sysml")))
      val trees = inputs.map { case (u, c, s) => Parser.parse(Some(u), c, s, message.Reporter.create).get }
      def time(f: => Unit): Double = { val t = System.nanoTime(); f; (System.nanoTime() - t) / 1e6 }
      def median(f: => Unit): Double = { for (_ <- 0 until 10) f; val ms = (0 until 15).map(_ => time(f)).sorted; ms(ms.size / 2) }
      val parse = median(inputs.foreach { case (u, c, s) => Parser.parse(Some(u), c, s, message.Reporter.create) })
      val build = median(inputs.indices.foreach(i => Builder.build(inputs(i)._1, inputs(i)._2, trees(i), inputs(i)._3, message.Reporter.create)))
      val buildPar = median(java.util.stream.IntStream.range(0, inputs.size).parallel().forEach(i =>
        Builder.build(inputs(i)._1, inputs(i)._2, trees(i), inputs(i)._3, message.Reporter.create)))
      val both = median(java.util.stream.IntStream.range(0, inputs.size).parallel().forEach { i =>
        val (u, c, s) = inputs(i)
        Builder.build(u, c, Parser.parse(Some(u), c, s, message.Reporter.create).get, s, message.Reporter.create)
      })
      val built = inputs.indices.map(i => Builder.build(inputs(i)._1, inputs(i)._2, trees(i), inputs(i)._3, message.Reporter.create))
      val post = median(inputs.indices.foreach(i => PostProcessors.postProcessAll(built(i), inputs(i)._3)))
      val all = median(java.util.stream.IntStream.range(0, inputs.size).parallel().forEach { i =>
        val (u, c, s) = inputs(i)
        Builder.load(u, c, Parser.parse(Some(u), c, s, message.Reporter.create).get, s, message.Reporter.create)
      })
      println(f"${inputs.size} files, median of 15 after warm-up: parse $parse%.0f ms; build $build%.0f ms; build in parallel $buildPar%.0f ms; parse and build in parallel $both%.0f ms")
      println(f"post-process $post%.0f ms; parse, build and post-process in parallel $all%.0f ms")
      assert(langs._1.rules.size > 0)
    }
  }

  "every HAMR test model builds and post-processes without errors (GUMBO blocks as the pilot reads them)" in {
    val hamr = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up.up
    val dirs = Seq(hamr / "codegen" / "jvm" / "src" / "test" / "resources" / "models",
      hamr / "sysml" / "frontend" / "jvm" / "src" / "test" / "resources" / "models").filter(_.exists)
    // the front end's lints include a model that is meant not to parse
    val unparsed = scala.collection.immutable.Set("Keyword_As_Parameter.sysml")
    var n = 0
    for (d <- dirs; f <- Os.Path.walk(d, F, F, p => p.ext == String("sysml")).elements
         if !f.value.value.contains("/.git/") && !unparsed.contains(f.name.value)) {
      val r = message.Reporter.create
      val content = f.read
      Parser.parse(Some(f.toUri), content, T, r) match {
        case Some(tree) if !r.hasError =>
          Builder.load(f.toUri, content, tree, T, r)
          assert(!r.hasIssue, s"$f: ${r.messages.elements.map(_.text.value).mkString("; ")}")
          n += 1
        case _ => if (!f.value.value.contains("AGREE")) assert(F, s"$f does not parse")
      }
    }
    assert(n > 0)
  }

  "an operand is a parameter: membership, feature with direction in, feature value" in {
    val f = build("package P { attribute q = x + y; }")
    val op = all(f, Cls.OperatorExpression)
    assert(op.size == 1)
    assert(OperatorExpression.operator(f, op.head) == Some(String("+")))
    val members = Element.ownedRelationship(f, op.head)
    assert(members.size == 2 && members.elements.forall(m => f.classOf(m) == Cls.ParameterMembership))
    for (m <- members.elements) {
      assert(Membership.visibility(f, m) == Some(VisibilityKind.PRIVATE))
      val feature = Relationship.ownedRelatedElement(f, m)(0)
      assert(f.classOf(feature) == Cls.Feature && Feature.direction(f, feature) == Some(FeatureDirectionKind.IN))
      val fv = Element.ownedRelationship(f, feature)(0)
      assert(f.classOf(fv) == Cls.FeatureValue && f.classOf(Relationship.ownedRelatedElement(f, fv)(0)) == Cls.FeatureReferenceExpression)
    }
  }

  "ref sets isComposite false; enumeration values are the metamodel's literals" in {
    val f = build("package P { part def A { ref part p; private in attribute q; } }")
    val p = all(f, Cls.PartUsage).head
    assert(Feature.isComposite(f, p) == Some(F))
    val q = all(f, Cls.AttributeUsage).head
    assert(Feature.direction(f, q) == Some(FeatureDirectionKind.IN))
    assert(Membership.visibility(f, f.containerOf(q)) == Some(VisibilityKind.PRIVATE))
  }

  "data type rules that return an enumeration give its literals (entry, do, exit; at, after, when)" in {
    val f = build("package P { state def S { entry action a; do action b; exit action c; } " +
      "action def A { accept at t; accept after d; accept when c; } }")
    val subactions = all(f, Cls.StateSubactionMembership)
    assert(subactions.map(m => StateSubactionMembership.kind(f, m)) ==
      Seq(Some(StateSubactionKind.ENTRY), Some(StateSubactionKind.DO), Some(StateSubactionKind.EXIT)))
    val triggers = all(f, Cls.TriggerInvocationExpression)
    assert(triggers.map(e => TriggerInvocationExpression.kind(f, e)) ==
      Seq(Some(TriggerKind.AT), Some(TriggerKind.AFTER), Some(TriggerKind.WHEN)))
  }

  "every path that reads the same children carries out the same steps, in both languages" in {
    val found = Builder.kerml.ambiguities ++ Builder.sysml.ambiguities
    assert(found.isEmpty, found.elements.mkString("\n"))
  }

  // the expected values below are what the pilot's parser makes (PilotDump)

  "a file with only hidden tokens: the root spans them" in {
    for ((src, len) <- Seq((" ", 1), ("// note\n", 8))) {
      val f = build(src)
      assert(f.size == Z(1) && f.offset(0).value == 0 && f.length(0).value == len, src)
    }
  }

  "a carriage return in a quoted name is kept, in the name and in a reference" in {
    val f = build("package 'a\rb' { part x : 'a\rb'; }\n")
    assert(Element.declaredName(f, all(f, Cls.Package).head) == Some(String("'a\rb'")))
    val spellings = f.refs.elements.collect { case r: Ref.Name => r.spelling }
    assert(spellings == Seq(String("'a\rb'")))
  }

  "names and strings are kept as written" in {
    val f = build("package 'P Q' { attribute s = \"a\\\"b\"; }")
    assert(Element.declaredName(f, all(f, Cls.Package).head) == Some(String("'P Q'")))
    assert(LiteralString.value(f, all(f, Cls.LiteralString).head) == Some(String("\"a\\\"b\"")))
  }
}
