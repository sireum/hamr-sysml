::/*#! 2> /dev/null                                   #
@ 2>/dev/null # 2>nul & echo off & goto BOF           #
if [ -z "${SIREUM_HOME}" ]; then                      #
  echo "Please set SIREUM_HOME env var"               #
  exit -1                                             #
fi                                                    #
exec "${SIREUM_HOME}/bin/sireum" slang run "$0" "$@"  #
:BOF
setlocal
if not defined SIREUM_HOME (
  echo Please set SIREUM_HOME env var
  exit /B -1
)
"%SIREUM_HOME%\bin\sireum.bat" slang run %0 %*
exit /B %errorlevel%
::!#*/
// #Sireum

import org.sireum._
import org.sireum.project.ProjectUtil._
import org.sireum.project.Project

val hamr = "hamr"
val sysml = "sysml"
val parser = "parser"
val air = "hamr-air"
val air_shared = "hamr-air-shared"
val frontend = "frontend"
val stipe = "stipe"
val adapter = "adapter"
val hamr_codegen_shared = "hamr-codegen-shared"
val library = "library"

val homeDir = Os.slashDir.up.canon

val sysmlParserSharedJvm = moduleSharedJvmPub(
  baseId = s"$hamr-$sysml-$parser",
  baseDir = homeDir / parser,
  sharedDeps = sharedId(library),
  sharedIvyDeps = ISZ(),
  jvmDeps = ISZ(parser, air),
  jvmIvyDeps = ISZ("org.sireum:hamr-sysml-parser:"),
  pubOpt = pub(
    desc = "Sireum HAMR SysML v2 Parser",
    url = "github.com/sireum/hamr-sysml",
    licenses = bsd2,
    devs = ISZ(robby, jasonBelt)
  )
)

val sysmlStipeShared = moduleSharedPub(
  id = s"$hamr-$sysml-$stipe",
  baseDir = homeDir / stipe,
  sharedDeps = ISZ(air_shared, sysmlParserSharedJvm._1.id),
  sharedIvyDeps = ISZ(),
  pubOpt = pub(
    desc = "Sireum HAMR SysML Type",
    url = "github.com/sireum/hamr-sysml",
    licenses = bsd2,
    devs = ISZ(jasonBelt)
  )
)

val sysmlFrontend = moduleJvmPub(
  id = s"$hamr-$sysml-$frontend",
  baseDir = homeDir / frontend,
  // hamr-sysml-air: the new front end, which FrontEnd selects (defined below)
  jvmDeps = ISZ(sysmlParserSharedJvm._2.id, sysmlStipeShared.id, hamr_codegen_shared, s"$hamr-$sysml-air"),
  jvmIvyDeps = ISZ(),
  pubOpt = pub(
    desc = "Sireum HAMR SysML Frontend",
    url = "github.com/sireum/hamr-sysml",
    licenses = bsd2,
    devs = ISZ(jasonBelt)
  )
)
// The new KerML/SysML front end, ported from the SysML v2 pilot implementation (doc/SysmlResolver-design.md)
val kerml = "kerml"

val sysmlKermlSharedJvm = moduleSharedJvmPub(
  baseId = s"$hamr-$sysml-$kerml",
  baseDir = homeDir / kerml,
  sharedDeps = sharedId(library),
  sharedIvyDeps = ISZ(),
  jvmDeps = ISZ(library),
  jvmIvyDeps = ISZ("org.sireum:hamr-sysml-parser:"),
  pubOpt = pub(
    desc = "Sireum HAMR KerML/SysML Front End",
    url = "github.com/sireum/hamr-sysml",
    licenses = bsd2,
    devs = ISZ(jasonBelt)
  )
)

// What is ported or generated from the SysML v2 pilot implementation, under its license (EPL-2.0; see
// pilot/license.md and doc/SysmlResolver-design.md, D9). Everything else stays BSD-2.
val pilot = "pilot"

val sysmlPilotSharedJvm = moduleSharedJvmPub(
  baseId = s"$hamr-$sysml-$pilot",
  baseDir = homeDir / pilot,
  sharedDeps = ISZ(sysmlKermlSharedJvm._1.id),
  sharedIvyDeps = ISZ(),
  jvmDeps = ISZ(sysmlKermlSharedJvm._2.id),
  jvmIvyDeps = ISZ(),
  pubOpt = pub(
    desc = "Sireum HAMR KerML/SysML Front End: parts ported from the SysML v2 Pilot Implementation",
    url = "github.com/sireum/hamr-sysml",
    licenses = ISZ(org.sireum.project.PublishInfo.License(
      name = "EPL2",
      url = "https://www.eclipse.org/legal/epl-2.0/",
      distribution = "repo")),
    devs = ISZ(jasonBelt)
  )
)

// The new front end (doc/SysmlResolver-design.md, D0 and D5; phase 3): the pilot port's results translated to AIR, with
// the diagnostics bridge and the entry point HAMR's FrontEnd selects. BSD-2; nothing here is ported from the pilot.
val airModule = "air"

val sysmlAirSharedJvm = moduleSharedJvmPub(
  baseId = s"$hamr-$sysml-$airModule",
  baseDir = homeDir / airModule,
  sharedDeps = ISZ(sysmlPilotSharedJvm._1.id, air_shared),
  sharedIvyDeps = ISZ(),
  jvmDeps = ISZ(sysmlPilotSharedJvm._2.id, air),
  jvmIvyDeps = ISZ(),
  pubOpt = pub(
    desc = "Sireum HAMR KerML/SysML Front End: translation to AIR",
    url = "github.com/sireum/hamr-sysml",
    licenses = bsd2,
    devs = ISZ(jasonBelt)
  )
)

// The robust parsers' SysML adapter (hamr/codegen doc/RobustParsers-requirements.md, section 7.11): an index of the front end's
// AST with exact spans, and the GUMBO annexes re-read by hamr-codegen-shared's GUMBO parser. Not published.
val sysmlAdapter = moduleJvm(
  id = s"$hamr-$sysml-$adapter",
  baseDir = homeDir / adapter,
  jvmDeps = ISZ(sysmlParserSharedJvm._2.id, hamr_codegen_shared),
  jvmIvyDeps = ISZ()
)

val project = Project.empty + sysmlParserSharedJvm._1 + sysmlParserSharedJvm._2 + sysmlStipeShared + sysmlFrontend +
  sysmlKermlSharedJvm._1 + sysmlKermlSharedJvm._2 + sysmlPilotSharedJvm._1 + sysmlPilotSharedJvm._2 +
  sysmlAirSharedJvm._1 + sysmlAirSharedJvm._2 + sysmlAdapter

projectCli(Os.cliArgs, project)