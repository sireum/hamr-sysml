// #Sireum
// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot

import org.sireum._
import org.sireum.hamr.sysml.pilot.resolve.LibraryIndex

/** The SysML v2 standard library of the pilot, embedded in this module (`src/main/library/sysml.library`, not under
  * `src/main/resources`, which the jar would also take as files; copied from the pilot's release by
  * `bin/regen-library.cmd`; the Eclipse Public License 2.0, its LICENSE there): the files as the pilot ships them, and
  * its precalculated library index. They are kept as text and processed in each process (loaded once, resolved as
  * needed). */
@ext("PilotLibrary_Ext") object PilotLibrary {

  /** The pilot release the embedded files are from. */
  def release: String = $

  /** The library's .kerml and .sysml files, ordered by path, each with the URI `file:///sysml.library/<path>` (its
    * path's segments percent-encoded, as in a file URI), whose `sysml.library` segment makes the library index
    * apply to it (LibraryIndex.appliesTo). */
  def inputs: ISZ[Loader.Input] = $

  /** The pilot's precalculated library index (`.index.json`), parsed once per process; None if it does not parse. */
  def index: Option[LibraryIndex] = $
}
