package org.sireum.hamr.sysml.kerml.xpect

import org.sireum._
import org.sireum.hamr.sysml.kerml.Pilot

object XpectTestUtil {

  /** The parts of the pilot release the tests use: the two Xpect test projects, the standard library, and
    * the KerML and SysML example folders. */
  val pilotParts: ISZ[Predef.String] = ISZ("org.omg.kerml.xpect.tests", "org.omg.sysml.xpect.tests", "sysml.library", "kerml", "sysml")

  /** Single files of the release the tests use, kept at their paths: the Xtext grammars. */
  val pilotFiles: ISZ[Predef.String] = ISZ(
    "org.omg.kerml.expressions.xtext/src/org/omg/kerml/expressions/xtext/KerMLExpressions.xtext",
    "org.omg.kerml.xtext/src/org/omg/kerml/xtext/KerML.xtext",
    "org.omg.sysml.xtext/src/org/omg/sysml/xtext/SysML.xtext")

  /** Downloads the pilot release's parts the tests use (pilotParts and pilotFiles) into resourceDir/pilot,
    * once per release, and returns that directory. */
  def fetchPilotTests(resourceDir: Os.Path): Os.Path = {
    val dest = resourceDir / "pilot"
    val versionFile = dest / ".version"
    if (!versionFile.exists || versionFile.read != Pilot.release || pilotParts.elements.exists(p => !(dest / p).exists) ||
      pilotFiles.elements.exists(p => !Os.path(dest.value.value + "/" + p).exists)) {
      dest.removeAll()
      val url = s"${Pilot.repository}/archive/refs/tags/${Pilot.release}.zip"
      println(s"Downloading $url ...")
      val zip = Os.tempFix("pilot", ".zip")
      zip.downloadFrom(url)
      val tmp = Os.tempDir()
      zip.unzipTo(tmp)
      zip.removeAll()
      val root = tmp.list(0)
      dest.mkdirAll()
      for (p <- pilotParts) {
        (root / p).moveTo(dest / p)
      }
      for (p <- pilotFiles) {
        val to = Os.path(dest.value.value + "/" + p)
        to.up.mkdirAll()
        Os.path(root.value.value + "/" + p).moveTo(to)
      }
      for (f <- root.list if ops.StringOps(f.name).startsWith("LICENSE")) {
        f.moveTo(dest / f.name)
      }
      tmp.removeAll()
      versionFile.writeOver(Pilot.release)
    }
    return dest
  }

  /** The path of f relative to dir, with '/' as separator on every OS. */
  def relative(dir: Os.Path, f: Os.Path): Predef.String = dir.relativize(f).toString.replace('\\', '/')

  def jsonString(s: Predef.String): Predef.String = {
    val b = new scala.collection.mutable.StringBuilder("\"")
    for (c <- s) c match {
      case '"' => b.append("\\\"")
      case '\\' => b.append("\\\\")
      case '\n' => b.append("\\n")
      case '\r' => b.append("\\r")
      case '\t' => b.append("\\t")
      case c if c < ' ' => b.append(f"\\u${c.toInt}%04x")
      case c => b.append(c)
    }
    b.append('"').toString
  }

  def jsonOpt(o: Option[String]): Predef.String = o match {
    case Some(v) => jsonString(v.value)
    case _ => "null"
  }

  /** What the reader found, for the pilot check: per file its path (relative to pilotDir, with '/'),
    * suite, resources and statements. */
  def toJson(pilotDir: Os.Path, tests: Seq[(Os.Path, Xpect.Test)]): String = {
    val files = for ((f, t) <- tests) yield {
      val rs = t.resourceSet.elements.map(r =>
        s"""{"thisFile":${r.isThisFile},"name":${jsonOpt(r.name)},"from":${jsonOpt(r.from)}}""").mkString("[", ",", "]")
      val stmts = for (s <- t.statements.elements) yield {
        val items = s.items.elements.map(i => s"""{"text":${jsonString(i.text.value)},"negated":${i.negated},"wildcard":${i.wildcard}}""").mkString("[", ",", "]")
        s"""{"method":${jsonString(s.method.value)},"ignore":${s.ignore},"at":${jsonOpt(s.at)},"target":${s.target},""" +
          s""""nextLine":[${s.nextLine.offset},${s.nextLine.length}],"items":$items}"""
      }
      s"""{"file":${jsonString(relative(pilotDir, f))},"suite":${jsonString(t.suite.value)},"ignore":${t.ignore},""" +
        s""""resourceSet":$rs,"statements":${stmts.mkString("[", ",\n", "]")}}"""
    }
    String(files.mkString("[\n", ",\n", "\n]\n"))
  }

  def unescape(s: Predef.String): Predef.String = {
    val b = new scala.collection.mutable.StringBuilder
    var i = 0
    while (i < s.length) {
      val c = s.charAt(i)
      if (c == '\\' && i + 1 < s.length) {
        s.charAt(i + 1) match {
          case 't' => b.append('\t')
          case 'n' => b.append('\n')
          case 'r' => b.append('\r')
          case o => b.append(o)
        }
        i += 2
      } else {
        b.append(c)
        i += 1
      }
    }
    b.toString
  }

  def values(field: Predef.String): ISZ[String] =
    if (field.isEmpty) ISZ() else ISZ(field.split('\u001f').toIndexedSeq.map(v => String(unescape(v))): _*)

