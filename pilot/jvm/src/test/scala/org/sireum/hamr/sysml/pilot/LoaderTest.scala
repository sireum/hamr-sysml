// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot

import org.sireum._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.pilot.Loader.{Input, Loaded}
import org.sireum.test._

/** Loading files in parallel, with the cache. */
class LoaderTest extends TestSuite {

  lazy val library: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources") / "sysml.library"

  lazy val inputs: ISZ[Input] = {
    val files = Os.Path.walk(library, F, F, p => p.ext == String("sysml") || p.ext == String("kerml"))
    for (f <- files) yield Input(f.toUri, f.read, f.ext == String("sysml"))
  }

  val cores: Z = Z(Runtime.getRuntime.availableProcessors)

  "files load in parallel as one at a time, in the order given" in {
    val par = Loader.loadAll(FileCache.empty, inputs, cores)
    assert(par.size == inputs.size && inputs.size == 94)
    for (i <- inputs.indices) {
      assert(par(i) == Loader.load(inputs(i)), inputs(i).uri)
      assert(par(i).messages.isEmpty && par(i).fileOpt.get.uri == inputs(i).uri)
    }
    assert(par.elements.map(_.fileOpt.get.size.toInt).sum == 109848) // as many as the pilot has after loading
  }

  "the cache loads each content once, whatever its URI" in {
    val cache = FileCache.empty
    val first = Loader.loadAll(cache, inputs, cores)
    assert(cache.size == Z(94))
    val again = Loader.loadAll(cache, inputs, cores)
    assert(again == first && cache.size == Z(94))
    // the same content elsewhere: the cached elements, with the other URI
    val moved = Loader.loadAll(cache, ISZ(inputs(0)(uri = "file:///elsewhere.sysml")), cores)
    assert(moved(0).fileOpt.get.uri == String("file:///elsewhere.sysml"))
    assert(moved(0).fileOpt.get(uri = inputs(0).uri) == first(0).fileOpt.get && cache.size == Z(94))
  }

  "the same content twice in one call is loaded once; with errors, once per URI" in {
    val cache = FileCache.empty
    val good = Input("file:///a.sysml", "package Q { part q; }", T)
    val bad = Input("file:///bad1.sysml", "package P { part p : ; }", T)
    val r = Loader.loadAll(cache, ISZ(good, good(uri = "file:///b.sysml"), bad, bad(uri = "file:///bad2.sysml")), cores)
    assert(r(0).fileOpt.get.uri == String("file:///a.sysml") && r(1).fileOpt.get.uri == String("file:///b.sysml"))
    assert(r(1).fileOpt.get(uri = "file:///a.sysml") == r(0).fileOpt.get && cache.size == Z(1))
    // each error message names its own file
    assert(r(2).messages.nonEmpty && r(3).messages.nonEmpty)
    assert(r(2).messages(0).fileUriOpt == Some(String("file:///bad1.sysml")))
    assert(r(3).messages(0).fileUriOpt == Some(String("file:///bad2.sysml")))
  }

  "a file with errors is reported, and not cached" in {
    val cache = FileCache.empty
    val bad = Input("file:///bad.sysml", "package P { part p : ; }", T)
    val good = Input("file:///good.sysml", "package Q { part q; }", T)
    for (_ <- 0 until 2) {
      val r = Loader.loadAll(cache, ISZ(bad, good), cores)
      assert(r(0).fileOpt.isEmpty && r(0).messages.nonEmpty)
      assert(r(1).fileOpt.nonEmpty && r(1).messages.isEmpty)
      assert(cache.size == Z(1))
    }
  }

  "speed on the standard library (with KERML_BUILD_BENCH set)" in {
    if (System.getenv("KERML_BUILD_BENCH") != null) {
      def time(f: => Unit): Double = { val t = System.nanoTime(); f; (System.nanoTime() - t) / 1e6 }
      def median(f: => Unit): Double = { for (_ <- 0 until 10) f; val ms = (0 until 15).map(_ => time(f)).sorted; ms(ms.size / 2) }
      val cold = median(Loader.loadAll(FileCache.empty, inputs, cores))
      val one = median(Loader.loadAll(FileCache.empty, inputs, 1))
      val cache = FileCache.empty
      Loader.loadAll(cache, inputs, cores)
      val warm = median(Loader.loadAll(cache, inputs, cores))
      println(f"${inputs.size} files, median of 15 after warm-up: load on $cores cores $cold%.0f ms, on 1 core $one%.0f ms; from the cache $warm%.1f ms")
      // the files that take longest bound the parallel time
      val each = inputs.elements.map(in => (median(Loader.load(in)), in.uri.value.split('/').last, in.content.size.toInt))
      for ((ms, name, size) <- each.sortBy(-_._1).take(5)) println(f"   $name: $ms%.0f ms, $size characters")
    }
  }
}
