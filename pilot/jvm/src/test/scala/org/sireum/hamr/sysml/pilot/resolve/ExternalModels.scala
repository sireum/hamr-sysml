// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._

/** Models from other repositories that the resolution tests compare with the pilot, each downloaded at a fixed
  * commit into resources/external (git-ignored): neither repository's files are copied into this one. */
object ExternalModels {

  /** loonwerks/SysML-CASE: native GUMBO (contracts as SysML elements marked with semantic metadata) with CASE's
    * assurance, model transformation, requirement and Resolute libraries. It has no license file. */
  val sysmlCaseRepository: Predef.String = "https://github.com/loonwerks/SysML-CASE"
  val sysmlCaseCommit: Predef.String = "90d035bd69fc43d9988fce63db9ef95a21b334f8"

  /** The AADL working group's SysML library (Systems-Modeling/SysML-v2-AADL-Release, CC BY-ND 4.0), which
    * SysML-CASE uses (HAMR's AADL library lacks its Base_Types::Data_Boolean). Only its aadl.library folder and its
    * license are kept. */
  val aadlReleaseRepository: Predef.String = "https://github.com/Systems-Modeling/SysML-v2-AADL-Release"
  val aadlReleaseCommit: Predef.String = "d7a4a8a9fdc8ad521f110e3a0137911ef5fa7572"

  /** The folder of SysML-CASE's models, downloaded into resourceDir/external/sysml-case if not there yet. */
  def sysmlCase(resourceDir: Os.Path): Os.Path =
    fetch(dest = resourceDir / "external" / "sysml-case", repository = sysmlCaseRepository, commit = sysmlCaseCommit,
      parts = Vector())

  /** The AADL working group's aadl.library folder, downloaded into resourceDir/external/aadl-release if not there
    * yet. */
  def aadlRelease(resourceDir: Os.Path): Os.Path =
    fetch(dest = resourceDir / "external" / "aadl-release", repository = aadlReleaseRepository,
      commit = aadlReleaseCommit, parts = Vector("aadl.library")) / "aadl.library"

  /** dest holding repository at commit (its .version file names the commit): if it does not, the commit's archive
    * is downloaded and unpacked into a new folder beside dest, keeping only parts (everything if parts is empty) and
    * the LICENSE files, and that folder is then renamed to dest, replacing one that holds another commit (so a run
    * that is stopped never leaves dest half written, and of runs that fetch at the same time the first to finish puts
    * dest in place and the others leave it). */
  def fetch(dest: Os.Path, repository: Predef.String, commit: Predef.String, parts: Vector[Predef.String]): Os.Path = {
    val versionFile = dest / ".version"
    if (versionFile.exists && versionFile.read.value == commit) {
      return dest
    }
    dest.up.mkdirAll()
    val staging = Os.path(java.nio.file.Files.createTempDirectory(nio(dest.up), s".${dest.name}-").toString)
    try {
      val url = s"$repository/archive/$commit.zip"
      println(s"Downloading $url ...")
      val zip = staging / "archive.zip"
      assert(zip.downloadFrom(url).value, s"could not download $url")
      val unpacked = staging / "unpacked"
      zip.unzipTo(unpacked)
      val root = unpacked.list(0)
      val out = staging / "out"
      if (parts.isEmpty) root.moveTo(out)
      else {
        out.mkdirAll()
        for (p <- parts) (root / p).moveTo(out / p)
        for (f <- root.list if ops.StringOps(f.name).startsWith("LICENSE")) f.moveTo(out / f.name)
      }
      (out / ".version").writeOver(commit)
      // dest appears only by this move, whole, so one that is there without this commit holds another commit
      if (dest.exists && !(versionFile.exists && versionFile.read.value == commit)) dest.removeAll()
      if (!dest.exists) {
        try java.nio.file.Files.move(nio(out), nio(dest), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        catch {
          case _: java.nio.file.FileAlreadyExistsException | _: java.nio.file.DirectoryNotEmptyException =>
            // another run put it in place meanwhile (checked below)
        }
      }
      assert(versionFile.exists && versionFile.read.value == commit, s"$dest holds another commit")
    } finally staging.removeAll()
    return dest
  }

  def nio(p: Os.Path): java.nio.file.Path = java.nio.file.Paths.get(p.value.value)
}
