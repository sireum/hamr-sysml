// #Sireum
package org.sireum.hamr.sysml.kerml.model

import org.sireum._
import org.sireum.S32._

object Prepared {

  /** The tables of files, in order, numbered from element 0 and reference 0 (file k's element i is element
    * fileStart(k) + i; its reference j, reference refStart(k) + j); file k is file firstFile + k of the models they
    * are used in. Each element's first value for each of columnFeatures is put in a column (columns). */
  @pure def create(files: ISZ[ElementFile], isSysML: ISZ[B], firstFile: Z, columnFeatures: ISZ[Z]): Prepared = {
    val starts = MSZ.create[Z](files.size + 1, 0)
    val refStarts = MSZ.create[Z](files.size + 1, 0)
    for (k <- files.indices) {
      starts(k + 1) = starts(k) + files(k).size
      refStarts(k + 1) = refStarts(k) + files(k).refs.size
    }
    val total = starts(files.size)
    val refTotal = refStarts(files.size)
    // one Num per file and per class, shared by the elements' entries (reading them allocates nothing)
    var maxCls: Z = -1
    for (f <- files; c <- f.cls) {
      val cz = conversions.S32.toZ(c)
      if (cz > maxCls) {
        maxCls = cz
      }
    }
    val classNumbers: ISZ[Num] = for (c <- 0 to maxCls) yield Num(c)
    val fileNumbers: ISZ[Num] = for (k <- files.indices) yield Num(firstFile + k)
    val zero = Num(0)
    val fileOfElement = MSZ.create[Num](total, zero)
    val clsOfElement = MSZ.create[Num](total, zero)
    val owner = MSZ.create(refTotal, s32"0")
    val feature = MSZ.create(refTotal, s32"0")
    for (k <- files.indices) {
      val kk = fileNumbers(k)
      val f = files(k)
      val start = starts(k)
      val refStart = refStarts(k)
      var i: Z = 0
      while (i < f.size) {
        fileOfElement(start + i) = kk
        clsOfElement(start + i) = classNumbers(conversions.S32.toZ(f.cls(i)))
        val g = conversions.Z.toS32(start + i)
        var j = conversions.S32.toZ(f.refStart(i))
        val end = conversions.S32.toZ(f.refStart(i + 1))
        while (j < end) {
          owner(refStart + j) = g
          feature(refStart + j) = f.refFeature(j)
          j = j + 1
        }
        i = i + 1
      }
    }
    // the columns, and by feature number its column (-1: none)
    var maxColumnFeature: Z = -1
    for (cf <- columnFeatures if cf > maxColumnFeature) {
      maxColumnFeature = cf
    }
    val noColumn = Num(-1)
    val featureColumn = MSZ.create[Num](maxColumnFeature + 1, noColumn)
    for (c <- columnFeatures.indices) {
      featureColumn(columnFeatures(c)) = Num(c)
    }
    // one pass over the values, each element's first value for a column's feature (as ElementFile.value)
    val cols = MSZ.create[MSZ[Option[Value]]](columnFeatures.size, MSZ())
    for (c <- columnFeatures.indices) {
      cols(c) = MSZ.create[Option[Value]](total, None())
    }
    var g: Z = 0
    for (f <- files) {
      var i: Z = 0
      while (i < f.size) {
        var k = conversions.S32.toZ(f.valueStart(i))
        val end = conversions.S32.toZ(f.valueStart(i + 1))
        while (k < end) {
          val fv = conversions.S32.toZ(f.valueFeature(k))
          if (fv <= maxColumnFeature) {
            val c = featureColumn(fv).value
            if (c >= 0 && cols(c)(g).isEmpty) {
              cols(c)(g) = Some(f.values(k))
            }
          }
          k = k + 1
        }
        g = g + 1
        i = i + 1
      }
    }
    val columns: ISZ[ISZ[Option[Value]]] = for (c <- columnFeatures.indices) yield cols(c).toIS
    return Prepared(files = files, isSysML = isSysML, fileStart = starts.toIS, refStart = refStarts.toIS,
      elements = total, refs = refTotal, elementFile = fileOfElement.toIS, elementCls = clsOfElement.toIS,
      refOwner = owner.toIS, refFeature = feature.toIS, columnFeatures = columnFeatures,
      featureColumn = featureColumn.toIS, columns = columns)
  }

