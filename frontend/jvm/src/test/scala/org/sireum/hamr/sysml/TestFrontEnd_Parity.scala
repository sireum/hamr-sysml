package org.sireum.hamr.sysml

import org.sireum._
import org.sireum.hamr.codegen.common.util.{ModelUtil, TimeUtil}
import org.sireum.hamr.ir.{JSON => irJSON}
import org.sireum.hamr.ir.util.Util
import org.sireum.hamr.sysml.FrontEnd.Input
import org.sireum.hamr.sysml.library.Sysmlv2Library
import org.sireum.message.{Message, Reporter}

/** Phase 3's oracle harness (design doc, phase 3 plan, step 2): captures what the old front end gives on every target
  * of the phase 3 manifest, once, as an oracle; and compares a front end with that oracle.
  *
  * Environment: HAMR_SYSML_PARITY_TARGETS names the manifest's targets.tsv; HAMR_SYSML_PARITY_ORACLE the oracle folder;
  * HAMR_SYSML_PARITY_MODE is `capture` (the old path, into an oracle folder that must not exist: a capture is never
  * replaced) or `compare` (HAMR_SYSML_PARITY_IMPL selects the front end, `old` or `new`,
  * into HAMR_SYSML_PARITY_OUT, a folder that must not exist and must not overlap the oracle). Without these, nothing
  * runs. Each target's results go to a folder named by its key (its kind and name); targets with the same key are
  * refused.
  *
  * Inputs (TestFrontEnd's recipe): the AADL libraries (libDefs), then a folder's .sysml files (CRLF normalized), or an
  * embedded suite's model text with its URI; the store starting empty. Per target, after integration constraints (so
  * their messages are included):
  *  - the roots in order; each root's AIR with URIs relative to the input folder and the library folder, and the same
  *    without positions (every value of a position-holding key, None included, and every Position object replaced
  *    by one placeholder, on the parsed JSON); each root's metadata (classifier, identifier and model positions);
  *  - the integration constraints by root, each once (TestFrontEnd.integrationText);
  *  - the messages with their kinds and the outcome; the store, each value in full, rendered so that equal values
  *    render the same (canon: maps' and sets' entries sorted);
  *  - each root resolved again, as codegen does, with the returned store and a reporter of its own that starts with
  *    the front end's messages: whether it succeeds and which messages it adds.
  * Capture also checks the stored baselines (each stored AIR file's parsed model, with the library prefix that file
  * uses, and each integration file, CRLF normalized; a known-stale baseline is reported, not failed) and records the
  * provenance: the workspace and every submodule, recursively, and the manifest's repositories, each with its commit,
  * digests of its status and of its diff from HEAD and of each untracked file, its patch and untracked sources kept
  * in the oracle (provenance/); the parser version; the old front end's built-in library; the target list with its
  * baselines, and each target's inputs in order. CAPTURE-OK is written
  * only when every check passed; compare requires it and the same targets and inputs. Lint cases check their outcome
  * and fragment, embedded inputs (hardware, nested allocation, enum wrappers) theirs, two-systems TwoSystems' rounding
  * warning. Anything unexpected fails the test after report.tsv is written. Nothing is written into model folders.
  * Not covered here (phase 3 plan, step 10, the suites on the selected front end): TestFrontEnd_NameResolution's and
  * TestParserErrors' inputs (local to their tests), and the structural assertions of the embedded and TimeUnits
  * suites beyond what AIR equality checks. */
class TestFrontEnd_Parity extends TestFrontEnd {

  val targetsOpt: Option[Os.Path] = Os.env("HAMR_SYSML_PARITY_TARGETS").map((p: String) => Os.path(p))
  val oracleOpt: Option[Os.Path] = Os.env("HAMR_SYSML_PARITY_ORACLE").map((p: String) => Os.path(p))
  val outOpt: Option[Os.Path] = Os.env("HAMR_SYSML_PARITY_OUT").map((p: String) => Os.path(p))
  val mode: Predef.String = Os.env("HAMR_SYSML_PARITY_MODE").map((s: String) => s.value).getOrElse("")
  val impl: Predef.String = Os.env("HAMR_SYSML_PARITY_IMPL").map((s: String) => s.value).getOrElse("old")

  val library: Os.Path = w_sysml_aadl_libraries.canon
  /** The kekinian workspace (this file is 12 folders below it). */
  val workspace: Os.Path = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up

  /** The repositories whose revisions the oracle depends on (the manifest's list). */
  val repos: Seq[Predef.String] = Seq(".", "runtime", "hamr/sysml", "hamr/codegen", "hamr/air", "hamr/codegen/jvm/src/test",
    "hamr/codegen/jvm/src/test/resources/models/INSPECTA-models",
    "hamr/sysml/frontend/jvm/src/test/resources/models/sysmlv2-models",
    "hamr/sysml/frontend/jvm/src/test/resources/models/sysmlv2-models/sysml-aadl-libraries")

  def sha(s: Predef.String): Predef.String =
    java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8")).map(b => f"${b & 0xff}%02x").mkString

  def nl(s: Predef.String): Predef.String = s.replace("\r\n", "\n")

  // ---------------------------------------------------------------- AIR JSON without positions

