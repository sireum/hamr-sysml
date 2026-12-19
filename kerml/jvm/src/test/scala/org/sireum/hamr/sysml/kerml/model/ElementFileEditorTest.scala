package org.sireum.hamr.sysml.kerml.model

import org.sireum._
import org.sireum.test._

/** The element file editor on its own, with made-up class and feature numbers. */
class ElementFileEditorTest extends TestSuite {

  // made-up numbers: classes, and features (0 and 1 containments, 2 a name, 3 a flag, 4 a reference)
  val Root = 10
  val Member = 11
  val Thing = 12
  val owned = 0
  val related = 1
  val name = 2
  val flag = 3
  val target = 4

  /** root { m { t "a" (written), flag (not written) } m2 } */
  def file(): ElementFile = {
    val b = ElementFileBuilder.create("test")
    val root = b.newElement(Root, 0, 30)
    val m = b.newElement(Member, 2, 10)
    b.attach(m, root, owned)
    val t = b.newElement(Thing, 4, 6)
    b.attach(t, m, related)
    b.addValue(t, name, Value.Str("a"), 5, 1)
    b.addValue(t, flag, Value.Bool(F), -1, -1)
    b.addRef(t, target, Ref.Name("m2", ISZ("m2")), 7, 2)
    val m2 = b.newElement(Member, 14, 4)
    b.attach(m2, root, owned)
    return b.freeze()
  }

  "values set replace the file's in place; new elements go after the file's children; references after" in {
    val f = file()
    assert(f.cls == ISZ(Root, Member, Thing, Member).map(c => conversions.Z.toS32(c)))
    val ed = ElementFileEditor.create(f)
    val (root, m, t, m2) = (Z(0), Z(1), Z(2), Z(3))

    // reading through the editor
    assert(ed.str(t, name) == Some(String("a")))
    assert(ed.isWritten(t, name) && !ed.isWritten(t, flag) && !ed.isWritten(t, target))
    assert(ed.hasRef(t, target) && !ed.hasRef(m, target))
    assert(ed.childrenOf(root, owned) == ISZ[Z](m, m2) && ed.childrenOf(m, related) == ISZ[Z](t))

    // changes
    ed.setValue(t, name, Value.Str("b"))
    ed.setValue(t, name, Value.Str("c")) // the latest wins
    ed.setValue(t, flag, Value.Bool(T))
    val x = ed.newElement(Thing)
    val y = ed.newElement(Member)
    assert(x == Z(4) && y == Z(5) && ed.size == Z(6))
    ed.attach(x, y, related)
    ed.attach(y, root, owned)
    ed.setValue(x, name, Value.Str("new"))
    ed.addRef(m, target, Ref.Known(x))
    ed.addRef(t, target, Ref.Known(m2))
    assert(ed.str(t, name) == Some(String("c")) && ed.value(t, flag) == Some[Value](Value.Bool(T)))
    assert(ed.childrenOf(root, owned) == ISZ[Z](m, m2, y) && ed.containerOf(x) == y && ed.containmentOf(x) == Z(related))
    assert(ed.hasRef(m, target) && !ed.isWritten(x, name))

    // the changed file, in pre-order: root, m, t, m2, y, x
    val g = ed.toFile()
    assert(g.cls == ISZ(Root, Member, Thing, Member, Member, Thing).map(c => conversions.Z.toS32(c)))
    assert(g.childrenOf(0, owned) == ISZ[Z](1, 3, 4) && g.childrenOf(4, related) == ISZ[Z](5))
    assert(g.offset(4).toZ == Z(-1) && g.offset(5).toZ == Z(-1) && g.offset(2).toZ == Z(4))
    // t's name replaced where it was, with its position; the flag replaced
    assert(g.str(2, name) == Some(String("c")) && g.valuePos(2, name) == Some((Z(5), Z(1))))
    assert(g.bool(2, flag) == Some(T) && g.valuePos(2, flag) == Some((Z(-1), Z(-1))))
    assert(g.values.size == 3 && g.str(5, name) == Some(String("new")))
    // references: the file's first; known targets renumbered (x is now 5)
    assert(g.refsOf(2, target) == ISZ[Ref](Ref.Name("m2", ISZ("m2")), Ref.Known(3)))
    assert(g.refsOf(1, target) == ISZ[Ref](Ref.Known(5)))
  }

  "only new elements can be attached" in {
    val ed = ElementFileEditor.create(file())
    val msg = try { ed.attach(1, 0, owned); "" } catch { case t: Throwable => t.getMessage }
    assert(msg.contains("already has a container"))
    val x = ed.newElement(Thing)
    ed.attach(x, 0, owned)
    val msg2 = try { ed.attach(x, 1, owned); "" } catch { case t: Throwable => t.getMessage }
    assert(msg2.contains("already has a container"))
  }

  "new elements left unattached are an error, in an empty file too" in {
    val ed = ElementFileEditor.create(file())
    ed.newElement(Thing)
    val msg = try { ed.toFile(); "" } catch { case t: Throwable => t.getMessage }
    assert(msg.contains("1 new elements were not attached"))
    val empty = ElementFileEditor.create(ElementFileBuilder.create("empty").freeze())
    empty.newElement(Thing)
    val msg2 = try { empty.toFile(); "" } catch { case t: Throwable => t.getMessage }
    assert(msg2.contains("1 new elements were not attached"))
  }

  "a file without changes comes back the same" in {
    val f = file()
    assert(ElementFileEditor.create(f).toFile() == f)
  }
}
