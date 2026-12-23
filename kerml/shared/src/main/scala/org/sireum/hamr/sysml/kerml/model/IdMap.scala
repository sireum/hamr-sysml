// #Sireum
package org.sireum.hamr.sysml.kerml.model

import org.sireum._

object IdMap {

  /** The numbers in a chunk. */
  val chunkSize: Z = 1024

  /** An empty map, with room in its index for numbers below capacity (more is added as needed). */
  def create[@imm V](capacity: Z): IdMap[V] = {
    return IdMap[V](MSZ.create[MSZ[Option[V]]](IdMap.chunks(capacity), MSZ()))
  }

  /** The number of chunks for numbers below n, at least one. */
  @pure def chunks(n: Z): Z = {
    val c = (n + chunkSize - 1) / chunkSize
    return if (c < 1) 1 else c
  }
}

/** A map from small non-negative numbers (element or reference numbers, which are dense) to values (a negative
  * number is never in it; putting one halts): arrays indexed
  * by the number, in chunks of IdMap.chunkSize numbers, each made when a number in it is first put (an empty array
  * until then). Lookup and update take constant time, where updating an immutable HashMap copies its buckets (so
  * filling one entry by entry takes quadratic time), and no array is ever copied: the index of chunks is made with
  * room for the numbers expected and grows by concatenation only past them (data ++ ..., whose result Slang adopts
  * without the copy that assigning an array held in a local would make; it copies the chunks too). */
@record class IdMap[@imm V](var data: MSZ[MSZ[Option[V]]]) {

  /** n's value, if any (none for a negative n). */
  @pure def get(n: Z): Option[V] = {
    if (n < 0) {
      return None()
    }
    val c = n / IdMap.chunkSize
    if (c < data.size && data(c).size > 0) {
      return data(c)(n % IdMap.chunkSize)
    }
    return None()
  }

  /** Whether n has a value. */
  @pure def contains(n: Z): B = {
    return get(n).nonEmpty
  }

  /** Sets n's value; n must not be negative. */
  def put(n: Z, v: V): Unit = {
    if (n < 0) {
      halt(st"IdMap.put: negative number $n".render)
    }
    val c = n / IdMap.chunkSize
    if (c >= data.size) {
      data = data ++ MSZ.create[MSZ[Option[V]]](IdMap.chunks((c + 1) * IdMap.chunkSize * 2) - data.size, MSZ())
    }
    if (data(c).size == 0) {
      data(c) = MSZ.create[Option[V]](IdMap.chunkSize, None())
    }
    data(c)(n % IdMap.chunkSize) = Some(v)
  }

  /** Removes n's value, if any (nothing for a negative n). */
  def remove(n: Z): Unit = {
    val c = n / IdMap.chunkSize
    if (n >= 0 && c < data.size && data(c).size > 0) {
      data(c)(n % IdMap.chunkSize) = None()
    }
  }
}

object IdSet {

  /** An empty set, with room in its index for numbers below capacity (more is added as needed). */
  def create(capacity: Z): IdSet = {
    return IdSet(MSZ.create[MSZ[B]](IdMap.chunks(capacity), MSZ()))
  }
}

/** A set of small non-negative numbers (element or reference numbers): arrays of flags indexed by the number, in
  * chunks, as IdMap (a negative number is never in it; adding one halts). */
@record class IdSet(var data: MSZ[MSZ[B]]) {

  /** Whether n is in the set (never a negative n). */
  @pure def contains(n: Z): B = {
    val c = n / IdMap.chunkSize
    return n >= 0 && c < data.size && data(c).size > 0 && data(c)(n % IdMap.chunkSize)
  }

  /** Adds n; n must not be negative. */
  def add(n: Z): Unit = {
    if (n < 0) {
      halt(st"IdSet.add: negative number $n".render)
    }
    val c = n / IdMap.chunkSize
    if (c >= data.size) {
      data = data ++ MSZ.create[MSZ[B]](IdMap.chunks((c + 1) * IdMap.chunkSize * 2) - data.size, MSZ())
    }
    if (data(c).size == 0) {
      data(c) = MSZ.create[B](IdMap.chunkSize, F)
    }
    data(c)(n % IdMap.chunkSize) = T
  }

  /** Removes n, if it is in the set (nothing for a negative n). */
  def remove(n: Z): Unit = {
    val c = n / IdMap.chunkSize
    if (n >= 0 && c < data.size && data(c).size > 0) {
      data(c)(n % IdMap.chunkSize) = F
    }
  }
}

object DenseIdMap {

  /** An empty map, with room for numbers below capacity (more is added as needed). */
  def create[@imm V](capacity: Z): DenseIdMap[V] = {
    return DenseIdMap[V](MSZ.create[Option[V]](if (capacity < 1) 1 else capacity, None()))
  }
}

