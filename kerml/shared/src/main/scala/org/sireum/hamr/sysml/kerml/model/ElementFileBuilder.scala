// #Sireum
package org.sireum.hamr.sysml.kerml.model

import org.sireum._
import org.sireum.S32._
import org.sireum.hamr.sysml.kerml.model.ElementFileBuilder.toS32

object ElementFileBuilder {

  def create(uri: String): ElementFileBuilder = {
    return ElementFileBuilder(uri, Buffer.create(), Buffer.create(), Buffer.create(), Buffer.create(), Buffer.create(),
      Buffer.create(), Buffer.create(), Buffer.create(), Buffer.create(), Buffer.create(), Buffer.create(), Buffer.create(),
      Buffer.create(), Buffer.create(), Buffer.create(), Buffer.create())
  }

  @strictpure def toS32(z: Z): S32 = conversions.Z.toS32(z)
}

/** Collects one file's elements as a builder makes them, in any order, and freezes them into an
  * ElementFile. Elements are numbered as they are created; an element can be created before its container
  * (as when {T.f += current} wraps the current element). freeze renumbers them in containment pre-order,
  * the root first, which is the order of the pilot's eAllContents when features are numbered as in the
  * metamodel. */
@record class ElementFileBuilder(val uri: String,
                                 val cls: Buffer[S32],
                                 val container: Buffer[S32],
                                 val containment: Buffer[S32],
                                 val offset: Buffer[S32],
                                 val length: Buffer[S32],
                                 val attachOrder: Buffer[S32],
                                 val valueElement: Buffer[S32],
                                 val valueFeature: Buffer[S32],
                                 val values: Buffer[Value],
                                 val valueOffset: Buffer[S32],
                                 val valueLength: Buffer[S32],
                                 val refElement: Buffer[S32],
                                 val refFeature: Buffer[S32],
                                 val refs: Buffer[Ref],
                                 val refOffset: Buffer[S32],
                                 val refLength: Buffer[S32]) {

  @pure def size: Z = {
    return cls.size
  }

  /** A new element of a class, with no container yet; returns its number. */
  def newElement(c: Z, off: Z, len: Z): Z = {
    val e = cls.size
    cls.append(toS32(c))
    container.append(s32"-1")
    containment.append(s32"-1")
    offset.append(toS32(off))
    length.append(toS32(len))
    return e
  }

  /** Sets an element's position, which a builder may know only when its rule ends. */
  def setPosition(e: Z, off: Z, len: Z): Unit = {
    offset.data(e) = toS32(off)
    length.data(e) = toS32(len)
  }

  @pure def classOf(e: Z): Z = {
    return cls.data(e).toZ
  }

  /** Changes the class of an element that has no values or children yet (Xtext creates an element as its
    * rule's return class, and an action may create it as a subclass instead). */
  def setClass(e: Z, c: Z): Unit = {
    cls.data(e) = toS32(c)
  }

  @pure def containerOf(e: Z): Z = {
    return container.data(e).toZ
  }

  /** Adds child as the next element of parent's containment feature. */
  def attach(child: Z, parent: Z, feature: Z): Unit = {
    if (container.data(child) != s32"-1") {
      halt(s"$uri: element $child already has a container")
    }
    if (child == parent) {
      halt(s"$uri: element $child cannot contain itself")
    }
    container.data(child) = toS32(parent)
    containment.data(child) = toS32(feature)
    attachOrder.append(toS32(child))
  }

  /** Leaves out an element that has no container, with what it contains: a builder could not attach it, and
    * has reported why. */
  def discard(e: Z): Unit = {
    if (container.data(e) != s32"-1") {
      halt(s"$uri: element $e has a container")
    }
    container.data(e) = s32"-2"
  }

  /** Whether e or one of its containers is discarded (containers followed at most size times, since
    * elements not in the root can contain each other in a cycle). */
  @pure def isDiscarded(e: Z): B = {
    var x = e
    var steps: Z = 0
    while (x >= 0 && steps <= cls.size) {
      if (container.data(x) == s32"-2") {
        return T
      }
      x = container.data(x).toZ
      steps = steps + 1
    }
    return F
  }

  /** Adds a value for a feature of e, written at (off, len) (-1 if it has no position of its own). */
  def addValue(e: Z, feature: Z, v: Value, off: Z, len: Z): Unit = {
    valueElement.append(toS32(e))
    valueFeature.append(toS32(feature))
    values.append(v)
    valueOffset.append(toS32(off))
    valueLength.append(toS32(len))
  }

  /** Adds a reference for a feature of e, written at (off, len). A Ref.Known target is an element number of
    * this builder. */
  def addRef(e: Z, feature: Z, r: Ref, off: Z, len: Z): Unit = {
    refElement.append(toS32(e))
    refFeature.append(toS32(feature))
    refs.append(r)
    refOffset.append(toS32(off))
    refLength.append(toS32(len))
  }

  /** The file, with its elements in containment pre-order, without the discarded ones. Halts if there is not
    * exactly one element with no container (discarded ones aside), or if an element is not contained, directly
    * or not, in it or in a discarded one. */
  def freeze(): ElementFile = {
    val n = cls.size

    // each element's children, by parent, in the order they were attached ...
    val start = MSZ.create(n + 1, 0)
    for (k <- 0 until attachOrder.size) {
      val p = container.data(attachOrder.data(k).toZ).toZ
      start(p + 1) = start(p + 1) + 1
    }
    // (an attached element's container is never discarded: discard requires no container, so p >= 0)
    for (p <- 1 until n + 1) {
      start(p) = start(p) + start(p - 1)
    }
    val fill = MSZ.create(n, 0)
    val kids = MSZ.create(attachOrder.size, s32"0")
    for (k <- 0 until attachOrder.size) {
      val c = attachOrder.data(k)
      val p = container.data(c.toZ).toZ
      kids(start(p) + fill(p)) = c
      fill(p) = fill(p) + 1
    }
    // ... then stably by containing feature
    for (p <- 0 until n) {
      var i = start(p) + 1
      while (i < start(p + 1)) {
        val c = kids(i)
        val f = containment.data(c.toZ)
        var j = i - 1
        while (j >= start(p) && containment.data(kids(j).toZ) > f) {
          kids(j + 1) = kids(j)
          j = j - 1
        }
        kids(j + 1) = c
        i = i + 1
      }
    }

    // the root, and the pre-order numbering from it
    var root: Z = -1
    for (e <- 0 until n) {
      if (container.data(e) == s32"-1") {
        if (root >= 0) {
          halt(s"$uri: elements $root and $e both have no container")
        }
        root = e
      }
    }
    if (n > 0 && root < 0) {
      halt(s"$uri: no element without a container")
    }
    val newOf = MSZ.create(n, -1)
    val oldOf = MSZ.create(n, 0)
    var next: Z = 0
    val stack = MSZ.create(n, 0)
    var top: Z = 0
    if (n > 0) {
      stack(0) = root
      top = 1
    }
    while (top > 0) {
      top = top - 1
      val e = stack(top)
      newOf(e) = next
      oldOf(next) = e
      next = next + 1
      var k = start(e + 1) - 1
      while (k >= start(e)) {
        stack(top) = kids(k).toZ
        top = top + 1
        k = k - 1
      }
    }
    if (next != n) {
      var missing = ISZ[Z]()
      for (e <- 0 until n if newOf(e) < 0 && !isDiscarded(e)) {
        missing = missing :+ e
      }
      if (missing.nonEmpty) {
        halt(s"$uri: ${missing.size} elements are not contained in the root: $missing")
      }
    }
    val m = next
    var nkids: Z = 0
    for (k <- 0 until attachOrder.size if newOf(attachOrder.data(k).toZ) >= 0) {
      nkids = nkids + 1
    }

    // elements, in the new order
    val ncls = MSZ.create(m, s32"0")
    val ncontainer = MSZ.create(m, s32"-1")
    val ncontainment = MSZ.create(m, s32"-1")
    val nindex = MSZ.create(m, s32"0")
    val noffset = MSZ.create(m, s32"0")
    val nlength = MSZ.create(m, s32"0")
    val nchildStart = MSZ.create(m + 1, s32"0")
    val nchildren = MSZ.create(nkids, s32"0")
    var nc: Z = 0
    for (i <- 0 until m) {
      val e = oldOf(i)
      ncls(i) = cls.data(e)
      noffset(i) = offset.data(e)
      nlength(i) = length.data(e)
      if (container.data(e) != s32"-1") {
        ncontainer(i) = toS32(newOf(container.data(e).toZ))
        ncontainment(i) = containment.data(e)
      }
      nchildStart(i) = toS32(nc)
      var k = start(e)
      var lastFeature = s32"-1"
      var index: Z = 0
      while (k < start(e + 1)) {
        val c = kids(k).toZ
        val f = containment.data(c)
        if (f != lastFeature) {
          lastFeature = f
          index = 0
        }
        nchildren(nc) = toS32(newOf(c))
        nindex(newOf(c)) = toS32(index)
        index = index + 1
        nc = nc + 1
        k = k + 1
      }
    }
    nchildStart(m) = toS32(nc)

    // values and references, grouped by element in the new order, each element's in the order they were set
    val newOfIS: ISZ[Z] = newOf.toIS
    val (valueStart, valueOrder) = group(valueElement, newOfIS, m)
    val (refStart, refOrder) = group(refElement, newOfIS, m)
    val nrefs: ISZ[Ref] = for (k <- refOrder) yield renumber(refs.data(k), newOfIS)

    return ElementFile(
      uri = uri,
      cls = ncls.toIS,
      container = ncontainer.toIS,
      containment = ncontainment.toIS,
      containmentIndex = nindex.toIS,
      offset = noffset.toIS,
      length = nlength.toIS,
      childStart = nchildStart.toIS,
      children = nchildren.toIS,
      valueStart = valueStart,
      valueFeature = for (k <- valueOrder) yield valueFeature.data(k),
      values = for (k <- valueOrder) yield values.data(k),
      valueOffset = for (k <- valueOrder) yield valueOffset.data(k),
      valueLength = for (k <- valueOrder) yield valueLength.data(k),
      refStart = refStart,
      refFeature = for (k <- refOrder) yield refFeature.data(k),
      refs = nrefs,
      refOffset = for (k <- refOrder) yield refOffset.data(k),
      refLength = for (k <- refOrder) yield refLength.data(k))
  }

  @pure def renumber(r: Ref, newOf: ISZ[Z]): Ref = {
    r match {
      case r: Ref.Known =>
        if (newOf(r.target) < 0) {
          halt(s"$uri: a reference to discarded element ${r.target}")
        }
        return Ref.Known(newOf(r.target))
      case _ => return r
    }
  }

  /** Groups entries by their element's new number, stably, leaving out those of discarded elements (no new
    * number): each element's start in the result, and the entries' old indices in their new order. */
  @pure def group(element: Buffer[S32], newOf: ISZ[Z], n: Z): (ISZ[S32], ISZ[Z]) = {
    val m = element.size
    val start = MSZ.create(n + 1, 0)
    var kept: Z = 0
    for (k <- 0 until m) {
      val e = newOf(element.data(k).toZ)
      if (e >= 0) {
        start(e + 1) = start(e + 1) + 1
        kept = kept + 1
      }
    }
    for (e <- 1 until n + 1) {
      start(e) = start(e) + start(e - 1)
    }
    val fill = MSZ.create(n, 0)
    val order = MSZ.create(kept, 0)
    for (k <- 0 until m) {
      val e = newOf(element.data(k).toZ)
      if (e >= 0) {
        order(start(e) + fill(e)) = k
        fill(e) = fill(e) + 1
      }
    }
    val startIS: ISZ[Z] = start.toIS
    val starts: ISZ[S32] = for (s <- startIS) yield conversions.Z.toS32(s)
    return (starts, order.toIS)
  }
}