  /** The tables of no files. */
  @strictpure def empty: Prepared = Prepared(files = ISZ(), isSysML = ISZ(), fileStart = ISZ(0), refStart = ISZ(0),
    elements = 0, refs = 0, elementFile = ISZ(), elementCls = ISZ(), refOwner = ISZ(), refFeature = ISZ(),
    columnFeatures = ISZ(), featureColumn = ISZ(), columns = ISZ())
}

/** The tables, by element and by reference number, of a sequence of loaded files (elements and refs of them):
  * each element's file (its number in the models they are used in, from firstFile on: Prepared.create) and class
  * (one Num per file and per class, so that reading them allocates nothing), its first value for each of
  * columnFeatures (columns(c)(i) for element i and feature columnFeatures(c), whose column featureColumn gives: -1
  * if none; the features read most, which are then read without scanning the element's values),
  * each reference's owner (an element number) and feature, numbered from 0 as files' elements are (fileStart) and
  * references (refStart). They depend on the files alone, which never change: prepared once, they are shared by
  * every model whose files begin with these (Model.createAfter; the library's, the same in every set), which then
  * computes tables only for its own files. */
@datatype class Prepared(val files: ISZ[ElementFile],
                         val isSysML: ISZ[B],
                         val fileStart: ISZ[Z],
                         val refStart: ISZ[Z],
                         val elements: Z,
                         val refs: Z,
                         val elementFile: ISZ[Num],
                         val elementCls: ISZ[Num],
                         val refOwner: ISZ[S32],
                         val refFeature: ISZ[S32],
                         val columnFeatures: ISZ[Z],
                         val featureColumn: ISZ[Num],
                         val columns: ISZ[ISZ[Option[Value]]])

object Model {

  /** The model of loaded files, in the order given (the library's first), each SysML or not (KerML), as it was
    * loaded: file k's element i is element fileStart(k) + i. */
  @pure def create(files: ISZ[ElementFile], isSysML: ISZ[B]): Model = {
    return createAfter(Prepared.empty, files, isSysML)
  }

  // (Loops that return from their body are while loops here: a return from a for loop's body is an exception on
  // the JVM, which a hot read cannot afford.)

  /** The model of the files lib was prepared from (first) and then of files, in the order given, each SysML or not
    * (KerML), as it was loaded: file k's element i is element fileStart(k) + i. Tables are computed for files alone
    * (lib's are shared), with lib's column features. */
  @pure def createAfter(lib: Prepared, files: ISZ[ElementFile], isSysML: ISZ[B]): Model = {
    val own = Prepared.create(files = files, isSysML = isSysML, firstFile = lib.files.size,
      columnFeatures = lib.columnFeatures)
    val starts: ISZ[Z] = lib.fileStart ++ (for (k <- 1 until own.fileStart.size) yield lib.elements + own.fileStart(k))
    val refStarts: ISZ[Z] = lib.refStart ++ (for (k <- 1 until own.refStart.size) yield lib.refs + own.refStart(k))
    val total = lib.elements + own.elements
    val allFiles = lib.files ++ files
    return Model(
      files = allFiles,
      // (++ on an empty B sequence fails: its boxer is not B's)
      isSysML = if (lib.isSysML.isEmpty) isSysML else lib.isSysML ++ isSysML,
      fileStart = starts,
      refStart = refStarts,
      loaded = total,
      lib = lib,
      own = own,
      newCls = Buffer.create(),
      newContainer = Buffer.create(),
      newContainment = Buffer.create(),
      newFile = Buffer.create(),
      libValueEdited = Buffer.create(),
      edited = Buffer(MSZ.create(total, F), total),
      childEdits = IdMap.create(total),
      valueEdits = IdMap.create(total),
      refEdits = IdMap.create(total),
      childCache = DenseIdMap.create(total),
      stamps = Buffer(MSZ.create(total, 0), total),
      changes = MSZ.create(allFiles.size, 0))
  }
}