  /** A JSON value, objects keeping their keys' order. */
  sealed trait JV
  case class JObj(fields: Vector[(Predef.String, JV)]) extends JV
  case class JArr(items: Vector[JV]) extends JV
  case class JLit(text: Predef.String) extends JV // a string (with its quotes and escapes), number, true, false or null

  def parseJson(s: Predef.String): JV = {
    var i = 0
    def ws(): Unit = while (i < s.length && Character.isWhitespace(s.charAt(i))) i += 1
    def str(): Predef.String = {
      val start = i
      i += 1
      while (s.charAt(i) != '"') i += (if (s.charAt(i) == '\\') 2 else 1)
      i += 1
      s.substring(start, i)
    }
    def value(): JV = {
      ws()
      s.charAt(i) match {
        case '{' =>
          i += 1; ws()
          var fs = Vector[(Predef.String, JV)]()
          if (s.charAt(i) == '}') i += 1
          else {
            var more = true
            while (more) {
              ws(); val k = str(); ws(); assert(s.charAt(i) == ':'); i += 1
              fs = fs :+ (k -> value()); ws()
              if (s.charAt(i) == ',') i += 1 else { assert(s.charAt(i) == '}'); i += 1; more = false }
            }
          }
          JObj(fs)
        case '[' =>
          i += 1; ws()
          var xs = Vector[JV]()
          if (s.charAt(i) == ']') i += 1
          else {
            var more = true
            while (more) {
              xs = xs :+ value(); ws()
              if (s.charAt(i) == ',') i += 1 else { assert(s.charAt(i) == ']'); i += 1; more = false }
            }
          }
          JArr(xs)
        case '"' => JLit(str())
        case _ =>
          val start = i
          while (i < s.length && !",}] \t\r\n".contains(s.charAt(i))) i += 1
          JLit(s.substring(start, i))
      }
    }
    val v = value(); ws(); assert(i == s.length, s"JSON: trailing text at $i")
    v
  }

  def printJson(v: JV): Predef.String = v match {
    case JObj(fs) => fs.map { case (k, x) => s"$k:${printJson(x)}" }.mkString("{", ",", "}")
    case JArr(xs) => xs.map(printJson).mkString("[", ",", "]")
    case JLit(t) => t
  }

  /** The keys whose values are positions in AIR's JSON (an Option of a Position, a Position, or a list of them). */
  val positionKeys: scala.collection.immutable.Set[Predef.String] = scala.collection.immutable.Set("pos", "posOpt", "opPosOpt", "defPosOpt", "separator", "stars").map(k => s"\"$k\"")

  def erase(v: JV): JV = v match {
    case JObj(fs) if fs.exists { case (k, x) => k == "\"type\"" && x == JLit("\"Position\"") } => JLit("\"<pos>\"")
    case JObj(fs) => JObj(fs.map { case (k, x) => if (positionKeys.contains(k)) (k, JLit("\"<pos>\"")) else (k, erase(x)) })
    case JArr(xs) => JArr(xs.map(erase))
    case l => l
  }

  def noPos(json: Predef.String): Predef.String = printJson(erase(parseJson(json)))

  // ---------------------------------------------------------------- the front ends

  /** What a front end gives for one target, as the comparison needs it. */
  case class Run(roots: Vector[Predef.String], air: scala.collection.immutable.Map[Predef.String, Predef.String],
                 meta: scala.collection.immutable.Map[Predef.String, Predef.String],
                 integration: Vector[(Predef.String, Predef.String)], messages: Vector[Message], hasError: Boolean,
                 store: Vector[(Predef.String, Predef.String)], reresolve: Vector[Predef.String])

  def msg(m: Message): Predef.String =
    s"${m.level} [${m.kind}] ${m.posOpt.map(p => s"${p.uriOpt.getOrElse(String(""))}:${p.beginLine}:${p.beginColumn}").getOrElse("")} ${m.text}"