  /** The outcome of one statement: None() if it passed, else why it failed. */
  def evaluate(t: Xpect.Test, s: Xpect.Statement, issues: ISZ[Xpect.Issue],
               result: scala.Option[Array[Predef.String]]): scala.Option[Predef.String] = {
    if (s.consumes.nonEmpty) {
      // Xpect's ValidationTest: the issues mapped to the next line
      val onLine = t.issuesOnLine(s.nextLine, issues)
      if (s.shape == Xpect.Shape.NoExpectation) {
        // assertNoIssuesInLine: any issue mapped to the line fails, whatever its severity
        return if (onLine.isEmpty) scala.None else scala.Some(s"expected none, found ${onLine.elements.map(_.text).mkString("; ")}")
      }
      val own = for (i <- onLine.elements if ops.ISZOps(s.consumes).contains(i.severity)) yield i.text
      if (own.isEmpty) return scala.Some("no issues found in the next line")
      return if (Xpect.matches(s.items, ISZ(own: _*))) scala.None
      else scala.Some(s"expected ${s.items.elements.map(_.text).mkString("; ")}, found ${own.mkString("; ")}")
    }
    result match {
      case scala.Some(Array("SCOPE", all, inScope)) =>
        val ins = values(inScope).elements.toSet
        val act = Xpect.scopeActual(s.items, values(all), (n: String) => B(ins.contains(n)))
        if (Xpect.matches(s.items, act)) scala.None
        else scala.Some(s"expected ${s.items.elements.map(i => (if (i.negated) "!" else "") + i.text).mkString(", ")}; scope ${act.elements.mkString(", ")}")
      case scala.Some(Array("NAME", n)) =>
        val exp = s.expectation.getOrElse(String(""))
        if (Xpect.matchesText(exp, String(unescape(n)))) scala.None else scala.Some(s"expected $exp, found ${unescape(n)}")
      case scala.Some(Array("VALUES", vs)) =>
        if (Xpect.matches(s.items, values(vs))) scala.None
        else scala.Some(s"expected ${s.items.elements.map(_.text).mkString("; ")}, found ${values(vs).elements.mkString("; ")}")
      case scala.Some(Array("FAIL", m)) => scala.Some(unescape(m))
      case scala.Some(other) => scala.Some(s"unexpected result ${other.mkString(" ")}")
      case scala.None => scala.Some("no result from the pilot")
    }
  }

  /** Compares the pilot's results (one record per line, fields separated by tabs, written by the
    * pilot check) with the expectations:
    *  - I file severity offset length issue: an issue the pilot reports in the file;
    *  - S file index SCOPE all inScope: a scope statement's names, and the listed names that resolve;
    *  - S file index NAME name: the qualified name a linkedName statement's reference resolves to;
    *  - S file index VALUES values: the values of an exportedObjects statement;
    *  - S file index FAIL message: the statement could not be evaluated;
    *  - F file: the file was checked completely.
    * Follows Xpect: a file with XPECT_IGNORE is skipped; an `XPECT!` statement is not evaluated, but it
    * consumes issues; an `XPECT FIXME` statement must fail. Returns the mismatches. */
  def compare(tests: Seq[(Os.Path, Xpect.Test)], actual: Os.Path, rel: Os.Path => Predef.String): Seq[Predef.String] = {
    val issues = scala.collection.mutable.Map[Predef.String, Vector[Xpect.Issue]]()
    val results = scala.collection.mutable.Map[(Predef.String, Int), Array[Predef.String]]()
    val done = scala.collection.mutable.Set[Predef.String]()
    for (line0 <- actual.read.value.split('\n') if line0.nonEmpty) {
      val line = line0.stripSuffix("\r")
      val f = line.split("\t", -1)
      f(0) match {
        case "I" =>
          val sev = f(2) match {
            case "ERROR" => Xpect.Severity.Error
            case "WARNING" => Xpect.Severity.Warning
            case _ => Xpect.Severity.Info
          }
          issues(f(1)) = issues.getOrElse(f(1), Vector()) :+
            Xpect.Issue(severity = sev, offset = Z(f(3).toInt), length = Z(f(4).toInt), text = String(unescape(f(5))))
        case "S" => results((f(1), f(2).toInt)) = f.drop(3)
        case "F" => done += f(1)
        case _ =>
      }
    }
    var failures = Vector[Predef.String]()
    for ((file, t) <- tests if !t.ignore) {
      val name = rel(file)
      if (!done.contains(name)) {
        failures = failures :+ s"$name: no complete result from the pilot"
      } else {
        val fileIssues = ISZ(issues.getOrElse(name, Vector()): _*)
        for ((s, idx) <- t.statements.elements.zipWithIndex if !s.ignore) {
          val outcome = evaluate(t, s, fileIssues, results.get((name, idx)))
          (outcome, s.fixme.value) match {
            case (scala.Some(m), false) => failures = failures :+ s"$name:${s.region.offset} XPECT ${s.method}: $m"
            case (scala.None, true) => failures = failures :+ s"$name:${s.region.offset} XPECT FIXME ${s.method}: passed"
            case _ =>
          }
        }
        for (i <- fileIssues.elements if !t.consumes(i.severity, i.offset, i.length)) {
          failures = failures :+ s"$name: unexpected ${i.severity} at ${i.offset}: ${i.text}"
        }
      }
    }
    failures
  }
}
