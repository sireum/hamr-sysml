// #Sireum
package org.sireum.hamr.sysml.kerml.model

import org.sireum._
import org.sireum.S32._
import org.sireum.hamr.sysml.kerml.model.ElementFileBuilder.toS32

object ElementFileEditor {

  @pure def create(file: ElementFile): ElementFileEditor = {
    val n = file.size
    return ElementFileEditor(
      file = file,
      addedCls = Buffer.create(),
      addedContainer = Buffer.create(),
      addedContainment = Buffer.create(),
      firstAdded = Buffer(MSZ.create(n, s32"-1"), n),
      lastAdded = Buffer(MSZ.create(n, s32"-1"), n),
      nextAdded = Buffer(MSZ.create(n, s32"-1"), n),
      valueHead = Buffer(MSZ.create(n, s32"-1"), n),
      valueElement = Buffer.create(),
      valueFeature = Buffer.create(),
      values = Buffer.create(),
      valueNext = Buffer.create(),
      refHead = Buffer(MSZ.create(n, s32"-1"), n),
      refElement = Buffer.create(),
      refFeature = Buffer.create(),
      refs = Buffer.create(),
      refNext = Buffer.create())
  }
}

/** Changes to a file's elements, as phase 1's post-processors make them: new elements, added as the last
  * children of an element's containment feature; values set (the latest for a feature replaces the file's, in
  * its place, with its position); references added after the file's. The file's elements keep their numbers,
  * and new ones are numbered from file.size on; toFile makes the changed file, in containment pre-order again.
  *
  * Values are set only for single-valued features. Each element keeps its changes in a list, newest first
  * (valueHead, refHead; firstAdded and lastAdded, with nextAdded, for the added children, oldest first). */
