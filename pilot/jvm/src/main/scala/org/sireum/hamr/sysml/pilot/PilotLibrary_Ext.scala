// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot

import org.sireum._
import org.sireum.$internal.RC
import org.sireum.hamr.sysml.pilot.resolve.LibraryIndex

object PilotLibrary_Ext {

  /** The embedded files by path (segments percent-encoded, as RC gives them): the library's .kerml and .sysml files,
    * .index.json and .version, read when this module is compiled. */
  lazy val files: scala.collection.SortedMap[scala.Vector[Predef.String], Predef.String] =
    RC.text(Vector("../../../../../../library/sysml.library")) { (p, _) =>
      val name = p.last
      name.endsWith(".kerml") || name.endsWith(".sysml") || name == ".index.json" || name == ".version"
    }

  lazy val releaseValue: String = String(files(Vector(".version")).trim)

  lazy val inputsValue: ISZ[Loader.Input] = {
    val sources = files.toSeq.filter(e => e._1.last.endsWith(".kerml") || e._1.last.endsWith(".sysml"))
      .sortBy(_._1.mkString("/"))
    ISZ(sources.map(e => Loader.Input(uri = String("file:///sysml.library/" + e._1.mkString("/")),
      content = String(e._2), isSysML = B(e._1.last.endsWith(".sysml")))): _*)
  }

  lazy val indexValue: Option[LibraryIndex] = LibraryIndex.fromJson(String(files(Vector(".index.json"))))

  def release: String = releaseValue

  def inputs: ISZ[Loader.Input] = inputsValue

  def index: Option[LibraryIndex] = indexValue
}