  /** A rendering of a value in which values render the same exactly when they are equal: strings quoted and escaped;
    * the entries of maps and the elements of sets (whose equality ignores their order) sorted by their renderings;
    * sequences in order (IS and MS apart); Slang types (AST.Typed) by their own equality; enum elements; Option; the
    * store's value types (CommonUtil); tuples; numbers tagged with their type. Any other class stops the run: its equality may leave fields out (@hidden) or be its own
    * (isEqual), so it needs a rendering written for it. */
  def canon(v: Any): Predef.String = {
    def sorted(xs: Seq[Predef.String]): Predef.String = xs.sorted.mkString("{", ", ", "}")
    def entries(es: Seq[(Any, Any)]): Predef.String = sorted(es.map { case (k, x) => s"${canon(k)} -> ${canon(x)}" })
    /** A string leaf, quoted and escaped, so that no delimiter inside it can merge or split values. */
    def quote(s: Predef.String): Predef.String = {
      val b = new scala.collection.mutable.StringBuilder("\"")
      for (c <- s) c match {
        case '"' => b.append("\\\""); case '\\' => b.append("\\\\"); case '\n' => b.append("\\n"); case '\r' => b.append("\\r")
        case '\t' => b.append("\\t"); case c if c < ' ' => b.append(f"\\u${c.toInt}%04x"); case c => b.append(c)
      }
      b.append('"').toString
    }
    def seq(xs: Seq[Any]): Predef.String = xs.map(canon).mkString("[", ", ", "]")
    import org.sireum.lang.{ast => AST}
    v match {
      case s: org.sireum.String => quote(s.value)
      case s: Predef.String => s"PString${quote(s)}" // never equal to a Sireum String
      case c: org.sireum.C => s"C${quote(c.value.toString)}"
      // Slang types: by their own equality (Typed.isEqual), which is not their fields': a name ignores its rTypeOpt,
      // an object and a method compare their names, any two unit types are equal
      case t: AST.Typed if t.isUnitType => "Typed.Unit"
      case t: AST.Typed.Name => s"Typed.Name(${seq(t.ids.elements)}, ${seq(t.args.elements)})"
      case t: AST.Typed.Tuple => s"Typed.Tuple(${seq(t.args.elements)})"
      case t: AST.Typed.Fun => s"Typed.Fun(${canon(t.purity)}, ${canon(t.isByName)}, ${seq(t.args.elements)}, ${canon(t.ret)})"
      case t: AST.Typed.TypeVar => s"Typed.TypeVar(${canon(t.id)}, ${canon(t.kind)})"
      case t: AST.Typed.Package => s"Typed.Package(${seq(t.name.elements)})"
      case t: AST.Typed.Object => s"Typed.Object(${seq(t.name.elements)})"
      case t: AST.Typed.Enum => s"Typed.Enum(${seq(t.name.elements)})"
      case t: AST.Typed.Method => s"Typed.Method(${canon(t.isInObject)}, ${canon(t.mode)}, ${seq(t.owner.elements)}, ${canon(t.name)}, ${canon(t.tpe)})"
      case t: AST.Typed.Methods => s"Typed.Methods(${seq(t.methods.elements)})"
      case m: org.sireum.Map[_, _] => "Map" + entries(m.entries.elements)
      case m: org.sireum.HashMap[_, _] => "HashMap" + entries(m.entries.elements)
      case m: org.sireum.HashSMap[_, _] => "HashSMap" + entries(m.entries.elements)
      case x: org.sireum.Set[_] => "Set" + sorted(x.elements.elements.map(canon))
      case x: org.sireum.HashSet[_] => "HashSet" + sorted(x.elements.elements.map(canon))
      case x: org.sireum.HashSSet[_] => "HashSSet" + sorted(x.elements.elements.map(canon))
      case x: org.sireum.IS[_, _] => "IS" + seq(x.elements)
      case x: org.sireum.MS[_, _] => "MS" + seq(x.elements)
      case o: org.sireum.Option[_] => if (o.nonEmpty) s"Some(${canon(o.get)})" else "None"
      // an enum element: an object of its own class, inside its enum's companion (which is the EnumSig)
      case e if isEnumElement(e) =>
        s"Enum(${e.getClass.getName})"
      // the store's own value types (CommonUtil)
      case x: org.sireum.hamr.codegen.common.CommonUtil.MapValue[_, _] => s"MapValue(${canon(x.map)})"
      case x: org.sireum.hamr.codegen.common.CommonUtil.ISZValue[_] => s"ISZValue(${canon(x.elements)})"
      case x: org.sireum.hamr.codegen.common.CommonUtil.StringValue => s"StringValue(${canon(x.s)})"
      case x: org.sireum.hamr.codegen.common.CommonUtil.BoolValue => s"BoolValue(${canon(x.value)})"
      case _: org.sireum.hamr.codegen.common.CommonUtil.UnitValue => "UnitValue()"
      case t: scala.Product if t.getClass.getName.startsWith("scala.Tuple") => t.productIterator.map(canon).mkString("(", ", ", ")")
      // numbers and booleans print their value
      // numbers and booleans, tagged with their type (Z 1 and S32 1 are not equal); Z's runtime classes (Z$MP$Long,
      // Z$MP$BigInt) are one type
      case x if x.getClass.getName.matches("org\\.sireum\\.(Z|B|R|F32|F64|[SU](8|16|32|64))(\\$.*)?") =>
        s"${x.getClass.getName.replaceAll("^org\\.sireum\\.", "").replaceAll("\\$.*", "")}(${x.toString})"
      // any other class: its equality may skip fields (@hidden) or be its own (isEqual), which a generic rendering by
      // fields would get wrong; extend this rendering for it rather than guess
      case other => throw new IllegalStateException(s"canon: no canonical rendering for ${other.getClass.getName}; extend TestFrontEnd_Parity.canon")
    }
  }

  /** Whether x is a Slang enum element: an object `E$X$` whose companion `E$` is the enum (an EnumSig). */
  def isEnumElement(x: Any): Boolean = {
    val n = x.getClass.getName
    if (!n.endsWith("$")) return false
    val i = n.dropRight(1).lastIndexOf('$')
    if (i < 0) return false
    scala.util.Try(Class.forName(n.substring(0, i + 1), false, x.getClass.getClassLoader))
      .toOption.exists(c => classOf[org.sireum.EnumSig].isAssignableFrom(c))
  }

  def rootOf(m: ModelUtil.ModelElements): Predef.String = st"${(m.model.components(0).identifier.name, "::")}".render.value

