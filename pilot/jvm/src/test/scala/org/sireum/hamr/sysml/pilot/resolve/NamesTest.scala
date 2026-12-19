// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.pilot.Loader
import org.sireum.hamr.sysml.pilot.metamodel.Feat
import org.sireum.test._

/** Qualified names and the library index, against what the pilot's code gives (each expected value printed by
  * the pilot's jar, release 2026-10). */
class NamesTest extends TestSuite {

  lazy val library: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources") / "sysml.library"

  def segs(q: QName): Seq[Predef.String] = q.segments.elements.map(_.value)

  "parseQualifiedName as the pilot's ElementUtil" in {
    for ((text, expected) <- Seq(
      "A::B" -> Seq("A", "B"),
      "'a::b'::C" -> Seq("a::b", "C"),
      "$::X::Y" -> Seq("$", "X", "Y"),
      "A :: B" -> Seq("A ", " B"),
      "'it\\'s'::x" -> Seq("it's", "x"),
      "A::" -> Seq("A"),
      "'q\\\\'::z" -> Seq("q\\", "z"),
      "$" -> Seq("$"),
      "A::B::" -> Seq("A", "B"),
      "''" -> Seq(""),
      "'$'::A" -> Seq("$", "A"))) {
      assert(segs(Names.parseQualifiedName(String(text))) == expected, text)
    }
    // the global scope symbol only as $:: begins a name, not a quoted '$'
    assert(Names.parseQualifiedName("$::X").global && !Names.parseQualifiedName("'$'::A").global)
    assert(segs(Names.getNonGlobalQualifiedName(Names.parseQualifiedName("$::X::Y"))) == Seq("X", "Y"))
    assert(segs(Names.toQualifiedName("A::B::")) == Seq("A", "B"))
  }

  "escapeName and toQualifiedNameString as the pilot's ElementUtil" in {
    for ((n, e) <- Seq("A" -> "A", "a b" -> "'a b'", "_x1" -> "_x1", "1x" -> "'1x'", "it's" -> "'it\\'s'", "" -> "",
      "$" -> "$", "é" -> "'é'")) {
      // (the pilot's probe passed the literal "$", which is the interned global scope symbol)
      assert(Names.escapeName(String(n), n == "$") == String(e), n)
    }
    assert(Names.toQualifiedNameString(Names.qname(ISZ("A", "b c", "D"))) == String("A::'b c'::D"))
  }

  "the library index as the pilot reads it, and what it prunes" in {
    val idx = LibraryIndex.fromJson((library / ".index.json").read).get
    assert(idx.index.size == Z(10266) && idx.index.values.elements.map(_.size.toInt).sum == 259894)
    assert(idx.containsNamespace("Actions") && idx.containsMember("Actions", "Action"))
    assert(!idx.containsMember("Actions", "Nope") && !idx.containsNamespace("Nope"))
    assert(LibraryIndex.fromJson("[1]").isEmpty)

    // a library file and a model file
    val scalar = library / "Kernel Libraries" / "Kernel Data Type Library" / "ScalarValues.kerml"
    val model = "package ScalarValues { attribute def Real; }"
    val loaded = Loader.loadAll(FileCache.empty, ISZ(Loader.Input(scalar.toUri, scalar.read, F),
      Loader.Input("file:///models/m.sysml", model, T)), 1)
    val md = Model.create(for (l <- loaded) yield l.fileOpt.get, ISZ(F, T))
    def named(k: Int, name: Predef.String): Z = (md.fileStart(k).toInt until md.fileStart(k + 1).toInt).map(Z(_))
      .find(g => md.value(g, Feat.Element_declaredName) == Some[Value](Value.Str(String(name)))).get
    val lib = named(0, "ScalarValues")
    val real = named(0, "Real")
    assert(segs(Names.fullyQualifiedName(md, real).get) == Seq("ScalarValues", "Real"))
    assert(Names.fullyQualifiedName(md, 0).isEmpty) // the root namespace has no name
    val some = Some(idx)
    def r(): Resolver = Resolver.create(md, some, F)
    assert(r().canContainMember(lib, Names.qname(ISZ()), Some(Names.qname(ISZ("Real")))))
    assert(!r().canContainMember(lib, Names.qname(ISZ()), Some(Names.qname(ISZ("Nope")))))
    // the part already matched is skipped; no name or no index: anything
    assert(r().canContainMember(lib, Names.qname(ISZ("ScalarValues")), Some(Names.qname(ISZ("ScalarValues", "Real")))))
    assert(r().canContainMember(lib, Names.qname(ISZ()), None()))
    assert(Resolver.create(md, None(), F).canContainMember(lib, Names.qname(ISZ()), Some(Names.qname(ISZ("Nope")))))
    // a model's namespace of the same name: the index applies to its file only once the provider has loaded it (a
    // library namespace searched first)
    val mine = named(1, "ScalarValues")
    val fresh = r()
    assert(fresh.canContainMember(mine, Names.qname(ISZ()), Some(Names.qname(ISZ("Nope")))))
    assert(!fresh.canContainMember(lib, Names.qname(ISZ()), Some(Names.qname(ISZ("Nope")))))
    assert(!fresh.canContainMember(mine, Names.qname(ISZ()), Some(Names.qname(ISZ("Nope")))))
    // a quoted '$' is not the global scope symbol
    assert(Names.toQualifiedNameString(Names.parseQualifiedName("'$'::A")) == String("'$'::A"))
    assert(Names.toQualifiedNameString(Names.parseQualifiedName("$::A")) == String("$::A"))
    assert(LibraryIndex.appliesTo(scalar.toUri) && !LibraryIndex.appliesTo("file:///models/m.sysml"))
  }
}
