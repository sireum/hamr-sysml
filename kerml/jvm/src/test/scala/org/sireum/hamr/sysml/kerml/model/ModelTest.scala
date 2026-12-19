package org.sireum.hamr.sysml.kerml.model

import org.sireum._
import org.sireum.test._

/** The model of loaded files on its own, with made-up class and feature numbers. */
class ModelTest extends TestSuite {

  // made-up numbers: classes, and features (0 and 1 containments, 2 a name, 3 a reference)
  val Root = 10
  val Member = 11
  val Thing = 12
  val owned = 0
  val related = 1
  val name = 2
  val target = 3

  /** root { m { t "a" (target: Name("x"), Known(m)) } m2 } */
  def fileA(): ElementFile = {
    val b = ElementFileBuilder.create("a")
    val root = b.newElement(Root, 0, 30)
    val m = b.newElement(Member, 2, 10)
    b.attach(m, root, owned)
    val t = b.newElement(Thing, 4, 6)
    b.attach(t, m, related)
    b.addValue(t, name, Value.Str("a"), 5, 1)
    b.addRef(t, target, Ref.Name("x", ISZ("x")), 7, 1)
    b.addRef(t, target, Ref.Known(m), -1, -1)
    val m2 = b.newElement(Member, 14, 4)
    b.attach(m2, root, owned)
    return b.freeze()
  }

  /** root { m { t "b" (target: Name("y")) } } */
  def fileB(): ElementFile = {
    val b = ElementFileBuilder.create("b")
    val root = b.newElement(Root, 0, 20)
    val m = b.newElement(Member, 2, 10)
    b.attach(m, root, owned)
    val t = b.newElement(Thing, 4, 6)
    b.attach(t, m, related)
    b.addValue(t, name, Value.Str("b"), 5, 1)
    b.addRef(t, target, Ref.Name("y", ISZ("y")), 7, 1)
    return b.freeze()
  }

  "elements of several files are numbered as one" in {
    val md = Model.create(ISZ(fileA(), fileB()), ISZ(T, T))
    // a: 0 root, 1 m, 2 t, 3 m2; b: 4 root, 5 m, 6 t
    assert(md.size == Z(7) && md.loaded == Z(7))
    assert(md.fileOf(0) == Z(0) && md.fileOf(3) == Z(0) && md.fileOf(4) == Z(1) && md.fileOf(6) == Z(1))
    assert(md.classOf(4) == Z(Root) && md.classOf(6) == Z(Thing))
    assert(md.containerOf(4) == Z(-1) && md.containerOf(6) == Z(5) && md.containerOf(5) == Z(4))
    assert(md.containmentOf(6) == Z(related))
    assert(md.children(0) == ISZ[Z](1, 3) && md.childrenOf(1, related) == ISZ[Z](2) && md.childrenOf(4, owned) == ISZ[Z](5))
    assert(md.value(6, name) == Some[Value](Value.Str("b")))
    assert(md.position(6) == Some((Z(4), Z(6))))
    // references: Known targets are element numbers; each written reference has a number
    assert(md.refsOf(2, target) == ISZ[Ref](Ref.Name("x", ISZ("x")), Ref.Known(1)))
    assert(md.refNumbers(2, target) == ISZ[Z](0, 1) && md.refNumbers(6, target) == ISZ[Z](2))
    assert(md.ref(2) == Ref.Name("y", ISZ("y")) && md.ref(1) == Ref.Known(1))
  }

  "changes: children inserted at a position, values and references set, elements held outside the model" in {
    val md = Model.create(ISZ(fileA(), fileB()), ISZ(T, T))
    // a new member first among the root's owned children of file b, and one last
    val first = md.newElement(Member, 1)
    md.insertChild(4, owned, 0, first)
    val last = md.newElement(Member, 1)
    md.insertChild(4, owned, 2, last)
    assert(first == Z(7) && last == Z(8))
    assert(md.childrenOf(4, owned) == ISZ[Z](first, 5, last) && md.containerOf(first) == Z(4) && md.fileOf(first) == Z(1))
    // a related child of the new member
    val t = md.newElement(Thing, 1)
    md.insertChild(first, related, 0, t)
    assert(md.children(first) == ISZ[Z](t) && md.containmentOf(t) == Z(related))
    // values and references set
    md.setValue(6, name, Value.Str("c"))
    assert(md.value(6, name) == Some[Value](Value.Str("c")) && md.value(2, name) == Some[Value](Value.Str("a")))
    // a value cleared: none, though the file has one
    md.unsetValue(2, name)
    assert(md.value(2, name).isEmpty && md.valuesOf(2, name).isEmpty &&
      md.files(md.fileOf(2)).str(2 - md.fileStart(md.fileOf(2)), name) == Some(String("a")))
    md.setValue(2, name, Value.Str("a"))
    assert(md.value(2, name) == Some[Value](Value.Str("a")))
    md.setRefs(6, target, ISZ(Ref.Known(3)))
    assert(md.refsOf(6, target) == ISZ[Ref](Ref.Known(3)) && md.refNumbers(6, target).isEmpty)
    // the file is unchanged
    assert(md.files(1).str(2, name) == Some(String("b")))
    // an element held outside the model, with a child
    val held = md.newElement(Member, -1)
    val inHeld = md.newElement(Thing, 1)
    md.insertChild(held, related, 0, inHeld)
    assert(md.fileOf(held) == Z(-1) && md.fileOf(inHeld) == Z(-1) && md.containerOf(held) == Z(-1))
    assert(md.position(held).isEmpty)
    // added to a file later: the element and what it contains are in that file
    md.insertChild(0, owned, 0, held)
    assert(md.fileOf(held) == Z(0) && md.fileOf(inHeld) == Z(0))
  }

  "a child can be added only once" in {
    val md = Model.create(ISZ(fileA()), ISZ(T))
    val x = md.newElement(Member, 0)
    md.insertChild(0, owned, 0, x)
    val msg = try { md.insertChild(1, owned, 0, x); "" } catch { case t: Throwable => t.getMessage }
    assert(msg.contains("already has a container"))
    val msg2 = try { md.insertChild(0, owned, 0, 1); "" } catch { case t: Throwable => t.getMessage }
    assert(msg2.contains("already has a container"))
  }
}