  /** A front end (FrontEnd.run, of the kind given) on inputs. `folder` is where the inputs' relative URIs start. */
  def runKind(kind: FrontEnd.Kind.Type, inputs: ISZ[Input], folder: Option[Os.Path]): Run = {
    val reporter = Reporter.create
    val result = FrontEnd.run(kind = kind, par = par, inputs = inputs, store = Map.empty, reporter = reporter)
    val (modelElements, store) = (result.models, result.store)
    val ics = FrontEnd.getIntegrationConstraints(modelElements, reporter)
    val snapshot = reporter.messages
    val roots = modelElements.elements.map(rootOf).toVector
    val prefixes = (if (folder.nonEmpty) Seq(folder.get.canon) else Seq()) :+ library
    val air = modelElements.elements.map(m => rootOf(m) ->
      irJSON.fromAadl(Util.relativizePosUris(m.model, ISZ(prefixes: _*)), F).value).toMap
    val meta = modelElements.elements.map(m => {
      val c = m.model.components(0)
      rootOf(m) -> s"classifier ${c.classifier.map(_.name).getOrElse(String(""))}; identifier ${c.identifier.pos}; model ${m.modelPosOpt}"
    }).toMap
    val integration = ics.elements.map(i => { val (r, c) = TestFrontEnd.integrationText(i); (r.value, c.value) }).toVector
    val storeEntries = store.entries.elements.map(e => (e._1.value, canon(e._2))).sortBy(_._1).toVector
    // as codegen does for the chosen system: each root on its own, with the returned store and a reporter that starts
    // with the front end's messages
    val reresolve = for (m <- modelElements.elements.toVector) yield {
      val r = Reporter.create
      r.reports(snapshot)
      val n = r.messages.size
      val (result, _) = ModelUtil.resolve(m.model, m.modelPosOpt, "model", FrontEnd.baseOptions, store, r)
      val added = r.messages.elements.drop(n.toInt).map(msg)
      s"${rootOf(m)}: ${if (result.nonEmpty) "resolves" else "does not resolve"}; adds ${added.size}" +
        (if (added.isEmpty) "" else added.mkString(": ", " | ", ""))
    }
    Run(roots, air, meta, integration, snapshot.elements.toVector, reporter.hasError, storeEntries, reresolve)
  }

  /** The front end HAMR_SYSML_PARITY_IMPL names (selected here, not by FrontEnd.selected). */
  def runImpl(inputs: ISZ[Input], folder: Option[Os.Path]): Run = impl match {
    case "old" => runKind(FrontEnd.Kind.Old, inputs, folder)
    case "new" => runKind(FrontEnd.Kind.New, inputs, folder)
    case other => throw new IllegalStateException(s"no front end '$other' (old or new)")
  }

  // ---------------------------------------------------------------- targets

  case class Target(kind: Predef.String, name: Predef.String, inputs: ISZ[Input], folder: Option[Os.Path],
                    stored: Seq[(Os.Path, Predef.String)], integration: Seq[(Os.Path, Predef.String)], evidence: Predef.String,
                    expectError: scala.Option[Boolean], fragment: Predef.String)

  def pairs(s: Predef.String): Seq[(Os.Path, Predef.String)] =
    if (s.isEmpty) Seq() else s.split(';').toSeq.map(x => { val Array(p, r) = x.split('|'); (Os.path(p), r) })

  def folderInputs(folder: Os.Path): ISZ[Input] = libDefs ++ (for (f <- getSysmlFiles(folder, F)) yield toInput(f))

  def targets(tsv: Os.Path): Vector[Target] = {
    val fromFile = for (line <- tsv.read.value.split('\n').toVector if line.trim.nonEmpty) yield {
      val f = line.split("\t", -1)
      val folder = Os.path(f(1))
      f(0) match {
        case "diagnostics" =>
          Target("lint", f(4), folderInputs(folder), Some(folder), Seq(), Seq(), "", scala.Some(f(2) == "error"), f(3))
        case k => Target(k, folder.value.value, folderInputs(folder), Some(folder), pairs(f(2)), pairs(f(3)), f(4), scala.None, "")
      }
    }
    // the embedded models the suites expose (the manifest's embedded registry)
    val hw = new TestFrontEnd_HardwareSubcomponents
    val na = new TestFrontEnd_NestedAllocation
    val ew = new TestFrontEnd_EnumWrappers
    val backwards = st"""
                        |connection backwards : PortConnection
                        |    connect actuator.tick to sensor.tick;""".render
    def emb(name: Predef.String, content: String, uri: Predef.String, expectError: Boolean, fragment: Predef.String): Target =
      Target("embedded", name, libDefs :+ Input(content = content, fileUri = Some(String(uri))), None(), Seq(), Seq(), "",
        scala.Some(expectError), fragment)
    unique(fromFile ++ Vector(
      emb("hardware: hardwareModel", hw.hardwareModel, "file:///hardware-subcomponents.sysml", false, ""),
      emb("hardware: devicePortsModel(\"\")", hw.devicePortsModel(""), "file:///device-ports.sysml", false, ""),
      emb("hardware: devicePortsModel(backwards)", hw.devicePortsModel(backwards), "file:///device-ports-backwards.sysml", true,
        "Source must be outgoing and destination incoming"),
      emb("nested allocation: software.vm", na.model("software.vm"), "file:///nested-allocation.sysml", false, ""),
      emb("nested allocation: software.nope", na.model("software.nope"), "file:///nested-allocation.sysml", true,
        "'nope' in 'software.nope' is not a valid part usage"),
      emb("enum wrappers: model", ew.model, "file:///enum-wrappers.sysml", false, "")))
  }