/** IdMap for the maps read most: one array indexed by the number itself, with room for all the numbers expected
  * from the start (IdMap's chunk and offset are a division and a remainder per access, each a new Z); past them, it
  * grows to twice the number put (data ++ ..., which Slang adopts without copying it again). A negative number is
  * never in it; putting one halts. */
@record class DenseIdMap[@imm V](var data: MSZ[Option[V]]) {

  /** n's value, if any (none for a negative n). */
  @pure def get(n: Z): Option[V] = {
    if (n < 0 || n >= data.size) {
      return None()
    }
    return data(n)
  }

  /** Whether n has a value. */
  @pure def contains(n: Z): B = {
    return get(n).nonEmpty
  }

  /** Sets n's value; n must not be negative. */
  def put(n: Z, v: V): Unit = {
    if (n < 0) {
      halt(st"DenseIdMap.put: negative number $n".render)
    }
    if (n >= data.size) {
      data = data ++ MSZ.create[Option[V]](n * 2 + 1 - data.size, None())
    }
    data(n) = Some(v)
  }

  /** Removes n's value, if any (nothing for a negative n). */
  def remove(n: Z): Unit = {
    if (n >= 0 && n < data.size) {
      data(n) = None()
    }
  }
}

object DenseIdSet {

  /** An empty set, with room for numbers below capacity (more is added as needed). */
  def create(capacity: Z): DenseIdSet = {
    return DenseIdSet(MSZ.create[Truth](if (capacity < 1) 1 else capacity, Truth.no))
  }
}

/** IdSet for the sets read most, as DenseIdMap: one array indexed by the number, of shared Truths (a sequence of B
  * boxes each B it returns). A negative number is never in it; adding one halts. */
@record class DenseIdSet(var data: MSZ[Truth]) {

  /** Whether n is in the set (never a negative n). */
  @pure def contains(n: Z): B = {
    return n >= 0 && n < data.size && data(n).value
  }

  /** Adds n; n must not be negative. */
  def add(n: Z): Unit = {
    if (n < 0) {
      halt(st"DenseIdSet.add: negative number $n".render)
    }
    if (n >= data.size) {
      data = data ++ MSZ.create[Truth](n * 2 + 1 - data.size, Truth.no)
    }
    data(n) = Truth.yes
  }

  /** Removes n, if it is in the set (nothing for a negative n). */
  def remove(n: Z): Unit = {
    if (n >= 0 && n < data.size) {
      data(n) = Truth.no
    }
  }
}

object HashMapBuilder {

  /** An empty builder with room for about capacity entries. */
  def create[@imm K, @imm V](capacity: Z): HashMapBuilder[K, V] = {
    return HashMapBuilder[K, V](MSZ.create[Map[K, V]](HashMapBuilder.bucketsFor(capacity), Map.empty[K, V]), 0)
  }

  /** The number of buckets for n entries, as HashMap.emptyInit has. */
  @pure def bucketsFor(n: Z): Z = {
    return if (n <= 0) 4 else n * 4 / 3 + 1
  }
}

/** Builds an immutable HashMap in linear time: its buckets are updated in place (HashMap's own + copies them all)
  * and become the map's (build). The buckets are those HashMap uses (HashMap.hashIndex), so the map built reads
  * them as its own. */
@record class HashMapBuilder[@imm K, @imm V](var buckets: MSZ[Map[K, V]], var size: Z) {

  /** The bucket of a key among n buckets, as HashMap.hashIndex. */
  @pure def index(key: K, n: Z): Z = {
    val i = key.hash % n
    return if (i < 0) i + n else i
  }

  /** key's value, if any. */
  @pure def get(key: K): Option[V] = {
    return buckets(index(key, buckets.size)).get(key)
  }

  /** Sets key's value. */
  def put(key: K, v: V): Unit = {
    if (buckets.size * 3 / 4 < size + 1) {
      // twice the room, as HashMap.ensureCapacity
      val old: ISZ[Map[K, V]] = buckets.toIS
      buckets = MSZ.create[Map[K, V]](HashMapBuilder.bucketsFor((size + 1) * 2), Map.empty[K, V])
      for (m <- old; e <- m.entries) {
        val j = index(e._1, buckets.size)
        buckets(j) = buckets(j) + e._1 ~> e._2
      }
    }
    val i = index(key, buckets.size)
    val m = buckets(i)
    if (!m.contains(key)) {
      size = size + 1
    }
    buckets(i) = m + key ~> v
  }

  /** The map built. */
  @pure def build: HashMap[K, V] = {
    return HashMap[K, V](buckets.toIS, size)
  }
}
