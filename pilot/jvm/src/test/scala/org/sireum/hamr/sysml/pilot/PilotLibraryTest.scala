// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot

import org.sireum._
import org.sireum.hamr.sysml.kerml.Pilot
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.pilot.resolve.LibraryIndex
import org.sireum.test._

/** The embedded standard library: the pilot release's files as they are, with URIs the library index applies to. */
class PilotLibraryTest extends TestSuite {

  lazy val pilotDir: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources")

  "the embedded library is the pilot release's, file for file" in {
    assert(PilotLibrary.release == Pilot.release, s"${PilotLibrary.release} vs ${Pilot.release}: run bin/regen-library.cmd")
    val embedded = PilotLibrary.inputs
    val library = pilotDir / "sysml.library"
    val files = Os.Path.walk(library, F, F, p => p.ext == String("sysml") || p.ext == String("kerml"))
    assert(embedded.size == files.size && files.size == 94, s"${embedded.size} vs ${files.size}")
    val byUri = Map.empty[String, Loader.Input] ++ (for (i <- embedded) yield i.uri ~> i)
    for (f <- files) {
      val uri = String("file:///sysml.library/" + library.relativize(f).value.value.split('/').map(s =>
        new java.net.URI(null, null, s, null).getRawPath).mkString("/"))
      val in = byUri.get(uri)
      assert(in.nonEmpty, s"$uri is not embedded")
      assert(in.get.content == f.read && in.get.isSysML == B(f.ext == String("sysml")), uri)
    }
    // ordered by path, each under the library folder the index applies to
    val uris = embedded.elements.map(_.uri.value)
    assert(uris == uris.sorted && embedded.elements.forall(i => LibraryIndex.appliesTo(i.uri)))
  }

  "the embedded index is the release's" in {
    assert(PilotLibrary.index.nonEmpty)
    assert(PilotLibrary.index == LibraryIndex.fromJson((pilotDir / "sysml.library" / ".index.json").read))
  }

  "the embedded files load without messages" in {
    val loaded = Loader.loadAll(FileCache.empty, PilotLibrary.inputs, Z(Runtime.getRuntime.availableProcessors))
    assert(loaded.elements.forall(l => l.fileOpt.nonEmpty && l.messages.isEmpty))
    assert(loaded.elements.map(_.fileOpt.get.size.toInt).sum == 109848) // as LoaderTest: as many as the pilot has
  }
}