  /** `all`, or an exception naming the keys that more than one target has: each target's results are written to and
    * read from the folder named by its key, so two targets with one key would overwrite each other's results */
  def unique(all: Vector[Target]): Vector[Target] = {
    val dups = all.groupBy(key).filter(_._2.size > 1).keys.toVector.sorted
    if (dups.nonEmpty) throw new IllegalStateException(s"targets with the same key (make their names unique): ${dups.mkString(", ")}")
    all
  }

  def key(t: Target): Predef.String = (t.kind + "_" + t.name.replaceAll("^.*/resources/models/", "").replaceAll("^.*/microros/", "uros/"))
    .replaceAll("[^A-Za-z0-9._-]", "_")

  def targetLines(all: Vector[Target]): Vector[Predef.String] =
    all.map(t => Seq(key(t), t.kind, t.name, t.evidence, t.expectError.map(_.toString).getOrElse(""), t.fragment,
      t.stored.map { case (f, r) => s"${f.value}|$r" }.mkString(";"), t.integration.map { case (f, r) => s"${f.value}|$r" }.mkString(";")).mkString("\t"))

  def inputLines(all: Vector[Target]): Vector[Predef.String] =
    for (t <- all; (i, n) <- t.inputs.elements.zipWithIndex) yield s"${key(t)}\t$n\t${i.fileUri.getOrElse(String(""))}\t${sha(i.content.value)}"

  // ---------------------------------------------------------------- writing and reading a run

  def fileName(r: Predef.String): Predef.String = r.replace("::", "_")

  /** A file of lines as write writes it (a line may itself hold line breaks: store values and messages do). */
  def text(ls: Seq[Predef.String]): Predef.String = ls.mkString("\n") + "\n"

  def write(dir: Os.Path, run: Run): Unit = {
    dir.mkdirAll()
    def w(name: Predef.String, ls: Seq[Predef.String]): Unit = (dir / name).writeOver(String(text(ls)))
    w("roots.txt", run.roots)
    for ((r, j) <- run.air) {
      (dir / s"${fileName(r)}.json").writeOver(String(j))
      (dir / s"${fileName(r)}.nopos.json").writeOver(String(noPos(j)))
    }
    w("metadata.txt", run.roots.map(r => s"$r: ${run.meta(r)}"))
    for ((r, c) <- run.integration) (dir / s"integration_$r.txt").writeOver(String(c))
    w("integration-roots.txt", run.integration.map(_._1))
    w("messages.txt", run.messages.map(msg))
    w("outcome.txt", Seq(if (run.hasError) "errors" else "no errors"))
    w("store.txt", run.store.map { case (k, v) => s"$k\t$v" })
    w("reresolve.txt", run.reresolve)
  }

  def lines(f: Os.Path): Vector[Predef.String] = {
    assert(f.exists, s"the oracle has no ${f.toUri}")
    f.read.value.split('\n').toVector.filter(_.nonEmpty)
  }

  // ---------------------------------------------------------------- checks

  type Rep = (Predef.String, Predef.String, Predef.String) => Unit

  def checkTarget(t: Target, run: Run, rep: Rep): Unit = {
    for (r <- run.roots.groupBy(identity).collect { case (r, rs) if rs.size > 1 => r }) rep("roots", r, "FAIL duplicate root")
    for (r <- run.integration.map(_._1).groupBy(identity).collect { case (r, rs) if rs.size > 1 => r })
      rep("integration", r, "FAIL duplicate integration root")
    t.expectError match {
      case scala.Some(e) =>
        val ok = run.hasError == e && (t.fragment.isEmpty || run.messages.exists(m => m.text.value.contains(t.fragment)))
        rep("outcome", if (e) s"error containing ${t.fragment}" else "no error", if (ok) "same" else "FAIL outcome")
      case _ => if (run.hasError) rep("outcome", "no error", "FAIL errors")
    }
    if (t.folder.nonEmpty && t.folder.get.value.value.endsWith("/internal/two-systems")) {
      // TestFrontEnd_TwoSystems: exactly one rounding warning, naming second_impl_Instance.pp.t; none added when that
      // root is resolved again
      val rounding = run.messages.filter(m => m.isWarning && m.kind == TimeUtil.timeRoundingKind)
      val ok = rounding.size == 1 && rounding.head.text.value.contains("second_impl_Instance.pp.t") &&
        run.reresolve.exists(r => r.startsWith("second_impl_Instance: resolves; adds 0"))
      rep("two-systems", "one rounding warning, none added on resolving again", if (ok) "same" else "FAIL")
    }
  }