@record class ElementFileEditor(val file: ElementFile,
                                val addedCls: Buffer[S32],
                                val addedContainer: Buffer[S32],
                                val addedContainment: Buffer[S32],
                                val firstAdded: Buffer[S32],
                                val lastAdded: Buffer[S32],
                                val nextAdded: Buffer[S32],
                                val valueHead: Buffer[S32],
                                val valueElement: Buffer[S32],
                                val valueFeature: Buffer[S32],
                                val values: Buffer[Value],
                                val valueNext: Buffer[S32],
                                val refHead: Buffer[S32],
                                val refElement: Buffer[S32],
                                val refFeature: Buffer[S32],
                                val refs: Buffer[Ref],
                                val refNext: Buffer[S32]) {

  @pure def size: Z = {
    return file.size + addedCls.size
  }

  @pure def classOf(e: Z): Z = {
    val n = file.size
    return if (e < n) file.cls(e).toZ else addedCls.data(e - n).toZ
  }

  /** e's container, or -1 (the root, or a new element not yet added). */
  @pure def containerOf(e: Z): Z = {
    val n = file.size
    return if (e < n) file.container(e).toZ else addedContainer.data(e - n).toZ
  }

  /** The feature of e's container that contains e, or -1. */
  @pure def containmentOf(e: Z): Z = {
    val n = file.size
    return if (e < n) file.containment(e).toZ else addedContainment.data(e - n).toZ
  }

  /** e's children for a containment feature, in order: the file's, then those added. */
  @pure def childrenOf(e: Z, feature: Z): ISZ[Z] = {
    var r = ISZ[Z]()
    if (e < file.size) {
      r = file.childrenOf(e, feature)
    }
    var c = firstAdded.data(e).toZ
    while (c >= 0) {
      if (containmentOf(c) == feature) {
        r = r :+ c
      }
      c = nextAdded.data(c).toZ
    }
    return r
  }

  /** A new element of a class, with no container yet. */
  def newElement(c: Z): Z = {
    val e = size
    addedCls.append(toS32(c))
    addedContainer.append(s32"-1")
    addedContainment.append(s32"-1")
    firstAdded.append(s32"-1")
    lastAdded.append(s32"-1")
    nextAdded.append(s32"-1")
    valueHead.append(s32"-1")
    refHead.append(s32"-1")
    return e
  }

  /** Adds a new element as the last child of parent's containment feature. */
  def attach(child: Z, parent: Z, feature: Z): Unit = {
    val n = file.size
    if (child < n || addedContainer.data(child - n) != s32"-1") {
      halt(s"${file.uri}: element $child already has a container")
    }
    addedContainer.data(child - n) = toS32(parent)
    addedContainment.data(child - n) = toS32(feature)
    val last = lastAdded.data(parent).toZ
    if (last < 0) {
      firstAdded.data(parent) = toS32(child)
    } else {
      nextAdded.data(last) = toS32(child)
    }
    lastAdded.data(parent) = toS32(child)
  }

  /** e's value for a feature: the latest set, else the file's (single-valued features). */
  @pure def value(e: Z, feature: Z): Option[Value] = {
    val f = toS32(feature)
    var k = valueHead.data(e).toZ
    while (k >= 0) {
      if (valueFeature.data(k) == f) {
        return Some(values.data(k))
      }
      k = valueNext.data(k).toZ
    }
    return if (e < file.size) file.value(e, feature) else None()
  }

  @pure def str(e: Z, feature: Z): Option[String] = {
    value(e, feature) match {
      case Some(v: Value.Str) => return Some(v.value)
      case Some(v) => halt(s"${file.uri}: feature $feature of element $e is not a string: $v")
      case _ => return None()
    }
  }

  /** Whether the source wrote a value for e's feature (the file has one with a position). */
  @pure def isWritten(e: Z, feature: Z): B = {
    if (e >= file.size) {
      return F
    }
    val k = file.valueIndex(e, feature)
    return k >= 0 && file.valueOffset(k) >= s32"0"
  }

  /** Sets e's value for a single-valued feature. */
  def setValue(e: Z, feature: Z, v: Value): Unit = {
    val k = values.size
    valueElement.append(toS32(e))
    valueFeature.append(toS32(feature))
    values.append(v)
    valueNext.append(valueHead.data(e))
    valueHead.data(e) = toS32(k)
  }

  /** Whether e has a reference for a feature (to resolve or known). */
  @pure def hasRef(e: Z, feature: Z): B = {
    if (e < file.size && file.refIndex(e, feature) >= 0) {
      return T
    }
    val f = toS32(feature)
    var k = refHead.data(e).toZ
    while (k >= 0) {
      if (refFeature.data(k) == f) {
        return T
      }
      k = refNext.data(k).toZ
    }
    return F
  }

  /** Adds a reference for a feature of e, after those it has; a Ref.Known target is an element number of this
    * editor. */
  def addRef(e: Z, feature: Z, r: Ref): Unit = {
    val k = refs.size
    refElement.append(toS32(e))
    refFeature.append(toS32(feature))
    refs.append(r)
    refNext.append(refHead.data(e))
    refHead.data(e) = toS32(k)
  }

  /** e's children, in order: grouped by containing feature in increasing feature index, the file's first
    * in each group, then those added (as ElementFileBuilder.freeze orders them). */
  @pure def orderedChildren(e: Z): ISZ[Z] = {
    val fileKids: ISZ[Z] =
      if (e < file.size) for (k <- file.childStart(e).toZ until file.childStart(e + 1).toZ) yield file.children(k).toZ
      else ISZ()
    if (firstAdded.data(e) < s32"0") {
      return fileKids
    }
    var added = ISZ[Z]()
    var c = firstAdded.data(e).toZ
    while (c >= 0) {
      added = added :+ c
      c = nextAdded.data(c).toZ
    }
    // stably by feature: the file's children are, and the added ones follow them
    val r = MSZ.create(fileKids.size + added.size, 0)
    var k: Z = 0
    for (x <- fileKids ++ added) {
      val f = containmentOf(x)
      var j = k - 1
      while (j >= 0 && containmentOf(r(j)) > f) {
        r(j + 1) = r(j)
        j = j - 1
      }
      r(j + 1) = x
      k = k + 1
    }
    return r.toIS
  }

  /** The latest value set for e's feature, if one was set. */
  @pure def setValueOf(e: Z, feature: S32): Option[Value] = {
    var k = valueHead.data(e).toZ
    while (k >= 0) {
      if (valueFeature.data(k) == feature) {
        return Some(values.data(k))
      }
      k = valueNext.data(k).toZ
    }
    return None()
  }

  /** The changed file: the elements in containment pre-order; each element's values are the file's, each
    * replaced by the latest set for its feature (keeping its position), then those of features the file has none
    * for (no position), in the order first set; its references are the file's, then those added. Halts if a new
    * element was not attached. */
  def toFile(): ElementFile = {
    val n = file.size
    val m = size
    if (m == n && values.size == 0 && refs.size == 0) {
      return file
    }
    // the pre-order, from the root (the file's element 0; an empty file has none, so no new element is attached)
    val newOf = MSZ.create(m, -1)
    val oldOf = MSZ.create(m, 0)
    val stack = MSZ.create(m, 0)
    var top: Z = if (n > 0) 1 else 0
    var next: Z = 0
    while (top > 0) {
      top = top - 1
      val e = stack(top)
      newOf(e) = next
      oldOf(next) = e
      next = next + 1
      if (firstAdded.data(e) < s32"0" && e < n) {
        var k = file.childStart(e + 1).toZ - 1
        while (k >= file.childStart(e).toZ) {
          stack(top) = file.children(k).toZ
          top = top + 1
          k = k - 1
        }
      } else {
        val kids = orderedChildren(e)
        var k = kids.size - 1
        while (k >= 0) {
          stack(top) = kids(k)
          top = top + 1
          k = k - 1
        }
      }
    }
    if (next != m) {
      halt(s"${file.uri}: ${m - next} new elements were not attached")
    }

    val ncls = MSZ.create(m, s32"0")
    val ncontainer = MSZ.create(m, s32"-1")
    val ncontainment = MSZ.create(m, s32"-1")
    val nindex = MSZ.create(m, s32"0")
    val noffset = MSZ.create(m, s32"-1")
    val nlength = MSZ.create(m, s32"-1")
    val nchildStart = MSZ.create(m + 1, s32"0")
    val nchildren = MSZ.create(if (m > 0) m - 1 else 0, s32"0")
    val valueStart = MSZ.create(m + 1, s32"0")
    val vFeature = Buffer.createWithCapacity[S32](file.values.size + values.size, s32"0")
    val vValue = Buffer.createWithCapacity[Value](file.values.size + values.size, Value.Bool(F))
    val vOffset = Buffer.createWithCapacity[S32](file.values.size + values.size, s32"0")
    val vLength = Buffer.createWithCapacity[S32](file.values.size + values.size, s32"0")
    val refStart = MSZ.create(m + 1, s32"0")
    val rFeature = Buffer.createWithCapacity[S32](file.refs.size + refs.size, s32"0")
    val rRef = Buffer.createWithCapacity[Ref](file.refs.size + refs.size, Ref.Known(0))
    val rOffset = Buffer.createWithCapacity[S32](file.refs.size + refs.size, s32"0")
    val rLength = Buffer.createWithCapacity[S32](file.refs.size + refs.size, s32"0")
    var nc: Z = 0
    var i: Z = 0
    while (i < m) {
      val e = oldOf(i)
      ncls(i) = toS32(classOf(e))
      val p = containerOf(e)
      if (p >= 0) {
        ncontainer(i) = toS32(newOf(p))
        ncontainment(i) = toS32(containmentOf(e))
      }
      if (e < n) {
        noffset(i) = file.offset(e)
        nlength(i) = file.length(e)
      }
      // children
      nchildStart(i) = toS32(nc)
      val kids: ISZ[Z] =
        if (firstAdded.data(e) < s32"0" && e < n) ISZ() else orderedChildren(e) // none: the file's, read below
      val nk: Z = if (kids.isEmpty && e < n) file.childStart(e + 1).toZ - file.childStart(e).toZ else kids.size
      var lastFeature: Z = -1
      var index: Z = 0
      var k: Z = 0
      while (k < nk) {
        val c: Z = if (kids.isEmpty) file.children(file.childStart(e).toZ + k).toZ else kids(k)
        val f = containmentOf(c)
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
      // values
      valueStart(i) = toS32(vFeature.size)
      val changed = valueHead.data(e) >= s32"0"
      if (e < n) {
        var j = file.valueStart(e).toZ
        val end = file.valueStart(e + 1).toZ
        while (j < end) {
          val f = file.valueFeature(j)
          vFeature.append(f)
          vValue.append(if (changed) setValueOf(e, f).getOrElse(file.values(j)) else file.values(j))
          vOffset.append(file.valueOffset(j))
          vLength.append(file.valueLength(j))
          j = j + 1
        }
      }
      if (changed) {
        var entries = ISZ[Z]() // oldest first
        var x0 = valueHead.data(e).toZ
        while (x0 >= 0) {
          entries = x0 +: entries
          x0 = valueNext.data(x0).toZ
        }
        var done = ISZ[S32]()
        for (x <- entries) {
          val f = valueFeature.data(x)
          if (!ops.ISZOps(done).contains(f) && (e >= n || file.valueIndex(e, f.toZ) < 0)) {
            done = done :+ f
            vFeature.append(f)
            vValue.append(setValueOf(e, f).get)
            vOffset.append(s32"-1")
            vLength.append(s32"-1")
          }
        }
      }
      // references
      refStart(i) = toS32(rFeature.size)
      if (e < n) {
        var j = file.refStart(e).toZ
        val end = file.refStart(e + 1).toZ
        while (j < end) {
          rFeature.append(file.refFeature(j))
          rRef.append(renumber(file.refs(j), newOf))
          rOffset.append(file.refOffset(j))
          rLength.append(file.refLength(j))
          j = j + 1
        }
      }
      if (refHead.data(e) >= s32"0") {
        var entries = ISZ[Z]() // oldest first
        var x0 = refHead.data(e).toZ
        while (x0 >= 0) {
          entries = x0 +: entries
          x0 = refNext.data(x0).toZ
        }
        for (x <- entries) {
          rFeature.append(refFeature.data(x))
          rRef.append(renumber(refs.data(x), newOf))
          rOffset.append(s32"-1")
          rLength.append(s32"-1")
        }
      }
      i = i + 1
    }
    nchildStart(m) = toS32(nc)
    valueStart(m) = toS32(vFeature.size)
    refStart(m) = toS32(rFeature.size)
    return ElementFile(
      uri = file.uri,
      cls = ncls.toIS,
      container = ncontainer.toIS,
      containment = ncontainment.toIS,
      containmentIndex = nindex.toIS,
      offset = noffset.toIS,
      length = nlength.toIS,
      childStart = nchildStart.toIS,
      children = nchildren.toIS,
      valueStart = valueStart.toIS,
      valueFeature = vFeature.toIS,
      values = vValue.toIS,
      valueOffset = vOffset.toIS,
      valueLength = vLength.toIS,
      refStart = refStart.toIS,
      refFeature = rFeature.toIS,
      refs = rRef.toIS,
      refOffset = rOffset.toIS,
      refLength = rLength.toIS)
  }

  @pure def renumber(r: Ref, newOf: MSZ[Z]): Ref = {
    r match {
      case r: Ref.Known => return Ref.Known(newOf(r.target))
      case _ => return r
    }
  }
}
