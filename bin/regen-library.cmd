::/*#! 2> /dev/null                                 #
@ 2>/dev/null # 2>nul & echo off & goto BOF         #
if [ -z ${SIREUM_HOME} ]; then                      #
  echo "Please set SIREUM_HOME env var"             #
  exit -1                                           #
fi                                                  #
exec ${SIREUM_HOME}/bin/sireum slang run "$0" "$@"  #
:BOF
setlocal
if not defined SIREUM_HOME (
  echo Please set SIREUM_HOME env var
  exit /B -1
)
%SIREUM_HOME%\bin\sireum.bat slang run "%0" %*
exit /B %errorlevel%
::!#*/
// #Sireum

// Copies the SysML v2 standard library of the pilot, at the release in hamr-sysml-kerml's Pilot.scala, into
// hamr-sysml-pilot (pilot/jvm/src/main/library/sysml.library; not src/main/resources, which the jar would also
// take as files), where PilotLibrary_Ext embeds it: every
// .kerml and .sysml file of the release's sysml.library folder, its .index.json (the pilot's precalculated library
// index), as they are, the release's LICENSE (the Eclipse Public License 2.0, the files' license), and a .version
// file with the release. What was there is replaced.
//
// usage: bin/regen-library.cmd [<pilot folder>]   (a pilot checkout, or the tests' download of its release, which
//                                                  has sysml.library and LICENSE; default: downloaded from GitHub)

import org.sireum._

val home: Os.Path = Os.slashDir.up.canon
val pilotScala: Os.Path = home / "kerml" / "shared" / "src" / "main" / "scala" / "org" / "sireum" / "hamr" / "sysml" /
  "kerml" / "Pilot.scala"
val dest: Os.Path = home / "pilot" / "jvm" / "src" / "main" / "library" / "sysml.library"

def pilotRelease(): String = {
  val prefix = "val release: String = \""
  for (line <- pilotScala.readLines) {
    val l = ops.StringOps(line).trim
    if (ops.StringOps(l).startsWith(prefix)) {
      return ops.StringOps(l).substring(prefix.size, l.size - 1)
    }
  }
  halt(s"No release in $pilotScala")
}

val release: String = pilotRelease()

// the folder the download is unpacked into, or None for a folder given as the argument: out/regen-library, which git
// ignores; this script removes it when it is done or stops, and before it starts, in case a run was interrupted
val tmpOpt: Option[Os.Path] = if (Os.cliArgs.nonEmpty) None() else Some(home / "out" / "regen-library")
tmpOpt match {
  case Some(tmp) =>
    tmp.removeAll()
    tmp.mkdirAll()
  case _ =>
}

def cleanUp(): Unit = {
  tmpOpt match {
    case Some(tmp) => tmp.removeAll()
    case _ =>
  }
}

val pilot: Os.Path = tmpOpt match {
  case Some(tmp) =>
    val url = s"https://github.com/Systems-Modeling/SysML-v2-Pilot-Implementation/archive/refs/tags/$release.zip"
    println(s"Downloading $url ...")
    val zip = tmp / "pilot.zip"
    if (!zip.downloadFrom(url)) {
      cleanUp()
      halt(s"Could not download $url")
    }
    val dir = tmp / "pilot"
    zip.unzipTo(dir)
    zip.removeAll()
    dir.list(0)
  case _ => Os.path(Os.cliArgs(0)).canon
}

val library: Os.Path = pilot / "sysml.library"
if (!(library / ".index.json").exists || !(pilot / "LICENSE").exists) {
  cleanUp()
  halt(s"$pilot has no sysml.library/.index.json or no LICENSE")
}

val files: ISZ[Os.Path] = Os.Path.walk(library, F, F, (p: Os.Path) => p.ext == "kerml" || p.ext == "sysml")
dest.removeAll()
dest.mkdirAll()
for (f <- files) {
  val to = Os.path(s"${dest.value}/${library.relativize(f).value}")
  to.up.mkdirAll()
  f.copyOverTo(to)
}
(library / ".index.json").copyOverTo(dest / ".index.json")
(pilot / "LICENSE").copyOverTo(dest / "LICENSE")
(dest / ".version").writeOver(release)
cleanUp()
println(s"Copied ${files.size} files, .index.json and LICENSE of release $release to $dest")