  def checkBaselines(t: Target, run: Run, rep: Rep): Unit = {
    val stale = t.evidence == "known-stale baseline"
    for ((file, root) <- t.stored) {
      run.air.get(root) match {
        case scala.Some(json) =>
          val stored = file.read.value
          val g = if (!stored.contains("\"\\/sysml-aadl-libraries\\/")) json
          else json.replaceAll("\"\\\\/(hamr\\.)?aadl\\.library\\\\/",
            java.util.regex.Matcher.quoteReplacement("\"\\/sysml-aadl-libraries\\/") + "$1aadl.library\\\\/")
          val same = (irJSON.toAadl(String(g)), irJSON.toAadl(String(stored))) match {
            case (Either.Left(a), Either.Left(b)) => a == b
            case _ => false
          }
          rep("baseline air", s"$root (${file.name})", if (same) "same" else if (stale) "known-stale baseline differs" else "FAIL differs")
        case _ => rep("baseline air", s"$root (${file.name})", "FAIL root missing")
      }
    }
    val texts = run.integration.toMap
    for ((file, root) <- t.integration) {
      texts.get(root) match {
        case scala.Some(c) => rep("baseline integration", root, if (nl(file.read.value) == nl(c)) "same" else "FAIL differs")
        case _ => rep("baseline integration", root, "FAIL no constraints for the root")
      }
    }
  }

  def compareWithOracle(dir: Os.Path, run: Run, rep: Rep): Unit = {
    val roots = lines(dir / "roots.txt")
    rep("roots", roots.mkString(","), if (roots == run.roots) "same" else s"FAIL roots ${run.roots.mkString(",")}")
    for (r <- roots if run.air.contains(r)) {
      val exact = (irJSON.toAadl(String(run.air(r))), irJSON.toAadl((dir / s"${fileName(r)}.json").read)) match {
        case (Either.Left(a), Either.Left(b)) => a == b
        case _ => false
      }
      val nopos = noPos(run.air(r)) == (dir / s"${fileName(r)}.nopos.json").read.value
      rep("air", r, if (exact) "same" else if (nopos) "FAIL positions differ" else "FAIL differs (not only positions)")
    }
    rep("metadata", "", if (lines(dir / "metadata.txt") == run.roots.map(r => s"$r: ${run.meta(r)}")) "same" else "FAIL metadata differs")
    val irs = lines(dir / "integration-roots.txt")
    rep("integration roots", irs.mkString(","), if (irs == run.integration.map(_._1)) "same" else "FAIL integration roots differ")
    val texts = run.integration.toMap
    for (r <- irs) {
      val f = dir / s"integration_$r.txt"
      rep("integration", r, if (!f.exists) "FAIL the oracle has no text" else if (texts.get(r).exists(c => nl(c) == nl(f.read.value))) "same" else "FAIL differs")
    }
    val outcome = lines(dir / "outcome.txt").mkString
    rep("outcome", outcome, if (outcome == (if (run.hasError) "errors" else "no errors")) "same" else "FAIL outcome differs")
    // the store: its values in full (the register: what callers read there stays compatible). For the old path the
    // text is deterministic; the new path is compared with a live old-path run by equality (phase 3, step 3)
    def same(name: Predef.String, ls: Seq[Predef.String]): Boolean = {
      val f = dir / name
      assert(f.exists, s"the oracle has no ${f.toUri}")
      nl(f.read.value) == nl(text(ls))
    }
    rep("store", "", if (same("store.txt", run.store.map { case (k, v) => s"$k\t$v" })) "same" else "FAIL store differs")
    rep("reresolve", "", if (same("reresolve.txt", run.reresolve)) "same" else "FAIL resolving again differs")
    if (!same("messages.txt", run.messages.map(msg))) rep("messages", "", "differ (reported; the register decides)")
  }

  // ---------------------------------------------------------------- provenance

  def git(dir: Os.Path, args: Predef.String*): Predef.String = {
    val r = Os.proc(ISZ((String("git") +: args.map(String(_))): _*)).at(dir).run()
    assert(r.ok, s"git ${args.mkString(" ")} failed in $dir: ${r.err}")
    r.out.value
  }

  /** The workspace's repository and its submodules, recursively (paths relative to the workspace), with the manifest's
    * repositories (which include the model checkouts that are not submodules). */
  def allRepos: Vector[Predef.String] = {
    val subs = git(workspace, "submodule", "status", "--recursive").split('\n').toVector.filter(_.trim.nonEmpty)
      .map(l => l.trim.split("\\s+")(1))
    (Vector(".") ++ subs ++ repos).distinct.filter(r => (workspace / r / ".git").exists)
  }

