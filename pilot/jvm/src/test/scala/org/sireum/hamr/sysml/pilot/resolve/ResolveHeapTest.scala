// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.pilot.Loader
import org.sireum.test._

/** The heap the port uses, without the comparison listings ResolveCompareTest holds. For each set it prints the
  * heap in use after a full GC (System.gc, as PilotResolve's -Dheap=true does) before loading, after loading (the
  * model: parsed, built and post-processed) and after resolving (the model and the resolver's state), with the set
  * alive: the last is what PilotResolve prints per set ("heap after resolving"), so the two compare, both including
  * their JVM's own use (the test framework here, Xtext and EMF there); the differences are what the set itself
  * holds. Sets, as PilotResolve's: the standard library on its own (every file resolved), and the library with the
  * AADL libraries and the front end's sysml-isolette (its files resolved, the libraries as they need). A
  * measurement: runs only with KERML_RESOLVE_HEAP set, and checks nothing. */
class ResolveHeapTest extends TestSuite {

  lazy val pilotDir: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources")

  lazy val hamrDir: Os.Path = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up.up

  lazy val aadlDir: Os.Path = hamrDir / "sysml" / "frontend" / "jvm" / "src" / "test" / "resources" / "models" /
    "sysmlv2-models" / "sysml-aadl-libraries"

  lazy val isolette: Os.Path = hamrDir / "sysml" / "frontend" / "jvm" / "src" / "test" / "resources" / "models" /
    "sysmlv2-models" / "models" / "sysml-isolette"

  def sources(dir: Os.Path): Vector[Os.Path] =
    Os.Path.walk(dir, F, F, p => p.ext == String("kerml") || p.ext == String("sysml")).elements.toVector.sortBy(_.value.value)

  def used(): Long = {
    for (_ <- 1 to 4) {
      System.gc()
      Thread.sleep(100)
    }
    val rt = Runtime.getRuntime
    rt.totalMemory - rt.freeMemory
  }

  def mib(b: Long): Predef.String = f"${b / 1048576.0}%.0f MiB"

  /** Loads files, resolves those at the indices resolved, and prints the heap at each step. */
  def measure(name: Predef.String, files: Vector[Os.Path], resolved: Seq[Int]): Unit = {
    val index = LibraryIndex.fromJson((pilotDir / "sysml.library" / ".index.json").read)
    val before = used()
    val inputs = files.map(p => Loader.Input(p.toUri, p.read, p.ext == String("sysml")))
    val loaded = Loader.loadAll(FileCache.empty, ISZ(inputs: _*), Z(Runtime.getRuntime.availableProcessors))
    assert(loaded.elements.forall(_.fileOpt.nonEmpty), s"$name: a file does not load")
    val md = Model.create(for (l <- loaded) yield l.fileOpt.get, ISZ(inputs.map(_.isSysML): _*))
    val afterLoad = used()
    val r = Resolver.create(md, index, F)
    for (k <- resolved) r.resolveFile(Z(k))
    val afterResolve = used()
    println(s"$name: ${files.size} files, ${md.size} elements, ${md.refCount} references; heap in use before loading " +
      s"${mib(before)}, after loading ${mib(afterLoad)}, after resolving ${mib(afterResolve)}; held by the set: model " +
      s"${mib(afterLoad - before)}, model and resolver ${mib(afterResolve - before)}")
    // the set stays alive until here
    assert(r.md.size > 0)
  }

  "the port's heap per set" in {
    if (System.getenv("KERML_RESOLVE_HEAP") == null) {
      println("KERML_RESOLVE_HEAP is not set: skipped")
    } else {
      val library = sources(pilotDir / "sysml.library")
      measure("standard library", library, library.indices)
      val aadl = sources(aadlDir) // aadl.library and hamr.aadl.library
      val model = sources(isolette)
      val all = library ++ aadl ++ model
      measure("library, AADL libraries and the isolette", all, (library.size + aadl.size) until all.size)
    }
  }
}
