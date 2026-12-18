package org.sireum.hamr.sysml.kerml.model

import org.sireum._
import org.sireum.test._

/** The element file builder on its own, with made-up class and feature numbers (it knows no metamodel). */
class ElementFileBuilderTest extends TestSuite {

  // made-up numbers: classes, and features (0 and 1 containments, 2 a name, 3 a flag, 4 a reference)
  val Root = 10
  val Member = 11
  val Thing = 12
  val Wrapper = 13
  val owned = 0
  val related = 1
  val name = 2
  val flag = 3
  val target = 4

  def halts(f: => Unit): Predef.String = {
    try {
      f
      ""
    } catch {
      case t: Throwable => t.getMessage
    }
  }

  "elements are renumbered in pre-order, with their values and references, children ordered by feature" in {
    // a member and its thing are created before the root, and a wrapper after the thing it wraps
    val b = ElementFileBuilder.create("test")
    val m1 = b.newElement(Member, 10, 5)
    val t1 = b.newElement(Thing, 12, 3)
    b.attach(t1, m1, related)
    b.addValue(t1, name, Value.Str("a"), 12, 1)
    val m2 = b.newElement(Member, 20, 9)
    val t2 = b.newElement(Thing, 22, 7)
    val w = b.newElement(Wrapper, -1, -1)
    b.attach(t2, w, related) // the wrapper is created after the thing, and contains it
    b.attach(w, m2, related)
    b.addRef(t2, target, Ref.Name("a", ISZ("a")), 24, 1)
    b.addRef(t2, target, Ref.Known(t1), -1, -1)
    b.addValue(t2, name, Value.Str("b"), 22, 1)
    b.addValue(t2, flag, Value.Bool(T), -1, -1)
    b.addValue(t2, name, Value.Str("b2"), 23, 2) // a second value of the same feature keeps its order
    val root = b.newElement(Root, 0, 40)
    b.attach(m1, root, owned)
    b.attach(m2, root, owned)
    // an ownedRelationship child of a member after its ownedRelatedElement child: ordered by feature
    val c = b.newElement(Member, 18, 1)
    b.attach(c, m1, owned)
    val f = b.freeze()

    // pre-order, the root first; a member's owned child (feature 0) before its related one (feature 1)
    assert(f.size == Z(7))
    assert(f.cls == ISZ(Root, Member, Member, Thing, Member, Wrapper, Thing).map(c => conversions.Z.toS32(c)))
    assert(f.containerOf(0) == Z(-1) && f.containerOf(1) == Z(0) && f.containerOf(2) == Z(1) &&
      f.containerOf(3) == Z(1) && f.containerOf(4) == Z(0) && f.containerOf(5) == Z(4) && f.containerOf(6) == Z(5))
    assert(f.childrenOf(0, owned) == ISZ[Z](1, 4))
    assert(f.childrenOf(1, owned) == ISZ[Z](2) && f.childrenOf(1, related) == ISZ[Z](3))
    assert(f.firstChildOf(4, owned) == Z(-1) && f.firstChildOf(4, related) == Z(5))
    assert(f.containmentIndex(4).toZ == Z(1) && f.containmentIndex(3).toZ == Z(0))
    assert(f.offset(5).toZ == Z(-1) && f.offset(6).toZ == Z(22) && f.length(6).toZ == Z(7))

    // values and references move with their elements, in the order they were set
    assert(f.str(3, name) == Some(String("a")))
    assert(f.str(6, name) == Some(String("b")))
    assert(f.strs(6, name) == ISZ(String("b"), String("b2")))
    assert(f.bool(6, flag) == Some(T) && f.bool(3, flag) == None[B]())
    assert(f.valuePos(6, name) == Some((Z(22), Z(1))))
    assert(f.refsOf(6, target) == ISZ[Ref](Ref.Name("a", ISZ("a")), Ref.Known(3))) // t1 is now element 3
    assert(f.ref(3, target) == None[Ref]())
  }

  "two elements without a container are an error" in {
    val b = ElementFileBuilder.create("two roots")
    b.newElement(Root, 0, 1)
    b.newElement(Root, 1, 1)
    assert(halts(b.freeze()).contains("both have no container"))
  }

  "elements not contained in the root are an error" in {
    // two elements that contain each other, so that neither is in the root
    val b = ElementFileBuilder.create("cycle")
    b.newElement(Root, 0, 1)
    val x = b.newElement(Member, 1, 1)
    val y = b.newElement(Member, 2, 1)
    b.attach(x, y, owned)
    b.attach(y, x, owned)
    assert(halts(b.freeze()).contains("2 elements are not contained in the root"))
  }

  "attaching an element twice is an error" in {
    val b = ElementFileBuilder.create("twice")
    val r = b.newElement(Root, 0, 1)
    val x = b.newElement(Member, 1, 1)
    b.attach(x, r, owned)
    assert(halts(b.attach(x, r, owned)).contains("already has a container"))
  }

  "a discarded element is left out, with what it contains, its values and its references" in {
    val b = ElementFileBuilder.create("test")
    val root = b.newElement(Root, 0, 30)
    val m = b.newElement(Member, 2, 5)
    b.attach(m, root, owned)
    val lost = b.newElement(Member, 10, 9)
    val inLost = b.newElement(Thing, 12, 3)
    b.attach(inLost, lost, related)
    b.addValue(inLost, name, Value.Str("x"), 12, 1)
    b.addRef(lost, target, Ref.Name("y", ISZ("y")), 14, 1)
    val t = b.newElement(Thing, 20, 3)
    b.attach(t, m, related)
    b.addValue(t, name, Value.Str("a"), 20, 1)
    b.discard(lost)
    val f = b.freeze()
    assert(f.size == Z(3))
    assert(f.cls == ISZ(Root, Member, Thing).map(c => conversions.Z.toS32(c)))
    assert(f.values.elements == Seq(Value.Str("a")) && f.refs.isEmpty)
    assert(f.children.size == 2)
    assert(halts(b.discard(m)).contains("has a container"))
  }

  "an empty file freezes" in {
    val f = ElementFileBuilder.create("empty").freeze()
    assert(f.size == Z(0) && f.childStart.size == 1)
  }
}