  /** Per repository: its commit, digests of its status and of its diff from HEAD, and a digest of each untracked file
    * (contents); with keep, its patch and its untracked source files are copied into keep, so the state can be
    * rebuilt. */
  def provenance(all: Vector[Target], keep: Option[Os.Path]): Vector[Predef.String] = {
    val sourceExt = scala.collection.immutable.Set("scala", "sc", "cmd", "sysml", "kerml", "json", "properties", "py", "java", "md", "txt", "g4")
    val revs = for (r <- allRepos) yield {
      val d = workspace / r
      val diff = git(d, "diff", "HEAD", "--binary")
      val untracked = git(d, "ls-files", "--others", "--exclude-standard").split('\n').toVector.filter(_.nonEmpty)
      val ut = for (u <- untracked) yield {
        val f = d / u
        val digest = if (f.isFile) java.security.MessageDigest.getInstance("SHA-256").digest(
          java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(f.value.value))).map(b => f"${b & 0xff}%02x").mkString else "(not a file)"
        if (keep.nonEmpty && f.isFile && sourceExt.contains(f.ext.value) && f.size < 1048576) {
          val to = keep.get / "untracked" / r.replace('/', '_') / u
          to.up.mkdirAll()
          f.copyOverTo(to)
        }
        s"  untracked $u $digest"
      }
      if (keep.nonEmpty && diff.nonEmpty) {
        (keep.get / "patches").mkdirAll()
        (keep.get / "patches" / s"${if (r == ".") "workspace" else r.replace('/', '_')}.patch").writeOver(String(diff))
      }
      (s"repo $r ${git(d, "rev-parse", "HEAD").trim} status ${sha(git(d, "status", "--porcelain=v1"))} diff ${sha(diff)}" +: ut).mkString("\n")
    }
    val parser = (workspace / "versions.properties").read.value.split('\n').find(_.startsWith("org.sireum%hamr-sysml-parser%")).getOrElse("")
    val mock = for (f <- Sysmlv2Library.files.elements.toVector) yield s"old library ${f._1.getOrElse(String(""))} ${sha(f._2.value)}"
    revs ++ Vector(s"parser $parser") ++ mock
  }

  // ---------------------------------------------------------------- the test

  "positions are erased on the parsed JSON: braces in strings, absent and present positions, bare Positions" in {
    val pos = "{\"type\":\"Position\",\"uriOpt\":{\"type\":\"Some\",\"value\":\"file:///a}b{c.sysml\"},\"beginLine\":1}"
    val withPos = s"{\"type\":\"Name\",\"name\":[\"x{y}\"],\"pos\":{\"type\":\"Some\",\"value\":$pos}}"
    val noPosition = "{\"type\":\"Name\",\"name\":[\"x{y}\"],\"pos\":{\"type\":\"None\"}}"
    assert(noPos(withPos) == noPos(noPosition), noPos(withPos))
    assert(noPos(withPos) == "{\"type\":\"Name\",\"name\":[\"x{y}\"],\"pos\":\"<pos>\"}", noPos(withPos))
    assert(noPos(s"[$pos, 1]") == "[\"<pos>\",1]")
    // a value with a line break and an escaped quote survives
    assert(noPos("{\"text\":\"a\\\"b\\nc\"}") == "{\"text\":\"a\\\"b\\nc\"}")
  }

  "targets with the same key are refused, since their results would share a folder" in {
    def lint(name: Predef.String): Target = Target("lint", name, ISZ(), None(), Seq(), Seq(), "", scala.Some(true), "")
    assert(unique(Vector(lint("a b"), lint("a c"))).size == 2)
    val e = scala.util.Try(unique(Vector(lint("a b"), lint("a c"), lint("a_b"))))
    assert(e.isFailure && e.failed.get.getMessage.contains("lint_a_b"), e.toString)
  }

  "store values render the same when equal: maps and sets in any order, sequences in order" in {
    val m1 = Map.empty[String, ISZ[Z]] + (String("a") ~> ISZ[Z](1, 2)) + (String("b") ~> ISZ[Z](3))
    val m2 = Map.empty[String, ISZ[Z]] + (String("b") ~> ISZ[Z](3)) + (String("a") ~> ISZ[Z](1, 2))
    assert(m1 == m2 && canon(m1) == canon(m2), s"${canon(m1)} vs ${canon(m2)}")
    val h1 = HashSMap.empty[String, Z] + (String("x") ~> 1) + (String("y") ~> 2)
    val h2 = HashSMap.empty[String, Z] + (String("y") ~> 2) + (String("x") ~> 1)
    assert(h1 == h2 && canon(h1) == canon(h2))
    assert(canon(ISZ[Z](1, 2)) != canon(ISZ[Z](2, 1)))
    assert(canon(Set.empty[Z] + 1 + 2) == canon(Set.empty[Z] + 2 + 1))
    // unequal sequences of strings with delimiters in them, and empty strings, render differently
    assert(canon(ISZ[String]("a, b")) != canon(ISZ[String]("a", "b")))
    assert(canon(ISZ[String]("")) != canon(ISZ[String]()) && canon(ISZ[String]("", "")) != canon(ISZ[String]("")))
    assert(canon(ISZ[String]("a\"]")) != canon(ISZ[String]("a", "]")))
    // a Slang type name renders by its equality, which ignores rTypeOpt
    import org.sireum.lang.{ast => AST}
    val n1 = AST.Typed.Name(ISZ[String]("a", "B"), None(), ISZ())
    val n2 = AST.Typed.Name(ISZ[String]("a", "B"), Some[AST.RType](AST.RType.Raw(AST.Id(String("r"), AST.Attr(None())))), ISZ())
    assert(n1 == n2 && canon(n1) == canon(n2))
    assert(canon(AST.Typed.Name(ISZ[String]("a", "B"), None(), ISZ())) != canon(AST.Typed.Name(ISZ[String]("a", "C"), None(), ISZ())))
    // a datatype it has no rendering for (Id: its attr is @hidden, out of its equality) stops the run, not a guess
    assert(scala.util.Try(canon(AST.Id(String("x"), AST.Attr(None())))).failed.toOption.exists(_.isInstanceOf[IllegalStateException]))
    // Slang types holding enums (purity, kind, mode) render, by the fields their equality compares
    val f1 = AST.Typed.Fun(AST.Purity.Pure, F, ISZ(n1), n1)
    val f2 = AST.Typed.Fun(AST.Purity.Impure, F, ISZ(n1), n1)
    assert(canon(f1) == canon(AST.Typed.Fun(AST.Purity.Pure, F, ISZ(n2), n2)) && canon(f1) != canon(f2))
    assert(canon(AST.Typed.TypeVar(String("T"), AST.Typed.VarKind.Immutable)) != canon(AST.Typed.TypeVar(String("T"), AST.Typed.VarKind.Mutable)))
    // the two unit forms are equal, and render the same
    assert(canon(AST.Typed.Tuple(ISZ())) == canon(AST.Typed.unit))
    // map keys that differ only in rTypeOpt are one key
    assert(canon(Map.empty[AST.Typed, Z] + (n1 ~> 1)) == canon(Map.empty[AST.Typed, Z] + (n2 ~> 1)))
    // numbers keep their type
    assert(canon(Z(1)) != canon(S32(1)) && canon(Z(1)) == canon(Z(1)) && canon(ISZ[Z](1)) != canon(MSZ[Z](1)))
    assert(canon(String("1")) != canon(Z(1)) && canon("a") != canon(String("a")))
    assert(canon(Some(String("a"))) != canon(Some(String("b"))) && canon(None[String]()) == "None")
  }

  "phase 3 parity: capture the old front end's oracle, or compare a front end with it" in {
    (targetsOpt, oracleOpt, mode) match {
      case (Some(tsv), Some(oracle), "capture") =>
        assert(!oracle.exists, s"the oracle ${oracle.toUri} exists: a capture is never replaced")
        oracle.mkdirAll()
        val all = targets(tsv)
        var report = Vector[Predef.String]()
        for (t <- all) {
          println(s"Capturing ${t.kind} ${t.name}")
          def rep(kind: Predef.String, name: Predef.String, outcome: Predef.String): Unit =
            report = report :+ Seq(t.kind, t.name, kind, name, outcome).mkString("\t")
          val run = runKind(FrontEnd.Kind.Old, t.inputs, t.folder)
          write(oracle / key(t), run)
          checkTarget(t, run, rep)
          checkBaselines(t, run, rep)
        }
        (oracle / "targets.txt").writeOver(String(targetLines(all).mkString("\n") + "\n"))
        (oracle / "inputs.txt").writeOver(String(inputLines(all).mkString("\n") + "\n"))
        (oracle / "provenance.txt").writeOver(String(provenance(all, Some(oracle / "provenance")).mkString("\n") + "\n"))
        if (finish(oracle / "report.tsv", report)) (oracle / "CAPTURE-OK").writeOver(String(s"${report.size} checks\n"))
        assert((oracle / "CAPTURE-OK").exists, "the capture failed its checks: it is not an oracle (report.tsv)")
      case (Some(tsv), Some(oracle), "compare") =>
        val out = outOpt.getOrElse(halt("HAMR_SYSML_PARITY_OUT is not set"))
        assert((oracle / "CAPTURE-OK").exists, s"${oracle.toUri} is not a successful capture (no CAPTURE-OK)")
        assert(!out.exists, s"the results folder ${out.toUri} exists: use a new one")
        val (o, r) = (oracle.canon.value.value + "/", out.canon.value.value + "/")
        assert(!r.startsWith(o) && !o.startsWith(r), "the results folder must not overlap the oracle")
        val all = targets(tsv)
        assert(lines(oracle / "targets.txt") == targetLines(all), "the targets differ from the oracle's: capture it again")
        assert(lines(oracle / "inputs.txt") == inputLines(all), "the inputs differ from the oracle's (inputs.txt): capture it again")
        out.mkdirAll()
        var report = Vector[Predef.String]()
        for (t <- all) {
          println(s"Comparing ($impl) ${t.kind} ${t.name}")
          def rep(kind: Predef.String, name: Predef.String, outcome: Predef.String): Unit =
            report = report :+ Seq(t.kind, t.name, kind, name, outcome).mkString("\t")
          val run = runImpl(t.inputs, t.folder)
          write(out / key(t), run)
          checkTarget(t, run, rep)
          compareWithOracle(oracle / key(t), run, rep)
        }
        (out / "provenance.txt").writeOver(String(provenance(all, None()).mkString("\n") + "\n"))
        assert(finish(out / "report.tsv", report), "checks failed (report.tsv)")
      case _ => println("HAMR_SYSML_PARITY_TARGETS, HAMR_SYSML_PARITY_ORACLE and HAMR_SYSML_PARITY_MODE (capture or compare) are not set: skipped")
    }
  }

  /** Writes the report; whether no check failed. */
  def finish(reportFile: Os.Path, report: Vector[Predef.String]): Boolean = {
    reportFile.writeOver(String(report.mkString("\n") + "\n"))
    val fails = report.filter(_.contains("\tFAIL"))
    println(s"${report.size} checks, ${fails.size} failing; report: ${reportFile.toUri}")
    for (l <- report if !l.endsWith("\tsame")) println(l)
    fails.isEmpty
  }
}