/** The elements of a set of loaded files, numbered as one, and the changes made to them after loading.
  *
  * Element g < loaded is element g - fileStart(k) of file k; its file and class, and each reference's owner and
  * feature, are in the tables of lib (the files it was prepared from, first, which other models may share) and own
  * (the others, numbered from 0 there). Elements created later (by resolution) are numbered
  * from loaded on, in the order created, and belong to a file (contained in it) or to none (held outside the
  * model, as the pilot's adapters hold implied elements). Changes to elements (a child inserted, a value set or
  * cleared, the references of a feature set) are kept here, by element (IdMap), beside the files, which never change; every accessor reads through
  * them. edited(g) says whether g has any change, so that an unchanged element costs no lookup. childCache (a
  * DenseIdMap, read most) keeps
  * the children read by feature (childrenOf) and lists computed from them (childDerived), until a child is
  * inserted. libValueEdited lists the elements of lib's files whose values were set or cleared (so that what was
  * computed from lib's files alone can be checked).
  *
  * stamps(g) counts the changes that what a caller computes from g, its children and their references, and keeps
  * by g, depends on: a child inserted into g, g inserted into a parent, the references of g or of a child of g set
  * (to anything), and what the caller says changed (touch). A value kept with g's stamp is current while the stamp
  * is the same.
  *
  * changes(k) counts the changes to file k's contents: a child added to an element in the file, or a value or the
  * references of a feature of one set to something else. An element is in a file once it is contained in one of
  * its loaded elements (a created element held outside the model, or not yet added, is in none). This is what
  * Xtext's resource cache (OnChangeEvictingCache) watches: any such change evicts the cache, and with it the
  * resource's unresolvable proxies; setting an equal value (EMF's touch) does not.
  *
  * A reference written in a file is identified by its reference number: refStart(k) plus its index in file k's
  * refs. A reference set by a change has none. A Ref.Known read through the model has an element number, not a
  * file index. */
@record class Model(val files: ISZ[ElementFile],
                    val isSysML: ISZ[B],
                    val fileStart: ISZ[Z],
                    val refStart: ISZ[Z],
                    val loaded: Z,
                    val lib: Prepared,
                    val own: Prepared,
                    val newCls: Buffer[Z],
                    val newContainer: Buffer[Z],
                    val newContainment: Buffer[Z],
                    val newFile: Buffer[Z],
                    val libValueEdited: Buffer[Z],
                    val edited: Buffer[B],
                    val childEdits: IdMap[ISZ[Z]],
                    val valueEdits: IdMap[ISZ[(Z, Option[Value])]],
                    val refEdits: IdMap[ISZ[(Z, ISZ[Ref])]],
                    val childCache: DenseIdMap[ISZ[(Z, ISZ[Z])]],
                    val stamps: Buffer[Z],
                    val changes: MSZ[Z]) {

  @pure def size: Z = {
    return loaded + newCls.size
  }

  /** The file of a loaded element (lib's or own's tables), or of a created one (-1 if it is held outside the
    * model). */
  @pure def fileOf(g: Z): Z = {
    if (g >= loaded) {
      return newFile.data(g - loaded)
    }
    val n = lib.elements
    return if (g < n) lib.elementFile(g).value else own.elementFile(g - n).value
  }

  /** The element number of file k's element i. */
  @strictpure def element(k: Z, i: Z): Z = fileStart(k) + i

  @pure def classOf(g: Z): Z = {
    if (g >= loaded) {
      return newCls.data(g - loaded)
    }
    val n = lib.elements
    return if (g < n) lib.elementCls(g).value else own.elementCls(g - n).value
  }

  /** The number of references written in the files. */
  @strictpure def refCount: Z = lib.refs + own.refs

  /** The element holding the reference with a reference number. */
  @pure def refOwnerOf(n: Z): Z = {
    val m = lib.refs
    return if (n < m) conversions.S32.toZ(lib.refOwner(n)) else lib.elements + conversions.S32.toZ(own.refOwner(n - m))
  }

  /** The feature of the reference with a reference number. */
  @pure def refFeatureOf(n: Z): Z = {
    val m = lib.refs
    return if (n < m) conversions.S32.toZ(lib.refFeature(n)) else conversions.S32.toZ(own.refFeature(n - m))
  }

  /** g's container, or -1 (a file's root; an element created and not added to anything). */
  @pure def containerOf(g: Z): Z = {
    if (g >= loaded) {
      return newContainer.data(g - loaded)
    }
    val k = fileOf(g)
    val c = conversions.S32.toZ(files(k).container(g - fileStart(k)))
    return if (c < 0) -1 else fileStart(k) + c
  }

  /** The feature of g's container that contains g, or -1. */
  @pure def containmentOf(g: Z): Z = {
    if (g >= loaded) {
      return newContainment.data(g - loaded)
    }
    val k = fileOf(g)
    return conversions.S32.toZ(files(k).containment(g - fileStart(k)))
  }

  /** g's children, all features, in order (grouped by feature). */
  @pure def children(g: Z): ISZ[Z] = {
    if (edited.data(g)) {
      childEdits.get(g) match {
        case Some(cs) => return cs
        case _ =>
      }
    }
    if (g >= loaded) {
      return ISZ()
    }
    val k = fileOf(g)
    val f = files(k)
    val i = g - fileStart(k)
    val start = fileStart(k)
    return for (j <- conversions.S32.toZ(f.childStart(i)) until conversions.S32.toZ(f.childStart(i + 1))) yield
      start + conversions.S32.toZ(f.children(j))
  }

  /** g's children for a containment feature, in order: kept in childCache until a child is inserted into g. */
  def childrenOf(g: Z, feature: Z): ISZ[Z] = {
    val cached: ISZ[(Z, ISZ[Z])] = childCache.get(g) match {
      case Some(es) =>
        // (a while loop: a return from a for loop's body is an exception on the JVM)
        var i: Z = 0
        while (i < es.size) {
          if (es(i)._1 == feature) {
            return es(i)._2
          }
          i = i + 1
        }
        es
      case _ => ISZ()
    }
    val cs = computeChildrenOf(g, feature)
    childCache.put(g, cached :+ ((feature, cs)))
    return cs
  }

  /** A list computed from g's children alone (and their classes, which never change), cached by the caller under a
    * negative key (non-negative keys are childrenOf's features); kept in childCache until a child is inserted into
    * g. */
  @pure def childDerived(g: Z, key: Z): Option[ISZ[Z]] = {
    childCache.get(g) match {
      case Some(es) =>
        var i: Z = 0
        while (i < es.size) {
          if (es(i)._1 == key) {
            return Some(es(i)._2)
          }
          i = i + 1
        }
      case _ =>
    }
    return None()
  }

  /** Caches a list computed from g's children alone under a negative key (childDerived). */
  def putChildDerived(g: Z, key: Z, xs: ISZ[Z]): Unit = {
    if (key >= 0) {
      halt(s"childDerived key $key is not negative")
    }
    val cached: ISZ[(Z, ISZ[Z])] = childCache.get(g) match {
      case Some(es) => es
      case _ => ISZ()
    }
    childCache.put(g, cached :+ ((key, xs)))
  }

  /** g's children for a containment feature, in order, computed. */
  @pure def computeChildrenOf(g: Z, feature: Z): ISZ[Z] = {
    if (!edited.data(g) && g < loaded) {
      val k = fileOf(g)
      val start = fileStart(k)
      val f = files(k)
      val (lo, hi) = f.childRange(g - start, feature)
      return for (j <- lo until hi) yield start + conversions.S32.toZ(f.children(j))
    }
    return for (c <- children(g) if containmentOf(c) == feature) yield c
  }

  /** The column of a feature's first values in lib's and own's tables (Prepared.columns), or -1. */
  @pure def columnOf(feature: Z): Z = {
    val fc = lib.featureColumn
    return if (feature >= 0 && feature < fc.size) fc(feature).value else -1
  }

  /** g's value for a single-valued feature: the one set (none if cleared), else the file's (its first; from the
    * feature's column if it has one). */
  @pure def value(g: Z, feature: Z): Option[Value] = {
    if (edited.data(g)) {
      valueEdits.get(g) match {
        case Some(vs) =>
          var i: Z = 0
          while (i < vs.size) {
            if (vs(i)._1 == feature) {
              return vs(i)._2
            }
            i = i + 1
          }
        case _ =>
      }
    }
    if (g >= loaded) {
      return None()
    }
    val c = columnOf(feature)
    if (c >= 0) {
      val n = lib.elements
      return if (g < n) lib.columns(c)(g) else own.columns(c)(g - n)
    }
    val k = fileOf(g)
    return files(k).value(g - fileStart(k), feature)
  }

  /** g's values for a feature, in order (one set, or none if cleared, replaces the file's). */
  @pure def valuesOf(g: Z, feature: Z): ISZ[Value] = {
    if (edited.data(g)) {
      valueEdits.get(g) match {
        case Some(vs) =>
          var i: Z = 0
          while (i < vs.size) {
            if (vs(i)._1 == feature) {
              vs(i)._2 match {
                case Some(x) => return ISZ(x)
                case _ => return ISZ()
              }
            }
            i = i + 1
          }
        case _ =>
      }
    }
    if (g >= loaded) {
      return ISZ()
    }
    val k = fileOf(g)
    return files(k).valuesOf(g - fileStart(k), feature)
  }

  /** g's references for a feature, in order: those set, else the file's (a Ref.Known with an element number). */
  @pure def refsOf(g: Z, feature: Z): ISZ[Ref] = {
    if (edited.data(g)) {
      refEdits.get(g) match {
        case Some(rs) =>
          var i: Z = 0
          while (i < rs.size) {
            if (rs(i)._1 == feature) {
              return rs(i)._2
            }
            i = i + 1
          }
        case _ =>
      }
    }
    if (g >= loaded) {
      return ISZ()
    }
    val k = fileOf(g)
    val start = fileStart(k)
    return for (r <- files(k).refsOf(g - start, feature)) yield global(r, start)
  }

  /** Whether g's references for a feature were set. */
  @pure def isRefEdited(g: Z, feature: Z): B = {
    if (!edited.data(g)) {
      return F
    }
    refEdits.get(g) match {
      case Some(rs) => return ops.ISZOps(rs).exists((x: (Z, ISZ[Ref])) => x._1 == feature)
      case _ => return F
    }
  }

  /** The reference numbers of g's references for a feature written in its file, in order; empty if they were set
    * since (they then have none). */
  @pure def refNumbers(g: Z, feature: Z): ISZ[Z] = {
    if (g >= loaded) {
      return ISZ()
    }
    if (edited.data(g)) {
      refEdits.get(g) match {
        case Some(rs) =>
          var i: Z = 0
          while (i < rs.size) {
            if (rs(i)._1 == feature) {
              return ISZ()
            }
            i = i + 1
          }
        case _ =>
      }
    }
    val k = fileOf(g)
    val f = files(k)
    val i = g - fileStart(k)
    val s = conversions.Z.toS32(feature)
    return for (j <- conversions.S32.toZ(f.refStart(i)) until conversions.S32.toZ(f.refStart(i + 1))
                if f.refFeature(j) == s) yield refStart(k) + j
  }

  /** The reference with a reference number, as written (a Ref.Known with an element number). */
  @pure def ref(n: Z): Ref = {
    val k = refFileOf(n)
    return global(files(k).refs(n - refStart(k)), fileStart(k))
  }

  /** The file whose elements hold the reference with a reference number (by binary search). */
  @pure def refFileOf(n: Z): Z = {
    var lo: Z = 0
    var hi: Z = files.size - 1
    while (lo < hi) {
      val mid = (lo + hi + 1) / 2
      if (refStart(mid) <= n) {
        lo = mid
      } else {
        hi = mid - 1
      }
    }
    return lo
  }

  /** Whether g is in a file: loaded, or created and contained, through created elements, in a loaded one. */
  @pure def isInFile(g: Z): B = {
    var e = g
    while (e >= loaded) {
      e = newContainer.data(e - loaded)
      if (e < 0) {
        return F
      }
    }
    return T
  }

  /** g's stamp (stamps). */
  @pure def stampOf(g: Z): Z = {
    return stamps.data(g)
  }

  /** Counts a change to what is kept by g's stamp (stamps), which the caller made. */
  def touch(g: Z): Unit = {
    stamps.data(g) = stamps.data(g) + 1
  }

  /** Counts a change to g (changes) if g is in a file. */
  def changed(g: Z): Unit = {
    if (isInFile(g)) {
      val k = fileOf(g)
      changes(k) = changes(k) + 1
    }
  }

  @pure def global(r: Ref, start: Z): Ref = {
    r match {
      case r: Ref.Known => return Ref.Known(start + r.target)
      case _ => return r
    }
  }

  /** g's position in its file, as (offset, length), if it has one (created elements have none). */
  @pure def position(g: Z): Option[(Z, Z)] = {
    if (g >= loaded) {
      return None()
    }
    val k = fileOf(g)
    val i = g - fileStart(k)
    val off = conversions.S32.toZ(files(k).offset(i))
    return if (off < 0) None() else Some((off, conversions.S32.toZ(files(k).length(i))))
  }

  // ---------------------------------------------------------------- changes

  /** A new element of a class, belonging to file k (-1: held outside the model), with no container yet. */
  def newElement(c: Z, k: Z): Z = {
    val g = size
    newCls.append(c)
    newContainer.append(-1)
    newContainment.append(-1)
    newFile.append(k)
    edited.append(F)
    stamps.append(0)
    return g
  }

  /** Adds a created element as a child of parent for a containment feature, at index position among parent's
    * children for that feature (position = the number of them: last); a change to both stamps. */
  def insertChild(parent: Z, feature: Z, position: Z, child: Z): Unit = {
    if (child < loaded || newContainer.data(child - loaded) >= 0) {
      halt(s"element $child already has a container")
    }
    newContainer.data(child - loaded) = parent
    newContainment.data(child - loaded) = feature
    // in the parent's file, or held outside the model with it: the child and what was added to it before
    setFile(child, fileOf(parent))
    // the children, grouped by feature: the new one goes before the position-th child of its feature, or after the
    // last child of its feature and of the features before it
    val cs = children(parent)
    var r = ISZ[Z]()
    var seen: Z = 0
    var placed = F
    for (c <- cs) {
      val f = containmentOf(c)
      if (!placed && (f > feature || (f == feature && seen == position))) {
        r = r :+ child
        placed = T
      }
      if (f == feature) {
        seen = seen + 1
      }
      r = r :+ c
    }
    if (!placed) {
      r = r :+ child
    }
    childEdits.put(parent, r)
    childCache.remove(parent)
    edited.data(parent) = T
    touch(parent)
    touch(child)
    changed(parent)
  }

  /** Sets the file of a created element and of the created elements in it. */
  def setFile(g: Z, k: Z): Unit = {
    newFile.data(g - loaded) = k
    for (c <- children(g) if c >= loaded) {
      setFile(c, k)
    }
  }

  /** Sets g's value for a single-valued feature. */
  def setValue(g: Z, feature: Z, v: Value): Unit = {
    editValue(g, feature, Some(v))
  }

  /** Clears g's value for a feature (as setting an EMF attribute to null whose default is null). */
  def unsetValue(g: Z, feature: Z): Unit = {
    editValue(g, feature, None())
  }

  /** Whether g's value for a feature was set or cleared. */
  @pure def isValueEdited(g: Z, feature: Z): B = {
    valueEdits.get(g) match {
      case Some(vs) => return ops.ISZOps(vs).exists((x: (Z, Option[Value])) => x._1 == feature)
      case _ => return F
    }
  }

  /** Sets or clears g's value for a feature; a change (changes) unless the value is the same. An element of lib's
    * files is recorded in libValueEdited the first time. */
  def editValue(g: Z, feature: Z, v: Option[Value]): Unit = {
    if (value(g, feature) != v) {
      changed(g)
    }
    val old: ISZ[(Z, Option[Value])] = valueEdits.get(g) match {
      case Some(vs) => for (x <- vs if x._1 != feature) yield x
      case _ =>
        if (g < lib.elements) {
          libValueEdited.append(g)
        }
        ISZ()
    }
    valueEdits.put(g, old :+ ((feature, v)))
    edited.data(g) = T
  }

  /** Sets g's references for a feature (Ref.Known with element numbers); a change (changes) unless they are the
    * same; a change to g's stamp and its container's (stamps) in any case. */
  def setRefs(g: Z, feature: Z, rs: ISZ[Ref]): Unit = {
    if (refsOf(g, feature) != rs) {
      changed(g)
    }
    val old: ISZ[(Z, ISZ[Ref])] = refEdits.get(g) match {
      case Some(x) => for (y <- x if y._1 != feature) yield y
      case _ => ISZ()
    }
    refEdits.put(g, old :+ ((feature, rs)))
    edited.data(g) = T
    touch(g)
    val c = containerOf(g)
    if (c >= 0) {
      touch(c)
    }
  }
}
